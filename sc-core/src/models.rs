use once_cell::sync::Lazy;
use regex::Regex;
use serde::{Deserialize, Deserializer, Serialize};

static RE_ARTWORK: Lazy<Regex> = Lazy::new(|| {
    Regex::new(
        r"-(large|t500x500|t300x300|t67x67|crop|badge|mini|tiny|small|original)\.(jpg|jpeg|png)",
    )
    .expect("artwork regex")
});

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ArtworkSize {
    T500,
    Large,
    Original,
}

impl ArtworkSize {
    fn as_str(self) -> &'static str {
        match self {
            ArtworkSize::T500 => "t500x500",
            ArtworkSize::Large => "large",
            ArtworkSize::Original => "original",
        }
    }
}

fn sized(url: &str, size: ArtworkSize) -> String {
    let target = size.as_str();
    match RE_ARTWORK.captures(url) {
        Some(caps) => {
            let ext = caps.get(2).map(|m| m.as_str()).unwrap_or("jpg");
            RE_ARTWORK
                .replace(url, format!("-{target}.{ext}").as_str())
                .into_owned()
        }
        None => url.to_string(),
    }
}

/// `null` entries appear in playlist/like collections after tracks are removed.
fn vec_skip_nulls<'de, D, T>(deserializer: D) -> std::result::Result<Vec<T>, D::Error>
where
    D: Deserializer<'de>,
    T: Deserialize<'de>,
{
    let raw = Vec::<Option<T>>::deserialize(deserializer)?;
    Ok(raw.into_iter().flatten().collect())
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct User {
    pub id: u64,
    #[serde(default)]
    pub username: String,
    #[serde(default)]
    pub full_name: Option<String>,
    #[serde(default)]
    pub permalink_url: Option<String>,
    #[serde(default)]
    pub avatar_url: Option<String>,
    #[serde(default)]
    pub city: Option<String>,
    #[serde(default)]
    pub country_code: Option<String>,
    #[serde(default)]
    pub followers_count: Option<u64>,
    #[serde(default)]
    pub followings_count: Option<u64>,
    #[serde(default)]
    pub track_count: Option<u64>,
    #[serde(default)]
    pub playlist_count: Option<u64>,
    #[serde(default)]
    pub verified: Option<bool>,
}

impl User {
    pub fn avatar(&self, size: ArtworkSize) -> Option<String> {
        self.avatar_url.as_deref().map(|url| sized(url, size))
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct Format {
    #[serde(default)]
    pub protocol: String,
    #[serde(default)]
    pub mime_type: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct Transcoding {
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub preset: String,
    #[serde(default)]
    pub quality: String,
    #[serde(default)]
    pub snipped: Option<bool>,
    #[serde(default)]
    pub format: Option<Format>,
}

impl Transcoding {
    pub fn protocol(&self) -> &str {
        self.format
            .as_ref()
            .map(|f| f.protocol.as_str())
            .unwrap_or("")
    }

    pub fn mime(&self) -> &str {
        self.format
            .as_ref()
            .map(|f| f.mime_type.as_str())
            .unwrap_or("")
    }

    /// Widevine (ctr-/cbc-) or encrypted-hls: no plain key in the API answer.
    pub fn is_drm(&self) -> bool {
        let proto = self.protocol();
        proto.starts_with("ctr-")
            || proto.starts_with("cbc-")
            || proto == "encrypted-hls"
            || self.url.contains("/encrypted-hls")
    }

    pub fn is_playable(&self) -> bool {
        !self.url.is_empty()
            && !self.preset.starts_with("abr")
            && !self.is_drm()
            && self.snipped != Some(true)
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct Media {
    #[serde(default)]
    pub transcodings: Vec<Transcoding>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct Track {
    pub id: u64,
    #[serde(default)]
    pub kind: Option<String>,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub description: Option<String>,
    #[serde(default)]
    pub permalink_url: Option<String>,
    #[serde(default)]
    pub artwork_url: Option<String>,
    #[serde(default)]
    pub waveform_url: Option<String>,
    #[serde(default)]
    pub duration: Option<u64>,
    #[serde(default)]
    pub full_duration: Option<u64>,
    #[serde(default)]
    pub genre: Option<String>,
    #[serde(default)]
    pub tag_list: Option<String>,
    #[serde(default)]
    pub label_name: Option<String>,
    #[serde(default)]
    pub release_date: Option<String>,
    #[serde(default)]
    pub created_at: Option<String>,
    #[serde(default)]
    pub streamable: Option<bool>,
    #[serde(default)]
    pub downloadable: Option<bool>,
    #[serde(default)]
    pub has_downloads_left: Option<bool>,
    #[serde(default)]
    pub playback_count: Option<u64>,
    #[serde(default)]
    pub likes_count: Option<u64>,
    #[serde(default)]
    pub reposts_count: Option<u64>,
    #[serde(default)]
    pub comment_count: Option<u64>,
    #[serde(default)]
    pub policy: Option<String>,
    // Lists and compact API records can supply restrictions separately from policy.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub access: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub blocked: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub geo_blocked: Option<bool>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub blocked_reason: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub snipped: Option<bool>,
    #[serde(default)]
    pub monetization_model: Option<String>,
    #[serde(default)]
    pub user: Option<User>,
    #[serde(default)]
    pub media: Option<Media>,
    /// True when the authenticated user liked this track.
    #[serde(default)]
    pub user_favorite: Option<bool>,
    /// Set by `SoundCloud::resolve` when the URL carried `?secret_token=`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub secret_token: Option<String>,
}

impl Track {
    pub fn artist(&self) -> &str {
        self.user
            .as_ref()
            .map(|u| u.username.as_str())
            .unwrap_or("Unknown")
    }

    pub fn artwork(&self, size: ArtworkSize) -> Option<String> {
        self.artwork_url.as_deref().map(|url| sized(url, size))
    }

    pub fn duration_secs(&self) -> u64 {
        self.duration.unwrap_or(0) / 1000
    }

    pub fn duration_string(&self) -> String {
        let total = self.duration_secs();
        format!("{}:{:02}", total / 60, total % 60)
    }

    pub fn transcodings(&self) -> &[Transcoding] {
        self.media
            .as_ref()
            .map(|m| m.transcodings.as_slice())
            .unwrap_or(&[])
    }

    pub fn has_drm(&self) -> bool {
        self.transcodings().iter().any(Transcoding::is_drm)
    }

    /// Match the single-track and collection paths, including nested playlist entries.
    pub fn playback_policy(&self) -> Option<&str> {
        let policy = self.policy.as_deref();
        let access = self.access.as_deref().unwrap_or_default();
        let regional = self.geo_blocked == Some(true)
            || self.blocked_reason.as_deref().is_some_and(|reason| {
                ["GEO_BLOCKED", "COUNTRY", "REGION"]
                    .iter()
                    .any(|value| reason.trim().eq_ignore_ascii_case(value))
            });
        if regional || policy == Some("GEO_BLOCKED") {
            Some("GEO_BLOCKED")
        } else if policy == Some("BLOCK")
            || self.blocked == Some(true)
            || access.eq_ignore_ascii_case("blocked")
        {
            Some("BLOCK")
        } else if self.snipped == Some(true) || access.eq_ignore_ascii_case("preview") {
            Some("SNIP")
        } else {
            policy
        }
    }

    /// 30s preview: policy SNIP or every transcoding is snipped.
    pub fn is_snippet(&self) -> bool {
        if self.playback_policy() == Some("SNIP") {
            return true;
        }
        let t = self.transcodings();
        !t.is_empty() && t.iter().all(|x| x.snipped == Some(true))
    }

    pub(crate) fn blocked_by_policy(&self) -> bool {
        matches!(self.playback_policy(), Some("BLOCK" | "GEO_BLOCKED"))
    }

    pub fn has_full_stream(&self) -> bool {
        self.streamable.unwrap_or(false)
            && !self.blocked_by_policy()
            && !self.is_snippet()
            && (self.transcodings().is_empty()
                || self.transcodings().iter().any(Transcoding::is_playable))
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct Playlist {
    pub id: u64,
    #[serde(default)]
    pub kind: Option<String>,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub description: Option<String>,
    #[serde(default)]
    pub permalink_url: Option<String>,
    #[serde(default)]
    pub artwork_url: Option<String>,
    #[serde(default)]
    pub duration: Option<u64>,
    #[serde(default)]
    pub track_count: Option<u64>,
    #[serde(default)]
    pub likes_count: Option<u64>,
    #[serde(default)]
    pub is_album: Option<bool>,
    #[serde(default)]
    pub release_date: Option<String>,
    #[serde(default)]
    pub created_at: Option<String>,
    #[serde(default)]
    pub user: Option<User>,
    #[serde(default, deserialize_with = "vec_skip_nulls")]
    pub tracks: Vec<Track>,
}

impl Playlist {
    pub fn artwork(&self, size: ArtworkSize) -> Option<String> {
        self.artwork_url.as_deref().map(|url| sized(url, size))
    }
}

/// Timed comment on a track. `timestamp` is milliseconds from track start.
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct Comment {
    pub id: u64,
    #[serde(default)]
    pub body: String,
    #[serde(default)]
    pub created_at: Option<String>,
    #[serde(default)]
    pub timestamp: Option<u64>,
    #[serde(default)]
    pub track_id: Option<u64>,
    #[serde(default)]
    pub user_id: Option<u64>,
    #[serde(default)]
    pub user: Option<User>,
}

impl Comment {
    pub fn timestamp_ms(&self) -> u64 {
        self.timestamp.unwrap_or(0)
    }
}

/// One entry of `/charts`; the track is nested under `track`.
#[derive(Debug, Clone, Deserialize)]
pub struct ChartEntry {
    #[serde(default)]
    pub track: Option<Track>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct ChartPage {
    #[serde(default, deserialize_with = "vec_skip_nulls")]
    pub collection: Vec<ChartEntry>,
    #[serde(default)]
    pub next_href: Option<String>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(bound(deserialize = "T: Deserialize<'de>"))]
pub struct Page<T> {
    #[serde(default, deserialize_with = "vec_skip_nulls")]
    pub collection: Vec<T>,
    #[serde(default)]
    pub next_href: Option<String>,
    #[serde(default)]
    pub total_results: Option<u64>,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rewrites_artwork_size() {
        let url = "https://i1.sndcdn.com/artworks-abc-large.jpg";
        assert_eq!(
            sized(url, ArtworkSize::T500),
            "https://i1.sndcdn.com/artworks-abc-t500x500.jpg"
        );
        assert_eq!(
            sized(url, ArtworkSize::Original),
            "https://i1.sndcdn.com/artworks-abc-original.jpg"
        );
    }

    #[test]
    fn detects_drm_and_preview() {
        let json = r#"{
            "id": 1,
            "policy": "SNIP",
            "media": { "transcodings": [
                { "url": "https://api-v2.soundcloud.com/media/soundcloud:tracks:1/ctr-1", "preset": "ctr", "format": { "protocol": "ctr-1" } }
            ] }
        }"#;
        let track: Track = serde_json::from_str(json).unwrap();
        assert!(track.has_drm());
        assert!(track.is_snippet());
        assert!(!track.has_full_stream());
    }
}
