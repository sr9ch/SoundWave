//! UniFFI surface of `sc-core` for the SoundWave Android client.
//!
//! Everything here is transport-agnostic: records are plain data, the client
//! object owns one `SoundCloud` instance and exposes async methods. The Kotlin
//! side maps these records onto its Compose models.

use sc_core::{
    ChartPage, Comment, Playlist, Resolved, ScError, Session, SoundCloud, StreamKind, Track, User,
};
use serde::Deserialize;
use std::collections::{HashMap, HashSet, VecDeque};
use std::path::PathBuf;
use std::sync::{Arc, Mutex, RwLock};
use uniffi::{Enum, Record};

const MAX_CACHED_TRACKS: usize = 512;

#[derive(Default)]
struct TrackCache {
    entries: HashMap<u64, Track>,
    order: VecDeque<u64>,
}

impl TrackCache {
    fn get(&self, id: u64) -> Option<Track> {
        self.entries.get(&id).cloned()
    }

    fn insert(&mut self, track: Track) {
        let id = track.id;
        if let std::collections::hash_map::Entry::Occupied(mut entry) = self.entries.entry(id) {
            entry.insert(track);
            return;
        }
        while self.entries.len() >= MAX_CACHED_TRACKS {
            if let Some(oldest) = self.order.pop_front() {
                self.entries.remove(&oldest);
            } else {
                break;
            }
        }
        self.order.push_back(id);
        self.entries.insert(id, track);
    }
}

uniffi::setup_scaffolding!();

const ALL_MUSIC: &str = "soundcloud:genres:all-music";

// --------------------------------------------------------------------- errors

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum FfiError {
    #[error("network: {detail}")]
    Network { detail: String },
    #[error("authorization required: {detail}")]
    Auth { detail: String },
    #[error("api {status}: {detail}")]
    Api { status: u16, detail: String },
    #[error("no playable stream for track {track_id}")]
    NoStream { track_id: u64 },
    #[error("track {track_id} is a 30s preview only (Go+ required)")]
    Preview { track_id: u64 },
    #[error("track {track_id} is DRM protected (Widevine/FairPlay)")]
    Drm { track_id: u64 },
    #[error("io: {detail}")]
    Io { detail: String },
    #[error("{detail}")]
    Other { detail: String },
}

impl From<ScError> for FfiError {
    fn from(err: ScError) -> Self {
        match err {
            ScError::Http(e) => FfiError::Network {
                detail: e.to_string(),
            },
            ScError::Json(e) => FfiError::Other {
                detail: format!("json: {e}"),
            },
            ScError::Io(e) => FfiError::Io {
                detail: e.to_string(),
            },
            ScError::Url(e) => FfiError::Other {
                detail: format!("url: {e}"),
            },
            ScError::Api { status, body } => FfiError::Api {
                status,
                detail: body,
            },
            ScError::Unauthorized => FfiError::Auth {
                detail: "oauth token missing, expired or revoked".into(),
            },
            ScError::NoClientId(msg) => FfiError::Network { detail: msg },
            ScError::NoStream(id) => FfiError::NoStream { track_id: id },
            ScError::Preview(id) => FfiError::Preview { track_id: id },
            ScError::Drm(id) => FfiError::Drm { track_id: id },
            ScError::Hls(msg) => FfiError::Other {
                detail: format!("hls: {msg}"),
            },
            ScError::Other(msg) => FfiError::Other { detail: msg },
        }
    }
}

// -------------------------------------------------------------------- records

#[derive(Debug, Clone, Record)]
pub struct FfiSession {
    pub access_token: String,
    pub refresh_token: Option<String>,
    pub expires_at: Option<i64>,
    pub user_id: Option<u64>,
}

#[derive(Debug, Clone, Record)]
pub struct FfiUser {
    pub id: u64,
    pub username: String,
    pub full_name: Option<String>,
    pub permalink_url: Option<String>,
    pub avatar_url: Option<String>,
    pub city: Option<String>,
    pub country_code: Option<String>,
    pub followers_count: u64,
    pub followings_count: u64,
    pub track_count: u64,
    pub playlist_count: u64,
    pub verified: bool,
}

#[derive(Debug, Clone, Record)]
pub struct FfiTranscoding {
    pub preset: String,
    pub quality: String,
    pub protocol: String,
    pub mime_type: String,
    pub drm: bool,
    pub snipped: bool,
}

#[derive(Debug, Clone, Record)]
pub struct FfiTrack {
    pub id: u64,
    pub title: String,
    pub description: Option<String>,
    pub artist: String,
    pub artist_id: Option<u64>,
    pub artist_handle: Option<String>,
    pub artist_avatar_url: Option<String>,
    pub artist_verified: bool,
    pub genre: Option<String>,
    pub label_name: Option<String>,
    pub duration_ms: u64,
    pub playback_count: u64,
    pub likes_count: u64,
    pub comments_count: u64,
    pub is_liked: bool,
    pub is_reposted: bool,
    pub artwork_url: Option<String>,
    pub waveform_url: Option<String>,
    pub permalink_url: Option<String>,
    pub created_at: Option<String>,
    pub tags: Vec<String>,
    pub policy: Option<String>,
    pub streamable: bool,
    pub downloadable: bool,
    pub is_snippet: bool,
    pub has_drm: bool,
    pub secret_token: Option<String>,
    pub transcodings: Vec<FfiTranscoding>,
}

#[derive(Debug, Clone, Record)]
pub struct FfiComment {
    pub id: u64,
    pub body: String,
    pub timestamp_ms: u64,
    pub created_at: Option<String>,
    pub author: String,
    pub author_id: Option<u64>,
    pub author_avatar_url: Option<String>,
}

#[derive(Debug, Clone, Record)]
pub struct FfiPlaylist {
    pub id: u64,
    pub title: String,
    pub description: Option<String>,
    pub permalink_url: Option<String>,
    pub artwork_url: Option<String>,
    pub duration_ms: u64,
    pub track_count: u64,
    pub likes_count: u64,
    pub is_album: bool,
    pub user: Option<FfiUser>,
    pub tracks: Vec<FfiTrack>,
}

#[derive(Debug, Clone, Record)]
pub struct FfiStream {
    pub url: String,
    /// `progressive` or `hls`
    pub protocol: String,
    pub preset: String,
    pub quality: String,
    pub mime_type: String,
}

#[derive(Debug, Clone, Record)]
pub struct FfiSearchResults {
    pub tracks: Vec<FfiTrack>,
    pub playlists: Vec<FfiPlaylist>,
    pub users: Vec<FfiUser>,
}

#[derive(Debug, Clone, Record)]
pub struct FfiFeedItem {
    pub track: FfiTrack,
    pub reposted_by: Option<String>,
    pub created_at: Option<String>,
}

#[derive(Debug, Clone, Record)]
pub struct FfiHome {
    pub quick_picks: Vec<FfiTrack>,
    pub trending: Vec<FfiTrack>,
    pub personalized: bool,
}

#[derive(Debug, Clone, Record)]
pub struct FfiLibrary {
    pub likes: Vec<FfiTrack>,
    pub playlists: Vec<FfiPlaylist>,
    pub followings: Vec<FfiUser>,
    pub user: FfiUser,
}

#[derive(Debug, Clone, Enum)]
pub enum FfiResolved {
    Track(FfiTrack),
    Playlist(FfiPlaylist),
    User(FfiUser),
    Unknown(String),
}

// --------------------------------------------------------------- conversion

fn handle_from_url(url: &Option<String>) -> Option<String> {
    let raw = url.as_deref()?;
    let slug = raw.trim_end_matches('/').rsplit('/').next()?;
    if slug.is_empty() || slug == "soundcloud.com" {
        None
    } else {
        Some(slug.to_string())
    }
}

fn tags(raw: &Option<String>) -> Vec<String> {
    let mut result = Vec::new();
    for (index, group) in raw.as_deref().unwrap_or_default().split('"').enumerate() {
        if index % 2 == 0 {
            result.extend(group.split_whitespace().map(str::to_owned));
        } else if !group.trim().is_empty() {
            result.push(group.trim().to_owned());
        }
    }
    result
}

/// Charts and search include region-blocked (`BLOCK`), deleted stubs, and
/// preview-only (`SNIP`) tracks. Keep them out of collections the user can play.
fn playable(track: &Track) -> bool {
    let policy_ok = matches!(
        track.playback_policy(),
        None | Some("ALLOW") | Some("MONETIZE") | Some("AD_SUPPORTED")
    );
    !track.title.is_empty()
        && track.streamable != Some(false)
        && policy_ok
        && (track.transcodings().is_empty() || track.transcodings().iter().any(|t| t.is_playable()))
        && !track.is_snippet()
}

fn stale_metadata(err: &ScError) -> bool {
    matches!(
        err,
        ScError::Api {
            status: 404 | 410,
            ..
        } | ScError::NoStream(_)
    )
}

fn map_user(user: &User) -> FfiUser {
    FfiUser {
        id: user.id,
        username: user.username.clone(),
        full_name: user.full_name.clone(),
        permalink_url: user.permalink_url.clone(),
        avatar_url: user.avatar_url.clone(),
        city: user.city.clone(),
        country_code: user.country_code.clone(),
        followers_count: user.followers_count.unwrap_or(0),
        followings_count: user.followings_count.unwrap_or(0),
        track_count: user.track_count.unwrap_or(0),
        playlist_count: user.playlist_count.unwrap_or(0),
        verified: user.verified.unwrap_or(false),
    }
}

fn map_transcoding(t: &sc_core::Transcoding) -> FfiTranscoding {
    FfiTranscoding {
        preset: t.preset.clone(),
        quality: t.quality.clone(),
        protocol: t.protocol().to_string(),
        mime_type: t.mime().to_string(),
        drm: t.is_drm(),
        snipped: t.snipped.unwrap_or(false),
    }
}

fn map_comment(comment: &Comment) -> FfiComment {
    FfiComment {
        id: comment.id,
        body: comment.body.clone(),
        timestamp_ms: comment.timestamp_ms(),
        created_at: comment.created_at.clone(),
        author: comment
            .user
            .as_ref()
            .map(|u| u.username.clone())
            .unwrap_or_else(|| "Unknown".into()),
        author_id: comment.user_id.or(comment.user.as_ref().map(|u| u.id)),
        author_avatar_url: comment.user.as_ref().and_then(|u| u.avatar_url.clone()),
    }
}

#[derive(Debug, Deserialize)]
struct StreamEntry {
    #[serde(default, rename = "type")]
    kind: String,
    #[serde(default)]
    created_at: Option<String>,
    #[serde(default)]
    user: Option<User>,
    #[serde(default)]
    track: Option<Track>,
}

type StreamPage = sc_core::Page<StreamEntry>;

// -------------------------------------------------------------------- client

/// One live connection to api-v2. Cheap to clone on the Kotlin side (Arc).
#[derive(uniffi::Object)]
pub struct ScClient {
    core: Arc<SoundCloud>,
    /// Reposts done in this process; api-v2 does not echo that flag on tracks.
    reposted: Mutex<HashSet<u64>>,
    /// Recently seen full tracks (with transcoding URLs) so `stream_url` skips
    /// an extra `/tracks/{id}` round-trip on tap-to-play.
    tracks_cache: RwLock<TrackCache>,
}

#[uniffi::export(async_runtime = "tokio")]
impl ScClient {
    #[uniffi::constructor]
    pub fn new() -> Result<Arc<Self>, FfiError> {
        let core = SoundCloud::new()?;
        Ok(Arc::new(Self {
            core: Arc::new(core),
            reposted: Mutex::new(HashSet::new()),
            tracks_cache: RwLock::new(TrackCache::default()),
        }))
    }

    /// Inject a client_id copied from DevTools instead of harvesting.
    pub async fn set_client_id(&self, client_id: String) -> Result<(), FfiError> {
        self.core.seed_client_id(client_id).await;
        Ok(())
    }

    pub async fn client_id(&self) -> Result<String, FfiError> {
        Ok(self.core.client_id().await?)
    }

    pub async fn set_web_cookies(&self, cookies: Option<String>) {
        self.core.set_web_cookies(cookies).await;
    }

    /// Accepts a bare oauth token, `oauth_token=...`, or a full cookie header.
    /// Verifies it against api-auth, then loads `/me`.
    pub async fn login(
        &self,
        token: String,
        refresh_token: Option<String>,
        expires_at: Option<i64>,
    ) -> Result<FfiUser, FfiError> {
        let mut session = Session::from_cookie(&token);
        session.refresh_token = refresh_token;
        session.expires_at = expires_at;
        let me = self.core.set_session_and_me(session).await?;
        self.clear_account_cache();
        Ok(map_user(&me))
    }

    /// Current session, including a rotated refresh token, for persistence.
    pub async fn session_info(&self) -> Option<FfiSession> {
        self.core.session().await.map(|session| FfiSession {
            access_token: session.access_token,
            refresh_token: session.refresh_token,
            expires_at: session.expires_at,
            user_id: session.user_id,
        })
    }

    pub async fn logout(&self) -> Result<(), FfiError> {
        self.core.clear_session().await;
        self.clear_account_cache();
        Ok(())
    }

    /// `None` when there is no session or the token is no longer accepted.
    pub async fn current_user(&self) -> Result<Option<FfiUser>, FfiError> {
        if self.core.session().await.is_none() {
            return Ok(None);
        }
        match self.core.me().await {
            Ok(user) => Ok(Some(map_user(&user))),
            Err(ScError::Unauthorized) => Ok(None),
            Err(err) => Err(err.into()),
        }
    }

    // --------------------------------------------------------------- catalog

    pub async fn track(&self, id: u64) -> Result<FfiTrack, FfiError> {
        let track = self.core.track(id).await?;
        Ok(self.map_track(&track))
    }

    pub async fn user(&self, id: u64) -> Result<FfiUser, FfiError> {
        let user = self.core.user(id).await?;
        Ok(map_user(&user))
    }

    pub async fn resolve(
        &self,
        url: String,
        secret_token: Option<String>,
    ) -> Result<FfiResolved, FfiError> {
        let resolved = self.core.resolve(&url, secret_token.as_deref()).await?;
        Ok(match resolved {
            Resolved::Track(track) => FfiResolved::Track(self.map_track(&track)),
            Resolved::Playlist(playlist) => FfiResolved::Playlist(self.map_playlist(&playlist)),
            Resolved::User(user) => FfiResolved::User(map_user(&user)),
            Resolved::Unknown(kind) => FfiResolved::Unknown(kind),
        })
    }

    pub async fn search(&self, query: String, limit: u32) -> Result<FfiSearchResults, FfiError> {
        let (tracks_res, playlists_res, users_res) = tokio::join!(
            self.core.search_tracks(&query, limit),
            self.core.search_playlists(&query, limit),
            self.core.search_users(&query, limit)
        );
        if playlists_res.is_err() && users_res.is_err() {
            if let Err(err) = tracks_res {
                return Err(err.into());
            }
        }
        Ok(FfiSearchResults {
            tracks: tracks_res
                .map(|p| {
                    p.collection
                        .iter()
                        .filter(|t| playable(t))
                        .map(|t| self.map_track(t))
                        .collect()
                })
                .unwrap_or_default(),
            playlists: playlists_res
                .map(|p| {
                    p.collection
                        .iter()
                        .map(|pl| self.map_playlist(pl))
                        .collect()
                })
                .unwrap_or_default(),
            users: users_res
                .map(|p| p.collection.iter().map(map_user).collect())
                .unwrap_or_default(),
        })
    }

    /// Charts for everyone; if a session is active, `/stream` is fetched in
    /// parallel and becomes the quick-pick row.
    pub async fn home(&self, limit: u32) -> Result<FfiHome, FfiError> {
        // Charts are public. Asking them without OAuth avoids account geo-blocks
        // while reusing the existing HTTP/2 connection pool.
        let has_session = self.core.session().await.is_some();
        let (chart_res, stream_opt) = tokio::join!(
            self.core.charts_public("trending", ALL_MUSIC, limit),
            async {
                if has_session {
                    self.core.home(limit).await.ok()
                } else {
                    None
                }
            }
        );

        let mut chart_err: Option<ScError> = None;
        let trending: Vec<Track> = match chart_res {
            Ok(chart_page) => {
                let page: ChartPage = chart_page;
                page.collection
                    .into_iter()
                    .filter_map(|entry| entry.track)
                    .filter(playable)
                    .collect()
            }
            Err(err) => {
                chart_err = Some(err);
                Vec::new()
            }
        };

        // Region-blocked or unavailable charts can arrive empty or return an error.
        // Search can populate quick picks but must never masquerade as a chart.
        let mut suggestions = Vec::new();
        if trending.is_empty() && !matches!(chart_err, Some(ScError::Api { status: 429, .. })) {
            for query in ["lofi", "house", "music"] {
                if let Ok(page) = self.core.search_tracks(query, limit).await {
                    suggestions = page
                        .collection
                        .into_iter()
                        .filter(playable)
                        .take(8)
                        .collect();
                    if !suggestions.is_empty() {
                        break;
                    }
                }
            }
        }

        let mut personalized = false;
        let mut feed: Vec<Track> = Vec::new();
        if let Some(value) = stream_opt {
            if let Ok(page) = serde_json::from_value::<StreamPage>(value) {
                feed = page
                    .collection
                    .into_iter()
                    .filter_map(|entry| entry.track)
                    .collect();
                feed.retain(playable);
                personalized = !feed.is_empty();
            }
        }

        if trending.is_empty() && suggestions.is_empty() && !personalized {
            if let Some(err) = chart_err {
                return Err(err.into());
            }
        }

        let quick_source = if personalized {
            &feed
        } else if trending.is_empty() {
            &suggestions
        } else {
            &trending
        };
        let quick_picks = quick_source
            .iter()
            .take(8)
            .map(|t| self.map_track(t))
            .collect();

        Ok(FfiHome {
            quick_picks,
            trending: trending.iter().map(|t| self.map_track(t)).collect(),
            personalized,
        })
    }

    pub async fn following_feed(&self, limit: u32) -> Result<Vec<FfiFeedItem>, FfiError> {
        let value = self.core.home(limit).await?;
        let page: StreamPage = serde_json::from_value(value).map_err(|e| FfiError::Other {
            detail: format!("json: {e}"),
        })?;
        Ok(page
            .collection
            .into_iter()
            .filter_map(|entry| {
                let track = entry.track?;
                if !playable(&track) {
                    return None;
                }
                let reposted_by = if entry.kind.to_ascii_lowercase().contains("repost") {
                    entry.user.map(|u| u.username).filter(|u| !u.is_empty())
                } else {
                    None
                };
                Some(FfiFeedItem {
                    track: self.map_track(&track),
                    reposted_by,
                    created_at: entry.created_at,
                })
            })
            .collect())
    }

    pub async fn comments(&self, track_id: u64, limit: u32) -> Result<Vec<FfiComment>, FfiError> {
        let page = self.core.track_comments(track_id, limit).await?;
        Ok(page.collection.iter().map(map_comment).collect())
    }

    pub async fn post_comment(
        &self,
        track_id: u64,
        body: String,
        timestamp_ms: u64,
    ) -> Result<FfiComment, FfiError> {
        let comment = self
            .core
            .post_comment(track_id, &body, timestamp_ms)
            .await?;
        Ok(map_comment(&comment))
    }

    pub async fn related_tracks(
        &self,
        track_id: u64,
        limit: u32,
    ) -> Result<Vec<FfiTrack>, FfiError> {
        let page = self.core.related_tracks(track_id, limit).await?;
        Ok(page
            .collection
            .iter()
            .filter(|t| playable(t))
            .map(|t| self.map_track(t))
            .collect())
    }

    // ----------------------------------------------------------------- social

    pub async fn like(&self, track_id: u64) -> Result<(), FfiError> {
        Ok(self.core.like(track_id).await?)
    }

    pub async fn unlike(&self, track_id: u64) -> Result<(), FfiError> {
        Ok(self.core.unlike(track_id).await?)
    }

    pub async fn repost(&self, track_id: u64) -> Result<(), FfiError> {
        self.core.repost(track_id).await?;
        self.reposted
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .insert(track_id);
        Ok(())
    }

    pub async fn unrepost(&self, track_id: u64) -> Result<(), FfiError> {
        self.core.unrepost(track_id).await?;
        self.reposted
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .remove(&track_id);
        Ok(())
    }

    pub async fn follow(&self, user_id: u64) -> Result<(), FfiError> {
        Ok(self.core.follow(user_id).await?)
    }

    pub async fn unfollow(&self, user_id: u64) -> Result<(), FfiError> {
        Ok(self.core.unfollow(user_id).await?)
    }

    // -------------------------------------------------------------- playlists

    pub async fn playlist(&self, id: u64) -> Result<FfiPlaylist, FfiError> {
        let playlist: Playlist = self.core.playlist(id).await?;
        Ok(self.map_playlist(&playlist))
    }

    pub async fn my_playlists(&self, limit: u32) -> Result<Vec<FfiPlaylist>, FfiError> {
        let page = self.core.my_playlists(limit).await?;
        Ok(page
            .collection
            .iter()
            .map(|p| self.map_playlist(p))
            .collect())
    }

    pub async fn user_playlists(
        &self,
        user_id: u64,
        limit: u32,
    ) -> Result<Vec<FfiPlaylist>, FfiError> {
        let page = self.core.user_playlists(user_id, limit).await?;
        Ok(page
            .collection
            .iter()
            .map(|p| self.map_playlist(p))
            .collect())
    }

    pub async fn create_playlist(&self, title: String) -> Result<FfiPlaylist, FfiError> {
        let playlist = self.core.create_playlist(&title).await?;
        Ok(self.map_playlist(&playlist))
    }

    pub async fn add_track_to_playlist(
        &self,
        playlist_id: u64,
        track_id: u64,
    ) -> Result<FfiPlaylist, FfiError> {
        let playlist = self
            .core
            .add_track_to_playlist(playlist_id, track_id)
            .await?;
        Ok(self.map_playlist(&playlist))
    }

    pub async fn remove_track_from_playlist(
        &self,
        playlist_id: u64,
        track_id: u64,
    ) -> Result<FfiPlaylist, FfiError> {
        let playlist = self
            .core
            .remove_track_from_playlist(playlist_id, track_id)
            .await?;
        Ok(self.map_playlist(&playlist))
    }

    pub async fn user_tracks(&self, user_id: u64, limit: u32) -> Result<Vec<FfiTrack>, FfiError> {
        let page = self.core.user_tracks(user_id, limit).await?;
        Ok(page
            .collection
            .iter()
            .filter(|t| playable(t))
            .map(|t| self.map_track(t))
            .collect())
    }

    pub async fn user_likes(&self, user_id: u64, limit: u32) -> Result<Vec<FfiTrack>, FfiError> {
        let page = self.core.user_likes(user_id, limit).await?;
        Ok(page
            .collection
            .iter()
            .filter(|t| playable(t))
            .map(|t| self.map_track(t))
            .collect())
    }

    pub async fn followings(&self, user_id: u64, limit: u32) -> Result<Vec<FfiUser>, FfiError> {
        let page = self.core.followings(user_id, limit).await?;
        Ok(page.collection.iter().map(map_user).collect())
    }

    /// One call behind the Library tab: likes, own playlists, followings.
    pub async fn library(&self, limit: u32) -> Result<FfiLibrary, FfiError> {
        let user = self.core.me().await?;
        let (likes, playlists, followings) = tokio::join!(
            self.core.user_likes(user.id, limit),
            self.core.my_playlists(limit),
            self.core.followings(user.id, limit)
        );
        if playlists.is_err() && followings.is_err() {
            if let Err(err) = likes {
                return Err(err.into());
            }
        }
        Ok(FfiLibrary {
            likes: likes
                .map(|p| {
                    p.collection
                        .iter()
                        .filter(|t| playable(t))
                        .map(|t| self.map_track(t))
                        .collect()
                })
                .unwrap_or_default(),
            playlists: playlists
                .map(|p| {
                    p.collection
                        .iter()
                        .map(|pl| self.map_playlist(pl))
                        .collect()
                })
                .unwrap_or_default(),
            followings: followings
                .map(|p| p.collection.iter().map(map_user).collect())
                .unwrap_or_default(),
            user: map_user(&user),
        })
    }

    // ------------------------------------------------------------------ media

    pub async fn streams(&self, track_id: u64) -> Result<Vec<FfiTranscoding>, FfiError> {
        let track = self.core.track(track_id).await?;
        Ok(track.transcodings().iter().map(map_transcoding).collect())
    }

    /// `kind` is `playback`, `data_saver` or `download`. Returns the signed CDN url Media3
    /// can play directly. Uses cached track metadata when available to cut
    /// tap-to-play latency in half.
    pub async fn stream_url(
        &self,
        track_id: u64,
        kind: String,
        secret_token: Option<String>,
    ) -> Result<FfiStream, FfiError> {
        let kind = match kind.as_str() {
            "download" => StreamKind::Download,
            "data_saver" => StreamKind::DataSaver,
            _ => StreamKind::Playback,
        };
        let cached = self
            .tracks_cache
            .read()
            .unwrap_or_else(|e| e.into_inner())
            .get(track_id);

        let info = if let Some(mut cached_track) = cached.filter(|t| !t.transcodings().is_empty()) {
            if secret_token.is_some() {
                cached_track.secret_token = secret_token.clone();
            }
            match self.core.stream_info(&cached_track, kind).await {
                Ok(info) => info,
                Err(err) if stale_metadata(&err) => {
                    let fresh = self
                        .core
                        .track_with_secret(track_id, cached_track.secret_token.as_deref())
                        .await?;
                    self.cache_track(&fresh);
                    self.core.stream_info(&fresh, kind).await?
                }
                Err(err) => return Err(err.into()),
            }
        } else {
            let track = self
                .core
                .track_with_secret(track_id, secret_token.as_deref())
                .await?;
            self.cache_track(&track);
            self.core.stream_info(&track, kind).await?
        };
        Ok(FfiStream {
            url: info.url,
            protocol: match info.protocol {
                sc_core::Protocol::Progressive => "progressive".into(),
                sc_core::Protocol::Hls => "hls".into(),
            },
            preset: info.preset,
            quality: info.quality,
            mime_type: info.mime,
        })
    }

    /// Saves the best stream to `dir` and returns the final path.
    pub async fn download(
        &self,
        track_id: u64,
        dir: String,
        secret_token: Option<String>,
    ) -> Result<String, FfiError> {
        // Reuse cached track metadata when available to skip an extra `/tracks/{id}` RTT.
        let dir = PathBuf::from(dir);
        let cached = self
            .tracks_cache
            .read()
            .unwrap_or_else(|e| e.into_inner())
            .get(track_id);

        if let Some(mut cached_track) = cached.filter(|t| !t.transcodings().is_empty()) {
            if secret_token.is_some() {
                cached_track.secret_token = secret_token.clone();
            }
            match self.core.download_track(&cached_track, &dir).await {
                Ok(path) => return Ok(path.to_string_lossy().into_owned()),
                Err(err) if stale_metadata(&err) => {}
                Err(err) => return Err(err.into()),
            }
        }

        let track = self
            .core
            .track_with_secret(track_id, secret_token.as_deref())
            .await?;
        self.cache_track(&track);
        let path = self.core.download_track(&track, &dir).await?;
        Ok(path.to_string_lossy().into_owned())
    }
}

impl ScClient {
    fn clear_account_cache(&self) {
        self.reposted
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .clear();
        *self.tracks_cache.write().unwrap_or_else(|e| e.into_inner()) = TrackCache::default();
    }

    fn cache_track(&self, track: &Track) {
        if track.transcodings().is_empty() || track.secret_token.is_some() {
            return;
        }
        let mut cache = self.tracks_cache.write().unwrap_or_else(|e| e.into_inner());
        cache.insert(track.clone());
    }

    fn map_track(&self, track: &Track) -> FfiTrack {
        self.cache_track(track);
        let artist = track.user.as_ref();
        let policy = track.playback_policy();
        FfiTrack {
            id: track.id,
            title: track.title.clone(),
            description: track.description.clone(),
            artist: artist
                .map(|u| u.username.clone())
                .unwrap_or_else(|| "Unknown".into()),
            artist_id: artist.map(|u| u.id),
            artist_handle: artist.and_then(|u| handle_from_url(&u.permalink_url)),
            artist_avatar_url: artist.and_then(|u| u.avatar_url.clone()),
            artist_verified: artist.and_then(|u| u.verified).unwrap_or(false),
            genre: track.genre.clone(),
            label_name: track.label_name.clone(),
            duration_ms: track.duration.unwrap_or(0),
            playback_count: track.playback_count.unwrap_or(0),
            likes_count: track.likes_count.unwrap_or(0),
            comments_count: track.comment_count.unwrap_or(0),
            is_liked: track.user_favorite.unwrap_or(false),
            is_reposted: self
                .reposted
                .lock()
                .unwrap_or_else(|e| e.into_inner())
                .contains(&track.id),
            artwork_url: track.artwork_url.clone(),
            waveform_url: track.waveform_url.clone(),
            permalink_url: track.permalink_url.clone(),
            created_at: track.created_at.clone(),
            tags: tags(&track.tag_list),
            policy: policy.map(str::to_owned),
            streamable: track.streamable.unwrap_or(false)
                && !matches!(policy, Some("BLOCK" | "GEO_BLOCKED")),
            downloadable: track.downloadable.unwrap_or(false),
            is_snippet: track.is_snippet(),
            has_drm: track.has_drm(),
            secret_token: track.secret_token.clone(),
            transcodings: track.transcodings().iter().map(map_transcoding).collect(),
        }
    }

    fn map_playlist(&self, playlist: &Playlist) -> FfiPlaylist {
        // A preview-only track can still supply the album cover.
        let artwork_url = playlist
            .artwork_url
            .iter()
            .chain(
                playlist
                    .tracks
                    .iter()
                    .filter_map(|t| t.artwork_url.as_ref()),
            )
            .chain(playlist.user.as_ref().and_then(|u| u.avatar_url.as_ref()))
            .map(|url| url.trim())
            .find(|url| !url.is_empty() && !url.eq_ignore_ascii_case("null"))
            .map(str::to_owned);
        FfiPlaylist {
            id: playlist.id,
            title: playlist.title.clone(),
            description: playlist.description.clone(),
            permalink_url: playlist.permalink_url.clone(),
            artwork_url,
            duration_ms: playlist.duration.unwrap_or(0),
            track_count: playlist.track_count.unwrap_or(playlist.tracks.len() as u64),
            likes_count: playlist.likes_count.unwrap_or(0),
            is_album: playlist.is_album.unwrap_or(false),
            user: playlist.user.as_ref().map(map_user),
            tracks: playlist
                .tracks
                .iter()
                .filter(|t| playable(t))
                .map(|t| self.map_track(t))
                .collect(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn album_cover_precedes_track_art_and_survives_playability_filtering() {
        let client = ScClient::new().unwrap();
        let mut album: Playlist = serde_json::from_str(
            r#"{
                "id":1, "is_album":true, "artwork_url":"https://img.example/album.jpg",
                "user":{"id":2,"avatar_url":"https://img.example/avatar.jpg"},
                "tracks":[
                    {"id":3,"artwork_url":" "},
                    {"id":4,"title":"Preview","policy":"SNIP","artwork_url":"https://img.example/first.jpg"},
                    {"id":5,"title":"Full","artwork_url":"https://img.example/second.jpg"}
                ]
            }"#,
        )
        .unwrap();
        assert_eq!(
            client.map_playlist(&album).artwork_url.as_deref(),
            Some("https://img.example/album.jpg")
        );
        album.artwork_url = Some("  ".into());
        let mapped = client.map_playlist(&album);
        assert_eq!(
            mapped.artwork_url.as_deref(),
            Some("https://img.example/first.jpg")
        );
        assert_eq!(mapped.tracks.len(), 1);
        assert_eq!(mapped.tracks[0].id, 5);
    }

    #[test]
    fn playlist_without_cover_or_track_art_uses_curator_avatar_if_present() {
        let client = ScClient::new().unwrap();
        let mut playlist: Playlist = serde_json::from_str(
            r#"{"id":1,"user":{"id":2,"avatar_url":"https://img.example/avatar.jpg"},
                "tracks":[{"id":3},{"id":4,"artwork_url":"null"}]}"#,
        )
        .unwrap();
        assert_eq!(
            client.map_playlist(&playlist).artwork_url.as_deref(),
            Some("https://img.example/avatar.jpg")
        );
        playlist.user = None;
        assert_eq!(client.map_playlist(&playlist).artwork_url, None);
    }

    #[test]
    fn preserves_quoted_multiword_tags() {
        assert_eq!(
            tags(&Some(r#"pop "deep house" "indie rock" jazz"#.into())),
            ["pop", "deep house", "indie rock", "jazz"]
        );
    }

    #[test]
    fn nested_tracks_respect_access_even_when_policy_says_allow() {
        let page: sc_core::Page<Track> = serde_json::from_str(
            r#"{"collection":[
            {"id":1,"title":"One","streamable":true,"policy":"ALLOW","access":"blocked"},
            {"id":2,"title":"Two","streamable":true,"policy":"ALLOW","access":"preview"},
            {"id":3,"title":"Three","streamable":true,"policy":"ALLOW","blocked_reason":"COUNTRY"},
            {"id":4,"title":"Four","streamable":true,"policy":"ALLOW","access":"playable"}
        ]}"#,
        )
        .unwrap();
        let client = ScClient::new().unwrap();
        for (track, policy) in page
            .collection
            .iter()
            .zip(["BLOCK", "SNIP", "GEO_BLOCKED", "ALLOW"])
        {
            assert_eq!(playable(track), track.id == 4);
            assert_eq!(track.has_full_stream(), track.id == 4);
            let mapped = client.map_track(track);
            assert_eq!(mapped.policy.as_deref(), Some(policy));
            assert_eq!(mapped.is_snippet, track.id == 2);
            assert_eq!(mapped.streamable, matches!(track.id, 2 | 4));
        }
    }

    #[test]
    fn link_result_preserves_regional_policy() {
        let client = ScClient::new().unwrap();
        let track = Track {
            id: 42,
            title: "Track".into(),
            policy: Some("GEO_BLOCKED".into()),
            streamable: Some(false),
            ..Default::default()
        };
        assert!(!playable(&track));
        let mapped = client.map_track(&track);
        assert_eq!(mapped.policy.as_deref(), Some("GEO_BLOCKED"));
        assert!(!mapped.streamable);
    }

    #[test]
    fn ordinary_streams_remain_playable_in_mixed_catalog_entries() {
        let mut track: Track = serde_json::from_str(r#"{"id":42,"title":"Title","media":{"transcodings":[{"url":"https://example.org/encrypted-hls"},{"url":"https://example.org/progressive"}]}}"#).unwrap();
        assert!(playable(&track));
        track.media.as_mut().unwrap().transcodings.pop();
        assert!(!playable(&track));
    }

    #[tokio::test]
    async fn logout_drops_track_and_repost_cache() {
        let client = ScClient::new().unwrap();
        let track: Track = serde_json::from_str(
            r#"{"id":42,"media":{"transcodings":[{"url":"https://example.org/hls"}]}}"#,
        )
        .unwrap();
        client.cache_track(&track);
        client.reposted.lock().unwrap().insert(42);
        assert!(client.tracks_cache.read().unwrap().get(42).is_some());
        client.logout().await.unwrap();
        assert!(client.tracks_cache.read().unwrap().get(42).is_none());
        assert!(client.reposted.lock().unwrap().is_empty());
    }

    #[test]
    fn playable_rejects_stubs_unstreamable_and_snippets() {
        let stub = Track {
            id: 1,
            ..Default::default()
        };
        assert!(!playable(&stub));

        let mut ok = Track {
            id: 2,
            title: "Track".into(),
            streamable: Some(true),
            policy: Some("ALLOW".into()),
            ..Default::default()
        };
        assert!(playable(&ok));

        ok.streamable = Some(false);
        assert!(!playable(&ok));
    }

    #[test]
    fn track_cache_evicts_oldest_without_full_wipe() {
        let mut cache = TrackCache::default();
        for id in 0..(MAX_CACHED_TRACKS as u64 + 10) {
            cache.insert(Track {
                id,
                title: format!("T{id}"),
                ..Default::default()
            });
        }
        assert_eq!(cache.entries.len(), MAX_CACHED_TRACKS);
        assert!(cache.get(0).is_none());
        assert!(cache.get(9).is_none());
        assert!(cache.get(10).is_some());
        assert!(cache.get(MAX_CACHED_TRACKS as u64 + 9).is_some());
    }
}
