use crate::client_id::ClientIdSource;
use crate::download;
use crate::error::{Result, ScError};
use crate::models::{ChartPage, Comment, Page, Playlist, Track, User};
use crate::session::Session;
use crate::stream::{self, StreamInfo, StreamKind};
use crate::USER_AGENT;
use futures_util::stream::{self as fut_stream, StreamExt};
use reqwest::{Method, StatusCode};
use serde::de::DeserializeOwned;
use serde_json::Value;
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::Duration;
use tokio::sync::{Mutex, RwLock};
use url::Url;

pub const API_BASE: &str = "https://api-v2.soundcloud.com";

/// What a soundcloud.com URL resolved to.
#[derive(Debug, Clone)]
pub enum Resolved {
    Track(Box<Track>),
    Playlist(Box<Playlist>),
    User(User),
    Unknown(String),
}

impl Resolved {
    pub fn into_track(self) -> Option<Track> {
        match self {
            Resolved::Track(track) => Some(*track),
            _ => None,
        }
    }
}

// Keep explicit access limits when the catalog supplies them separately from policy.
fn track_record(value: Value) -> Result<Track> {
    let mut track: Track = serde_json::from_value(value)?;
    track.policy = track.playback_policy().map(str::to_owned);
    if track.blocked_by_policy() {
        track.streamable = Some(false);
    }
    Ok(track)
}

#[derive(Default)]
struct Account {
    session: Option<Session>,
    web_cookies: Option<String>,
    // Login and logout change the generation. Token rotation keeps it.
    generation: u64,
}

impl Account {
    fn check(&self, generation: u64) -> Result<()> {
        if self.generation == generation {
            Ok(())
        } else {
            Err(ScError::Unauthorized)
        }
    }

    fn replace(&mut self, generation: u64, session: Session) -> Result<()> {
        self.check(generation)?;
        self.generation = self.generation.wrapping_add(1);
        self.session = Some(session);
        Ok(())
    }
}

fn playlist_entity_id(value: &Value, kind: &str) -> Result<u64> {
    let id = value["id"]
        .as_u64()
        .filter(|id| *id != 0)
        .ok_or_else(|| ScError::Other("invalid playlist or track identifier".into()))?;
    if let Some(urn) = value.get("urn") {
        if urn != &format!("soundcloud:{kind}:{id}") {
            return Err(ScError::Other("inconsistent playlist or track URN".into()));
        }
    }
    Ok(id)
}

// Editing requires the complete raw list of IDs, including unplayable tracks
// and duplicate entries. The display model intentionally drops unavailable slots.
fn playlist_ids(value: &Value, expected_id: u64) -> Result<Vec<u64>> {
    let tracks = value["tracks"]
        .as_array()
        .ok_or_else(|| ScError::Other("missing playlist tracks".into()))?;
    if playlist_entity_id(value, "playlists")? != expected_id
        || value["track_count"].as_u64() != Some(tracks.len() as u64)
    {
        return Err(ScError::Other("incomplete or unexpected playlist".into()));
    }
    tracks
        .iter()
        .map(|t| playlist_entity_id(t, "tracks"))
        .collect()
}

/// Thin client over api-v2.
///
/// Every request carries a harvested `client_id`; account requests also carry
/// `Authorization: OAuth <token>`. A 401 drops the cached client_id and
/// retries once with a freshly harvested one.
pub struct SoundCloud {
    http: reqwest::Client,
    ids: Arc<ClientIdSource>,
    account: RwLock<Account>,
    refresh_lock: Mutex<()>,
    playlist_lock: Mutex<()>,
    base: Url,
}

impl SoundCloud {
    pub fn new() -> Result<Self> {
        let http = reqwest::Client::builder()
            .https_only(true)
            .user_agent(USER_AGENT)
            .gzip(true)
            .brotli(true)
            .tcp_nodelay(true)
            .pool_idle_timeout(Duration::from_secs(90))
            .connect_timeout(Duration::from_secs(10))
            .timeout(Duration::from_secs(45))
            .build()?;
        let ids = Arc::new(ClientIdSource::new(http.clone()));
        Ok(Self::with_transport(http, ids, Url::parse(API_BASE)?))
    }

    fn with_transport(http: reqwest::Client, ids: Arc<ClientIdSource>, base: Url) -> Self {
        Self {
            ids,
            http,
            account: RwLock::new(Account::default()),
            refresh_lock: Mutex::new(()),
            playlist_lock: Mutex::new(()),
            base,
        }
    }

    pub fn http(&self) -> &reqwest::Client {
        &self.http
    }

    /// Use a client_id copied from DevTools instead of harvesting.
    pub async fn seed_client_id(&self, id: impl Into<String>) {
        self.ids.seed(id).await;
    }

    pub async fn client_id(&self) -> Result<String> {
        self.ids.get().await
    }

    /// Cookies captured from the WebView. Mutation endpoints sit behind
    /// DataDome, which accepts a browser cookie even when OAuth is present.
    pub async fn set_web_cookies(&self, cookies: Option<String>) {
        self.account.write().await.web_cookies = cookies.filter(|c| !c.trim().is_empty());
    }

    /// Verifies the token against api-auth before storing it. An expired
    /// access token with a refresh token is renewed first.
    pub async fn set_session(&self, mut session: Session) -> Result<()> {
        let generation = self.account.read().await.generation;
        let client_id = self.ids.get().await?;
        let refreshed = session.is_expired() && session.refresh_token.is_some();
        if refreshed {
            session.refresh(&self.http, &client_id).await?;
        }
        match session.verify(&self.http, &client_id).await {
            Err(ScError::Unauthorized) if !refreshed && session.refresh_token.is_some() => {
                session.refresh(&self.http, &client_id).await?;
                session.verify(&self.http, &client_id).await?;
            }
            other => other?,
        }
        self.account.write().await.replace(generation, session)
    }

    /// Do not expose a partially logged-in account when fetching /me fails.
    pub async fn set_session_and_me(&self, session: Session) -> Result<User> {
        let (generation, cookies) = {
            let account = self.account.read().await;
            (account.generation, account.web_cookies.clone())
        };
        let candidate =
            Self::with_transport(self.http.clone(), self.ids.clone(), self.base.clone());
        candidate.set_web_cookies(cookies).await;
        candidate.set_session(session).await?;
        let me = candidate.me().await?;
        let verified = candidate.session().await.ok_or(ScError::Unauthorized)?;
        self.account.write().await.replace(generation, verified)?;
        Ok(me)
    }

    pub async fn clear_session(&self) {
        let mut account = self.account.write().await;
        *account = Account {
            generation: account.generation.wrapping_add(1),
            ..Default::default()
        };
    }

    pub async fn session(&self) -> Option<Session> {
        self.account.read().await.session.clone()
    }

    // ---------------------------------------------------------------- transport

    fn full_url(&self, path: &str) -> Result<Url> {
        // Pagination and transcoding URLs are supplied by the catalog. Only
        // the API origin may receive this client's account headers.
        let url = self.base.join(path)?;
        if url.origin() != self.base.origin()
            || !url.username().is_empty()
            || url.password().is_some()
        {
            return Err(ScError::Other("unexpected API origin".into()));
        }
        Ok(url)
    }

    async fn call(
        &self,
        method: Method,
        path: &str,
        extra: &[(&str, String)],
        body: Option<&Value>,
    ) -> Result<Option<Value>> {
        self.call_inner(method, path, extra, body, true).await
    }

    async fn call_inner(
        &self,
        method: Method,
        path: &str,
        extra: &[(&str, String)],
        body: Option<&Value>,
        include_auth: bool,
    ) -> Result<Option<Value>> {
        let mut attempt = 0u8;
        let mut refreshed = false;
        let generation = self.account.read().await.generation;
        let endpoint = self.full_url(path)?;
        loop {
            let client_id = self.ids.get().await?;
            let mut url = endpoint.clone();
            // Always replace any embedded client_id (e.g. from next_href or media
            // URLs) so a 401 rotation actually uses the freshly harvested id.
            let existing_pairs: Vec<(String, String)> = url
                .query_pairs()
                .filter(|(key, _)| key != "client_id" && !extra.iter().any(|(name, _)| key == name))
                .map(|(k, v)| (k.into_owned(), v.into_owned()))
                .collect();
            {
                let mut pairs = url.query_pairs_mut();
                pairs.clear();
                for (key, value) in &existing_pairs {
                    pairs.append_pair(key, value);
                }
                pairs.append_pair("client_id", &client_id);
                for (key, value) in extra {
                    pairs.append_pair(key, value);
                }
            }

            let mut req = self.http.request(method.clone(), url);
            let mut auth = None;
            if include_auth {
                let account = self.account.read().await;
                account.check(generation)?;
                if let Some(session) = &account.session {
                    req = req.header(
                        reqwest::header::AUTHORIZATION,
                        format!("OAuth {}", session.access_token),
                    );
                    auth = Some(session.access_token.clone());
                }
                if let Some(cookies) = &account.web_cookies {
                    req = req.header(reqwest::header::COOKIE, cookies);
                }
            }
            req = req
                .header(reqwest::header::ACCEPT, "application/json, text/plain, */*")
                .header(reqwest::header::ACCEPT_LANGUAGE, "en-US,en;q=0.9")
                .header(reqwest::header::ORIGIN, "https://soundcloud.com")
                .header(reqwest::header::REFERER, "https://soundcloud.com/")
                .header("Sec-Fetch-Site", "same-site")
                .header("Sec-Fetch-Mode", "cors")
                .header("Sec-Fetch-Dest", "empty");
            if let Some(body) = body {
                req = req.json(body);
            }

            let resp = req.send().await?;
            let status = resp.status();
            let text = resp.text().await?;
            if include_auth {
                self.account.read().await.check(generation)?;
            }

            if status.is_success() {
                if text.trim().is_empty() {
                    return Ok(None);
                }
                return Ok(Some(serde_json::from_str(&text)?));
            }

            if status == StatusCode::TOO_MANY_REQUESTS {
                return Err(ScError::Api {
                    status: 429,
                    body: "rate limited, back off".into(),
                });
            }

            // A 401 may mean the access token expired. Coalesce concurrent
            // refreshes under `refresh_lock` so rotating refresh tokens are
            // never spent twice.
            if status == StatusCode::UNAUTHORIZED {
                if include_auth && !refreshed {
                    refreshed = true;
                    if let Some(used_token) = auth.as_deref() {
                        let _guard = self.refresh_lock.lock().await;
                        let mut current = {
                            let account = self.account.read().await;
                            account.check(generation)?;
                            account.session.clone()
                        };
                        if let Some(session) = current.as_mut() {
                            if session.access_token != used_token {
                                // Another task already rotated the token.
                                continue;
                            }
                            if session.refresh_token.is_some() {
                                session.refresh(&self.http, &client_id).await?;
                                let mut account = self.account.write().await;
                                account.check(generation)?;
                                account.session = current;
                                continue;
                            }
                        }
                    }
                }

                // A dead/rotated client_id looks exactly like this. Retry once.
                if attempt == 0 {
                    attempt = 1;
                    self.ids.invalidate_if_current(&client_id).await;
                    continue;
                }
            }

            if status == StatusCode::UNAUTHORIZED {
                return Err(ScError::Unauthorized);
            }

            return Err(ScError::Api {
                status: status.as_u16(),
                body: text.chars().take(400).collect(),
            });
        }
    }

    async fn get(&self, path: &str, extra: &[(&str, String)]) -> Result<Value> {
        self.call(Method::GET, path, extra, None)
            .await?
            .ok_or_else(|| ScError::Other("empty API response".into()))
    }

    async fn get_public(&self, path: &str, extra: &[(&str, String)]) -> Result<Value> {
        self.call_inner(Method::GET, path, extra, None, false)
            .await?
            .ok_or_else(|| ScError::Other("empty API response".into()))
    }

    async fn mutate(&self, method: Method, path: &str, body: Option<&Value>) -> Result<()> {
        self.call(method, path, &[], body).await.map(|_| ())
    }

    pub(crate) async fn media_info(&self, url: &str, secret_token: Option<&str>) -> Result<Value> {
        let mut extra: Vec<(&str, String)> = Vec::new();
        if let Some(token) = secret_token {
            extra.push(("secret_token", token.to_string()));
        }
        self.get(url, &extra).await
    }

    // ------------------------------------------------------------------ objects

    pub async fn me(&self) -> Result<User> {
        let generation = self.account.read().await.generation;
        let user: User = serde_json::from_value(self.get("/me", &[]).await?)?;
        let mut account = self.account.write().await;
        account.check(generation)?;
        if let Some(session) = account.session.as_mut() {
            session.user_id = Some(user.id);
        }
        Ok(user)
    }

    async fn current_user_id(&self) -> Result<u64> {
        if let Some(id) = self
            .account
            .read()
            .await
            .session
            .as_ref()
            .and_then(|s| s.user_id)
        {
            return Ok(id);
        }
        Ok(self.me().await?.id)
    }

    pub async fn track(&self, id: u64) -> Result<Track> {
        self.track_with_secret(id, None).await
    }

    pub async fn track_with_secret(&self, id: u64, secret: Option<&str>) -> Result<Track> {
        let value = self.media_info(&format!("/tracks/{id}"), secret).await?;
        let mut track = track_record(value)?;
        if track.id != id {
            return Err(ScError::Other("track ID mismatch".into()));
        }
        if let Some(secret) = secret {
            track.secret_token = Some(secret.to_owned());
        }
        Ok(track)
    }

    pub async fn tracks(&self, ids: &[u64]) -> Result<Vec<Track>> {
        if ids.is_empty() {
            return Ok(Vec::new());
        }
        let list = ids.iter().map(u64::to_string).collect::<Vec<_>>().join(",");
        let value = self.get("/tracks", &[("ids", list)]).await?;
        Ok(serde_json::from_value(value)?)
    }

    pub async fn playlist(&self, id: u64) -> Result<Playlist> {
        let mut playlist: Playlist =
            serde_json::from_value(self.get(&format!("/playlists/{id}"), &[]).await?)?;
        self.complete_playlist_tracks(&mut playlist).await?;
        Ok(playlist)
    }

    pub async fn user(&self, id: u64) -> Result<User> {
        Ok(serde_json::from_value(
            self.get(&format!("/users/{id}"), &[]).await?,
        )?)
    }

    pub async fn resolve(&self, url: &str, secret_token: Option<&str>) -> Result<Resolved> {
        let mut extra: Vec<(&str, String)> = vec![("url", url.to_string())];
        if let Some(token) = secret_token {
            extra.push(("secret_token", token.to_string()));
        }
        let value = self.get("/resolve", &extra).await?;
        let kind = value
            .get("kind")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string();

        let mut resolved = match kind.as_str() {
            "track" => Resolved::Track(Box::new(track_record(value)?)),
            "playlist" | "album" => Resolved::Playlist(Box::new(serde_json::from_value(value)?)),
            "user" => Resolved::User(serde_json::from_value(value)?),
            other => Resolved::Unknown(other.to_string()),
        };

        if let Resolved::Track(track) = &mut resolved {
            if let Some(secret) = secret_token {
                track.secret_token = Some(secret.to_owned());
            }
            // A compact /resolve result may contain full formats but omit streamable.
            // Confirm that flag from the same track before UniFFI maps absence to false.
            let allowed = matches!(
                track.policy.as_deref(),
                Some("ALLOW" | "MONETIZE" | "AD_SUPPORTED")
            );
            let missing_flag = track.streamable.is_none()
                && allowed
                && track.transcodings().iter().any(|t| t.is_playable());
            if track.streamable != Some(false)
                && !track.is_snippet()
                && (allowed || track.policy.is_none())
                && (track.transcodings().is_empty() || missing_flag)
            {
                **track = self
                    .track_with_secret(track.id, track.secret_token.as_deref())
                    .await?;
            }
        }

        if let Resolved::Playlist(playlist) = &mut resolved {
            self.complete_playlist_tracks(playlist).await?;
        }

        Ok(resolved)
    }

    /// Big playlists come back with stub entries (`{"id":...}`) for tracks the
    /// server did not inline. Fetch those in bounded concurrent batches and fill
    /// the slots, dropping stubs whose backing track is gone or private.
    async fn complete_playlist_tracks(&self, playlist: &mut Playlist) -> Result<()> {
        let mut missing: Vec<u64> = playlist
            .tracks
            .iter()
            .filter(|track| track.title.is_empty())
            .map(|track| track.id)
            .collect();
        if missing.is_empty() {
            return Ok(());
        }
        missing.sort_unstable();
        missing.dedup();

        let chunks: Vec<Vec<u64>> = missing.chunks(50).map(|c| c.to_vec()).collect();
        let mut fetched: HashMap<u64, Track> = HashMap::with_capacity(missing.len());
        let mut results = fut_stream::iter(chunks)
            .map(|chunk| async move { self.tracks(&chunk).await })
            .buffer_unordered(4);

        while let Some(batch) = results.next().await {
            for track in batch? {
                fetched.insert(track.id, track);
            }
        }

        for slot in &mut playlist.tracks {
            if slot.title.is_empty() {
                if let Some(full) = fetched.get(&slot.id) {
                    *slot = full.clone();
                }
            }
        }
        playlist.tracks.retain(|track| !track.title.is_empty());

        Ok(())
    }

    // ------------------------------------------------------------------ listing

    pub async fn page<T: DeserializeOwned>(&self, href: &str) -> Result<Page<T>> {
        Ok(serde_json::from_value(self.get(href, &[]).await?)?)
    }

    pub async fn search_tracks(&self, query: &str, limit: u32) -> Result<Page<Track>> {
        let value = self
            .get(
                "/search/tracks",
                &[
                    ("q", query.to_string()),
                    ("limit", limit.to_string()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    pub async fn search_playlists(&self, query: &str, limit: u32) -> Result<Page<Playlist>> {
        let value = self
            .get(
                "/search/playlists",
                &[
                    ("q", query.to_string()),
                    ("limit", limit.to_string()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    pub async fn search_users(&self, query: &str, limit: u32) -> Result<Page<User>> {
        let value = self
            .get(
                "/search/users",
                &[
                    ("q", query.to_string()),
                    ("limit", limit.to_string()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    pub async fn user_tracks(&self, user_id: u64, limit: u32) -> Result<Page<Track>> {
        let value = self
            .get(
                &format!("/users/{user_id}/tracks"),
                &[
                    ("limit", limit.to_string()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    pub async fn user_likes(&self, user_id: u64, limit: u32) -> Result<Page<Track>> {
        let value = self
            .get(
                &format!("/users/{user_id}/likes/tracks"),
                &[
                    ("limit", limit.to_string()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    /// "Похожие треки" — движок рекомендаций из самого SoundCloud.
    pub async fn related_tracks(&self, track_id: u64, limit: u32) -> Result<Page<Track>> {
        let value = self
            .get(
                &format!("/tracks/{track_id}/related"),
                &[
                    ("limit", limit.to_string()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    /// Timed comments. `threaded=false` is mandatory, otherwise api-v2 answers 400.
    pub async fn track_comments(&self, track_id: u64, limit: u32) -> Result<Page<Comment>> {
        let value = self
            .get(
                &format!("/tracks/{track_id}/comments"),
                &[
                    ("limit", limit.to_string()),
                    ("threaded", "false".into()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    /// Post a timed comment as the authenticated user.
    pub async fn post_comment(
        &self,
        track_id: u64,
        body: &str,
        timestamp_ms: u64,
    ) -> Result<Comment> {
        let payload = serde_json::json!({
            "comment": { "body": body, "timestamp": timestamp_ms }
        });
        let value = self
            .call(
                Method::POST,
                &format!("/tracks/{track_id}/comments"),
                &[],
                Some(&payload),
            )
            .await?;
        match value {
            Some(value) => Ok(serde_json::from_value(value)?),
            None => Err(ScError::Other("empty comment response".into())),
        }
    }

    /// Trending charts. `genre` is a urn such as `soundcloud:genres:all-music`.
    pub async fn charts(&self, kind: &str, genre: &str, limit: u32) -> Result<ChartPage> {
        let value = self
            .get(
                "/charts",
                &[
                    ("kind", kind.to_string()),
                    ("genre", genre.to_string()),
                    ("limit", limit.to_string()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    /// Public trending charts without OAuth/cookies, reusing the existing HTTP pool.
    pub async fn charts_public(&self, kind: &str, genre: &str, limit: u32) -> Result<ChartPage> {
        let value = self
            .get_public(
                "/charts",
                &[
                    ("kind", kind.to_string()),
                    ("genre", genre.to_string()),
                    ("limit", limit.to_string()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    pub async fn followings(&self, user_id: u64, limit: u32) -> Result<Page<User>> {
        let value = self
            .get(
                &format!("/users/{user_id}/followings"),
                &[
                    ("limit", limit.to_string()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    pub async fn followers(&self, user_id: u64, limit: u32) -> Result<Page<User>> {
        let value = self
            .get(
                &format!("/users/{user_id}/followers"),
                &[
                    ("limit", limit.to_string()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    /// Свои плейлисты, включая приватные (нужен токен).
    pub async fn my_playlists(&self, limit: u32) -> Result<Page<Playlist>> {
        let value = self
            .get(
                "/me/playlists",
                &[
                    ("limit", limit.to_string()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    pub async fn user_playlists(&self, user_id: u64, limit: u32) -> Result<Page<Playlist>> {
        let value = self
            .get(
                &format!("/users/{user_id}/playlists"),
                &[
                    ("limit", limit.to_string()),
                    ("linked_partitioning", "1".into()),
                ],
            )
            .await?;
        Ok(serde_json::from_value(value)?)
    }

    /// Home feed. Requires a session.
    pub async fn home(&self, limit: u32) -> Result<Value> {
        self.get(
            "/stream",
            &[
                ("limit", limit.to_string()),
                ("linked_partitioning", "1".into()),
            ],
        )
        .await
    }

    // ----------------------------------------------------------------- mutations

    pub async fn like(&self, track_id: u64) -> Result<()> {
        let me_id = self.current_user_id().await?;
        self.mutate(
            Method::PUT,
            &format!("/users/{me_id}/track_likes/{track_id}"),
            None,
        )
        .await
    }

    pub async fn unlike(&self, track_id: u64) -> Result<()> {
        let me_id = self.current_user_id().await?;
        self.mutate(
            Method::DELETE,
            &format!("/users/{me_id}/track_likes/{track_id}"),
            None,
        )
        .await
    }

    pub async fn follow(&self, user_id: u64) -> Result<()> {
        self.mutate(Method::POST, &format!("/me/followings/{user_id}"), None)
            .await
    }

    pub async fn unfollow(&self, user_id: u64) -> Result<()> {
        self.mutate(Method::DELETE, &format!("/me/followings/{user_id}"), None)
            .await
    }

    pub async fn repost(&self, track_id: u64) -> Result<()> {
        self.mutate(Method::PUT, &format!("/me/track_reposts/{track_id}"), None)
            .await
    }

    pub async fn unrepost(&self, track_id: u64) -> Result<()> {
        self.mutate(
            Method::DELETE,
            &format!("/me/track_reposts/{track_id}"),
            None,
        )
        .await
    }

    pub async fn create_playlist(&self, title: &str) -> Result<Playlist> {
        let body = serde_json::json!({
            "playlist": { "title": title, "sharing": "private", "tracks": [] }
        });
        let value = self
            .call(Method::POST, "/playlists", &[], Some(&body))
            .await?
            .ok_or_else(|| ScError::Other("empty playlist response".into()))?;
        Ok(serde_json::from_value(value)?)
    }

    /// Replaces the track list of an existing playlist. SoundCloud expects the full list.
    pub async fn set_playlist_tracks(
        &self,
        playlist_id: u64,
        track_ids: &[u64],
    ) -> Result<Playlist> {
        let _guard = self.playlist_lock.lock().await;
        self.replace_playlist_tracks(playlist_id, track_ids).await
    }

    async fn replace_playlist_tracks(
        &self,
        playlist_id: u64,
        track_ids: &[u64],
    ) -> Result<Playlist> {
        if playlist_id == 0 || track_ids.contains(&0) {
            return Err(ScError::Other(
                "invalid playlist or track identifier".into(),
            ));
        }
        let tracks: Vec<Value> = track_ids
            .iter()
            .map(|id| serde_json::json!({ "id": id }))
            .collect();
        let body = serde_json::json!({ "playlist": { "tracks": tracks } });
        let path = format!("/playlists/{playlist_id}");
        let generation = self.account.read().await.generation;
        let reply = self.call(Method::PUT, &path, &[], Some(&body)).await?;
        // A bare acknowledgement does not confirm the stored order. Read it
        // back once, but never mask a contradictory response with a second GET.
        let value = match reply {
            Some(value) if value.get("tracks").is_some() => value,
            ack => {
                if let Some(value) = ack {
                    if playlist_entity_id(&value, "playlists")? != playlist_id
                        || value
                            .get("track_count")
                            .is_some_and(|n| n.as_u64() != Some(track_ids.len() as u64))
                    {
                        return Err(ScError::Other("unexpected playlist acknowledgement".into()));
                    }
                }
                self.account.read().await.check(generation)?;
                let stored = self.get(&path, &[]).await?;
                self.account.read().await.check(generation)?;
                stored
            }
        };
        if playlist_ids(&value, playlist_id)? != track_ids {
            return Err(ScError::Other("playlist write not confirmed".into()));
        }
        Ok(serde_json::from_value(value)?)
    }

    pub async fn add_track_to_playlist(&self, playlist_id: u64, track_id: u64) -> Result<Playlist> {
        self.edit_playlist(playlist_id, track_id, true).await
    }

    pub async fn remove_track_from_playlist(
        &self,
        playlist_id: u64,
        track_id: u64,
    ) -> Result<Playlist> {
        self.edit_playlist(playlist_id, track_id, false).await
    }

    async fn edit_playlist(&self, playlist_id: u64, track_id: u64, add: bool) -> Result<Playlist> {
        if playlist_id == 0 || track_id == 0 {
            return Err(ScError::Other(
                "invalid playlist or track identifier".into(),
            ));
        }
        let generation = self.account.read().await.generation;
        let _guard = self.playlist_lock.lock().await;
        let raw = self.get(&format!("/playlists/{playlist_id}"), &[]).await?;
        let mut ids = playlist_ids(&raw, playlist_id)?;
        if add {
            if !ids.contains(&track_id) {
                ids.push(track_id);
            }
        } else {
            ids.retain(|id| *id != track_id);
        }
        self.account.read().await.check(generation)?;
        self.replace_playlist_tracks(playlist_id, &ids).await
    }

    // ------------------------------------------------------------------- stream

    pub async fn stream_info(&self, track: &Track, kind: StreamKind) -> Result<StreamInfo> {
        stream::resolve(self, track, kind).await
    }

    pub async fn download_track(&self, track: &Track, dir: &Path) -> Result<PathBuf> {
        download::save_track(self, track, dir).await
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    async fn resolve_fixture(initial: &'static str, detail: Option<&'static str>) -> Result<Track> {
        let (http, base) = crate::test_http::serve(1 + usize::from(detail.is_some()), move |req| {
            if req.starts_with("GET /resolve?") {
                return initial;
            }
            assert!(req.starts_with("GET /tracks/42?"));
            detail.expect("unexpected extra request")
        });
        let sc =
            SoundCloud::with_transport(http.clone(), Arc::new(ClientIdSource::new(http)), base);
        sc.seed_client_id("test").await;
        Ok(sc
            .resolve("https://soundcloud.com/artist/track", None)
            .await?
            .into_track()
            .unwrap())
    }

    #[tokio::test]
    async fn track_detail_rejects_a_different_record() {
        let (http, base) = crate::test_http::serve(1, |_| {
            "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{\"id\":43,\"streamable\":true}"
        });
        let sc =
            SoundCloud::with_transport(http.clone(), Arc::new(ClientIdSource::new(http)), base);
        sc.seed_client_id("test").await;
        assert!(matches!(sc.track(42).await, Err(ScError::Other(_))));
    }

    #[tokio::test]
    async fn resolve_confirms_missing_streamable_only_for_the_same_track() {
        const COMPACT: &str = concat!(
            "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n",
            r#"{"kind":"track","id":42,"policy":"ALLOW","media":{"transcodings":[{"url":"/media/a","format":{"protocol":"hls"}}]}}"#
        );
        const FULL: &str = concat!(
            "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n",
            r#"{"id":42,"policy":"ALLOW","streamable":true,"media":{"transcodings":[{"url":"/media/b","format":{"protocol":"hls"}}]}}"#
        );
        let track = resolve_fixture(COMPACT, Some(FULL)).await.unwrap();
        assert_eq!(track.id, 42);
        assert!(track.has_full_stream());
        assert_eq!(track.transcodings()[0].url, "/media/b");

        let denied = "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{\"id\":42,\"streamable\":false}";
        let track = resolve_fixture(COMPACT, Some(denied)).await.unwrap();
        assert_eq!(track.streamable, Some(false));
        let other = "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{\"id\":43,\"streamable\":true}";
        assert!(matches!(
            resolve_fixture(COMPACT, Some(other)).await,
            Err(ScError::Other(_))
        ));
    }

    #[tokio::test]
    async fn resolve_does_not_refresh_a_complete_or_restricted_track() {
        let complete = concat!(
            "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n",
            r#"{"kind":"track","id":42,"policy":"ALLOW","streamable":true,"media":{"transcodings":[{"url":"/media/a"}]}}"#
        );
        assert!(resolve_fixture(complete, None)
            .await
            .unwrap()
            .has_full_stream());
        let blocked = concat!(
            "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n",
            r#"{"kind":"track","id":42,"policy":"ALLOW","access":"blocked","media":{"transcodings":[{"url":"/media/a"}]}}"#
        );
        let track = resolve_fixture(blocked, None).await.unwrap();
        assert_eq!(track.policy.as_deref(), Some("BLOCK"));
        assert_eq!(track.streamable, Some(false));
        let preview = concat!(
            "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n",
            r#"{"kind":"track","id":42,"policy":"SNIP","media":{"transcodings":[{"url":"/media/a"}]}}"#
        );
        assert!(resolve_fixture(preview, None).await.unwrap().is_snippet());
    }

    #[tokio::test]
    async fn resolve_preserves_only_explicit_regional_denials() {
        let regional = concat!(
            "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n",
            r#"{"kind":"track","id":42,"policy":"BLOCK","streamable":true,"geo_blocked":true}"#
        );
        let track = resolve_fixture(regional, None).await.unwrap();
        assert_eq!(track.policy.as_deref(), Some("GEO_BLOCKED"));
        assert_eq!(track.streamable, Some(false));
        assert!(!track.has_full_stream());

        for (reason, policy) in [
            ("GEO_BLOCKED", "GEO_BLOCKED"),
            ("COUNTRY", "GEO_BLOCKED"),
            ("region", "GEO_BLOCKED"),
            ("OTHER", "BLOCK"),
            ("", "BLOCK"),
        ] {
            let track = track_record(json!({
                "id": 42, "policy": "BLOCK", "blocked_reason": reason, "streamable": true
            }))
            .unwrap();
            assert_eq!(track.policy.as_deref(), Some(policy));
            assert_eq!(track.streamable, Some(false));
        }
    }

    #[test]
    fn edits_preserve_stub_ids_and_duplicates_and_require_a_complete_list() {
        let value = json!({"id": 8, "track_count": 3, "tracks": [{"id": 2}, {"id": 3}, {"id": 2}]});
        assert_eq!(playlist_ids(&value, 8).unwrap(), [2, 3, 2]);
        for value in [
            json!({"id": 8, "track_count": 2, "tracks": [{"id": 1}]}),
            json!({"id": 8, "tracks": [{"id": 1}]}),
            json!({"id": 8, "track_count": 1, "tracks": [null]}),
            json!({"id": 8}),
            json!({"id": 9, "track_count": 0, "tracks": []}),
        ] {
            assert!(playlist_ids(&value, 8).is_err());
        }
    }

    #[test]
    fn playlist_urns_must_match_their_kind_and_numeric_id() {
        let mut raw = json!({
            "id": 8, "urn": "soundcloud:playlists:8", "track_count": 1,
            "tracks": [{"id": 2, "urn": "soundcloud:tracks:2"}]
        });
        assert_eq!(playlist_ids(&raw, 8).unwrap(), [2]);
        raw["urn"] = json!("soundcloud:playlists:9");
        assert!(playlist_ids(&raw, 8).is_err());
        raw["urn"] = json!("soundcloud:playlists:8");
        for urn in [
            json!("soundcloud:tracks:3"),
            json!("soundcloud:users:2"),
            json!(2),
            Value::Null,
        ] {
            raw["tracks"][0]["urn"] = urn;
            assert!(playlist_ids(&raw, 8).is_err());
        }
    }

    async fn playlist_write_fixture(
        put: &'static str,
        readback: Option<&'static str>,
    ) -> SoundCloud {
        let (http, base) =
            crate::test_http::serve(1 + usize::from(readback.is_some()), move |req| {
                if req.starts_with("PUT /playlists/8?") {
                    return put;
                }
                assert!(req.starts_with("GET /playlists/8?"));
                readback.expect("unexpected readback")
            });
        let sc =
            SoundCloud::with_transport(http.clone(), Arc::new(ClientIdSource::new(http)), base);
        sc.seed_client_id("test").await;
        sc
    }

    #[tokio::test]
    async fn playlist_edits_reject_zero_ids_without_sending_requests() {
        let (http, base) = crate::test_http::serve(0, |_| unreachable!());
        let sc =
            SoundCloud::with_transport(http.clone(), Arc::new(ClientIdSource::new(http)), base);
        sc.seed_client_id("test").await;
        for result in [
            sc.add_track_to_playlist(8, 0).await,
            sc.remove_track_from_playlist(8, 0).await,
            sc.set_playlist_tracks(8, &[2, 0]).await,
            sc.set_playlist_tracks(0, &[2]).await,
        ] {
            assert!(matches!(result, Err(ScError::Other(_))));
        }
    }

    #[tokio::test]
    async fn playlist_write_requires_the_same_playlist_and_exact_track_order() {
        const SAVED: &str = concat!(
            "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n",
            r#"{"id":8,"track_count":3,"tracks":[{"id":2},{"id":3},{"id":2}]}"#
        );
        const ACK: &str = "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{\"id\":8}";
        const WRONG_ID: &str = "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{\"id\":9,\"track_count\":0,\"tracks\":[]}";
        let sc = playlist_write_fixture(SAVED, None).await;
        assert!(sc.set_playlist_tracks(8, &[2, 3, 2]).await.is_ok());
        let sc = playlist_write_fixture(WRONG_ID, None).await;
        assert!(sc.set_playlist_tracks(8, &[]).await.is_err());
        let sc = playlist_write_fixture(SAVED, None).await;
        assert!(sc.set_playlist_tracks(8, &[2, 2, 3]).await.is_err());
        let sc = playlist_write_fixture(ACK, Some(SAVED)).await;
        assert!(sc.set_playlist_tracks(8, &[2, 3, 2]).await.is_ok());
        let sc = playlist_write_fixture(ACK, Some(SAVED)).await;
        assert!(sc.set_playlist_tracks(8, &[2, 3]).await.is_err());
    }

    #[tokio::test]
    async fn media_resolution_skips_non_https_targets() {
        let (http, base) = crate::test_http::serve(4, |request| {
            if request.starts_with("GET /file?") {
                "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{\"url\":\"file:///track.mp3\"}"
            } else if request.starts_with("GET /http?") {
                "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{\"url\":\"http://cdn.example/track\"}"
            } else if request.starts_with("GET /port?") {
                "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{\"url\":\"https://cdn.example:8080/track\"}"
            } else {
                "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{\"url\":\"https://cdn.example/track?sig=test\"}"
            }
        });
        let ids = Arc::new(ClientIdSource::new(http.clone()));
        let sc = SoundCloud::with_transport(http, ids, base);
        sc.seed_client_id("fixture").await;
        let track: Track = serde_json::from_str(
            r#"{"id":8,"streamable":true,"media":{"transcodings":[
                {"url":"/file"},{"url":"/http"},{"url":"/port"},{"url":"/valid"}]}}"#,
        )
        .unwrap();
        let stream = sc.stream_info(&track, StreamKind::Playback).await.unwrap();
        assert_eq!(stream.url, "https://cdn.example/track?sig=test");
    }

    #[tokio::test]
    async fn production_transport_rejects_cleartext_before_connecting() {
        let sc = SoundCloud::new().unwrap();
        let err = sc
            .http()
            .get("http://127.0.0.1:0/")
            .send()
            .await
            .unwrap_err();
        assert!(err.is_builder());
    }

    #[test]
    fn account_requests_are_confined_to_the_api_origin() {
        let sc = SoundCloud::new().unwrap();
        assert!(sc.full_url("/me").is_ok());
        assert!(sc.full_url("https://api-v2.soundcloud.com/media/1").is_ok());
        for path in [
            "https://example.org/media",
            "//example.org/next",
            "http://api-v2.soundcloud.com/me",
        ] {
            assert!(sc.full_url(path).is_err());
        }
    }

    #[tokio::test]
    async fn logout_invalidates_pending_updates_and_clears_cookies() {
        let sc = SoundCloud::new().unwrap();
        sc.account
            .write()
            .await
            .replace(0, Session::new("one"))
            .unwrap();
        sc.set_web_cookies(Some("a=b".into())).await;
        let generation = sc.account.read().await.generation;
        sc.clear_session().await;
        let mut account = sc.account.write().await;
        assert!(account.replace(generation, Session::new("stale")).is_err());
        assert!(account.web_cookies.is_none());
        assert!(account.session.is_none());
    }

    #[tokio::test]
    async fn saves_me_id_and_propagates_forbidden_without_retrying() {
        let (http, base) = crate::test_http::serve(2, |request| {
            if request.starts_with("GET /me?") {
                return "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{\"id\":12}";
            }
            assert!(request.starts_with("PUT /users/12/track_likes/5?"));
            "HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\nforbidden"
        });
        let sc =
            SoundCloud::with_transport(http.clone(), Arc::new(ClientIdSource::new(http)), base);
        sc.seed_client_id("test").await;
        sc.account
            .write()
            .await
            .replace(0, Session::new("test"))
            .unwrap();
        assert_eq!(sc.me().await.unwrap().id, 12);
        assert_eq!(sc.session().await.unwrap().user_id, Some(12));
        assert!(matches!(
            sc.like(5).await,
            Err(ScError::Api { status: 403, .. })
        ));
    }
}
