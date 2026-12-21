use crate::api::SoundCloud;
use crate::error::{Result, ScError};
use crate::models::{Track, Transcoding};

/// Where the resolved stream is going to be used.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StreamKind {
    /// Prefer HLS (higher bitrate, seekable).
    Playback,
    /// Prefer progressive (one HTTP file, no segment reassembly).
    Download,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Protocol {
    Progressive,
    Hls,
}

#[derive(Debug, Clone)]
pub struct StreamInfo {
    /// Final CDN url, already signed. Expires in a few hours.
    pub url: String,
    pub protocol: Protocol,
    pub preset: String,
    pub quality: String,
    pub mime: String,
}

/// Walk `media.transcodings`, ask the media endpoint for a signed url, return the
/// best one that actually answers. DRM and 30s previews are separated from
/// "not available".
pub async fn resolve(sc: &SoundCloud, track: &Track, kind: StreamKind) -> Result<StreamInfo> {
    check_policy(track)?;
    let fresh;
    let mut track = track;
    if track.transcodings().is_empty() {
        fresh = sc
            .track_with_secret(track.id, track.secret_token.as_deref())
            .await?;
        check_policy(&fresh)?;
        track = &fresh;
    }

    let all = track.transcodings();
    if all.is_empty() {
        return Err(ScError::NoStream(track.id));
    }

    let has_drm = track.has_drm();
    let mut usable: Vec<&Transcoding> = all.iter().filter(|t| t.is_playable()).collect();

    if usable.is_empty() {
        if has_drm {
            return Err(ScError::Drm(track.id));
        }
        if all.iter().any(|t| t.snipped == Some(true)) {
            return Err(ScError::Preview(track.id));
        }
        return Err(ScError::NoStream(track.id));
    }

    // Best score first.
    usable.sort_by_key(|t| std::cmp::Reverse(score(t, kind)));

    let mut last: Option<ScError> = None;

    for transcoding in usable {
        match sc
            .media_info(&transcoding.url, track.secret_token.as_deref())
            .await
        {
            Ok(value) => {
                let Some(url) = value.get("url").and_then(|v| v.as_str()) else {
                    continue;
                };
                if url.is_empty() {
                    continue;
                }
                return Ok(StreamInfo {
                    url: url.to_string(),
                    protocol: protocol_of(transcoding, url),
                    preset: transcoding.preset.clone(),
                    quality: transcoding.quality.clone(),
                    mime: transcoding.mime().to_string(),
                });
            }
            Err(err @ (ScError::Api { status: 429, .. } | ScError::Unauthorized)) => {
                return Err(err)
            }
            Err(err) => last = Some(err),
        }
    }

    Err(last.unwrap_or(ScError::NoStream(track.id)))
}

fn check_policy(track: &Track) -> Result<()> {
    if track.is_snippet() {
        return Err(ScError::Preview(track.id));
    }
    if track.blocked_by_policy() || track.streamable == Some(false) {
        return Err(ScError::NoStream(track.id));
    }
    Ok(())
}

fn score(t: &Transcoding, kind: StreamKind) -> i32 {
    let mut score = 0;
    if t.quality == "hq" {
        score += 20;
    }

    let is_hls = t.protocol() == "hls" || t.url.contains("/hls");
    score += match kind {
        StreamKind::Playback => {
            if is_hls {
                10
            } else {
                8
            }
        }
        StreamKind::Download => {
            if is_hls {
                6
            } else {
                10
            }
        }
    };

    score += match t.preset.split('_').next().unwrap_or("") {
        "aac" => 3,
        "opus" => 2,
        "mp3" => 1,
        _ => 0,
    };
    score
}

fn protocol_of(t: &Transcoding, final_url: &str) -> Protocol {
    if t.protocol() == "hls"
        || t.url.contains("/hls")
        || final_url.contains(".m3u8")
        || final_url.contains("/hls")
    {
        Protocol::Hls
    } else {
        Protocol::Progressive
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn explicit_preview_and_block_policies_override_transcoding_flags() {
        let sc = SoundCloud::new().unwrap();
        let mut track: Track = serde_json::from_str(r#"{"id": 8, "policy": "SNIP", "streamable": true, "media": {"transcodings": [{"url":"https://example.org/stream","snipped":false}]}}"#).unwrap();
        assert!(!track.has_full_stream());
        assert!(matches!(
            resolve(&sc, &track, StreamKind::Download).await,
            Err(ScError::Preview(8))
        ));
        for blocked in ["BLOCK", "GEO_BLOCKED"] {
            track.policy = Some(blocked.into());
            assert!(!track.has_full_stream());
            assert!(matches!(
                resolve(&sc, &track, StreamKind::Playback).await,
                Err(ScError::NoStream(8))
            ));
        }
    }
}
