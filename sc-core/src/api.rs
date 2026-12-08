use crate::client_id::ClientIdSource;
use crate::download;
use crate::error::{Result, ScError};
use crate::models::{ChartPage, Comment, Page, Playlist, Track, User};
use crate::session::Session;
use crate::stream::{self, StreamInfo, StreamKind};
use crate::USER_AGENT;
use reqwest::{Method, StatusCode};
use serde::de::DeserializeOwned;
use serde_json::Value;
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::Duration;
use futures_util::stream::{self as fut_stream, StreamExt};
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

/// Thin client over api-v2.
///
/// Every request carries a harvested `client_id`; account requests also carry
/// `Authorization: OAuth <token>`. A 401/403 drops the cached client_id and
/// retries once with a freshly harvested one.
pub struct SoundCloud {
    http: reqwest::Client,
    ids: Arc<ClientIdSource>,
    session: RwLock<Option<Session>>,
    refresh_lock: Mutex<()>,
    me_id: RwLock<Option<u64>>,
    web_cookies: RwLock<Option<String>>,
    base: String,
}

impl SoundCloud {
    pub fn new() -> Result<Self> {
        let http = reqwest::Client::builder()
            .user_agent(USER_AGENT)
            .gzip(true)
            .brotli(true)
            .tcp_nodelay(true)
            .pool_idle_timeout(Duration::from_secs(90))
            .connect_timeout(Duration::from_secs(10))
            .timeout(Duration::from_secs(45))
            .build()?;
        Ok(Self {
            ids: Arc::new(ClientIdSource::new(http.clone())),
            http,
            session: RwLock::new(None),
            refresh_lock: Mutex::new(()),
            me_id: RwLock::new(None),
            web_cookies: RwLock::new(None),
            base: API_BASE.to_string(),
        })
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
        *self.web_cookies.write().await = cookies.filter(|c| !c.trim().is_empty());
    }

    /// Verifies the token against api-auth before storing it. An expired
    /// access token with a refresh token is renewed first.
    pub async fn set_session(&self, mut session: Session) -> Result<()> {
        let client_id = self.ids.get().await?;
        if session.is_expired() && session.refresh_token.is_some() {
            let _ = session.refresh(&self.http, &client_id).await;
        }
        if let Err(err) = session.verify(&self.http, &client_id).await {
            if session.refresh_token.is_some() {
                session.refresh(&self.http, &client_id).await?;
                session.verify(&self.http, &client_id).await?;
            } else {
                return Err(err);
            }
        }
        *self.me_id.write().await = session.user_id;
        *self.session.write().await = Some(session);
        Ok(())
    }

    pub async fn clear_session(&self) {
        *self.session.write().await = None;
        *self.me_id.write().await = None;
        *self.web_cookies.write().await = None;
    }

    pub async fn session(&self) -> Option<Session> {
        self.session.read().await.clone()
    }

    // ---------------------------------------------------------------- transport

    fn full_url(&self, path: &str) -> String {
        if path.starts_with("http") {
            path.to_string()
        } else {
            format!("{}{}", self.base, path)
        }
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
        loop {
            let client_id = self.ids.get().await?;
            let mut url = Url::parse(&self.full_url(path))?;
            // Always replace any embedded client_id (e.g. from next_href or media
            // URLs) so a 401/403 rotation actually uses the freshly harvested id.
            let existing_pairs: Vec<(String, String)> = url
                .query_pairs()
                .filter(|(key, _)| key != "client_id")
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

            let auth = if include_auth {
                self.session
                    .read()
                    .await
                    .as_ref()
                    .map(|s| s.access_token.clone())
            } else {
                None
            };

            let mut req = self.http.request(method.clone(), url);
            if let Some(ref token) = auth {
                req = req.header(reqwest::header::AUTHORIZATION, format!("OAuth {token}"));
            }
            if include_auth {
                if let Some(cookies) = self.web_cookies.read().await.as_ref() {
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
            let text = resp.text().await.unwrap_or_default();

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
            if status == StatusCode::UNAUTHORIZED || status == StatusCode::FORBIDDEN {
                if include_auth && !refreshed {
                    refreshed = true;
                    if let Some(used_token) = auth.as_deref() {
                        let _guard = self.refresh_lock.lock().await;
                        let mut current = self.session.read().await.clone();
                        if let Some(session) = current.as_mut() {
                            if session.access_token != used_token {
                                // Another task already rotated the token.
                                continue;
                            }
                            if session.refresh_token.is_some()
                                && session.refresh(&self.http, &client_id).await.is_ok()
                            {
                                *self.session.write().await = current;
                                continue;
                            }
                        }
                    }
                }

                // A dead/rotated client_id looks exactly like this. Retry once.
                if attempt == 0 {
                    attempt = 1;
                    self.ids.invalidate().await;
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
            .ok_or_else(|| ScError::Other(format!("empty response for {path}")))
    }

    async fn get_public(&self, path: &str, extra: &[(&str, String)]) -> Result<Value> {
        self.call_inner(Method::GET, path, extra, None, false)
            .await?
            .ok_or_else(|| ScError::Other(format!("empty response for {path}")))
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
        let user: User = serde_json::from_value(self.get("/me", &[]).await?)?;
        *self.me_id.write().await = Some(user.id);
        Ok(user)
    }

    async fn current_user_id(&self) -> Result<u64> {
        if let Some(id) = *self.me_id.read().await {
            return Ok(id);
        }
        Ok(self.me().await?.id)
    }

    pub async fn track(&self, id: u64) -> Result<Track> {
        Ok(serde_json::from_value(
            self.get(&format!("/tracks/{id}"), &[]).await?,
        )?)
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
            "track" => Resolved::Track(Box::new(serde_json::from_value(value)?)),
            "playlist" | "album" => Resolved::Playlist(Box::new(serde_json::from_value(value)?)),
            "user" => Resolved::User(serde_json::from_value(value)?),
            other => Resolved::Unknown(other.to_string()),
        };

        if let Resolved::Track(track) = &mut resolved {
            track.secret_token = secret_token.map(str::to_string);
            if track.transcodings().is_empty() {
                let mut fresh = self.track(track.id).await?;
                fresh.secret_token = track.secret_token.clone();
                **track = fresh;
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
        let missing: Vec<u64> = playlist
            .tracks
            .iter()
            .filter(|track| track.title.is_empty())
            .map(|track| track.id)
            .collect();
        if missing.is_empty() {
            return Ok(());
        }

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
                if let Some(full) = fetched.remove(&slot.id) {
                    *slot = full;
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
        self.mutate(
            Method::PUT,
            &format!("/me/track_reposts/{track_id}"),
            None,
        )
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
    pub async fn set_playlist_tracks(&self, playlist_id: u64, track_ids: &[u64]) -> Result<Playlist> {
        let tracks: Vec<Value> = track_ids.iter().map(|id| serde_json::json!({ "id": id })).collect();
        let body = serde_json::json!({ "playlist": { "tracks": tracks } });
        let value = self
            .call(Method::PUT, &format!("/playlists/{playlist_id}"), &[], Some(&body))
            .await?
            .ok_or_else(|| ScError::Other("empty playlist response".into()))?;
        Ok(serde_json::from_value(value)?)
    }

    pub async fn add_track_to_playlist(&self, playlist_id: u64, track_id: u64) -> Result<Playlist> {
        let playlist = self.playlist(playlist_id).await?;
        let mut ids: Vec<u64> = playlist.tracks.iter().map(|t| t.id).collect();
        if !ids.contains(&track_id) {
            ids.push(track_id);
        }
        self.set_playlist_tracks(playlist_id, &ids).await
    }

    pub async fn remove_track_from_playlist(&self, playlist_id: u64, track_id: u64) -> Result<Playlist> {
        let playlist = self.playlist(playlist_id).await?;
        let ids: Vec<u64> = playlist
            .tracks
            .iter()
            .map(|t| t.id)
            .filter(|id| *id != track_id)
            .collect();
        self.set_playlist_tracks(playlist_id, &ids).await
    }

    // ------------------------------------------------------------------- stream

    pub async fn stream_info(&self, track: &Track, kind: StreamKind) -> Result<StreamInfo> {
        stream::resolve(self, track, kind).await
    }

    pub async fn download_track(&self, track: &Track, dir: &Path) -> Result<PathBuf> {
        download::save_track(self, track, dir).await
    }
}
