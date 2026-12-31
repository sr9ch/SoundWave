use crate::api::SoundCloud;
use crate::error::{Result, ScError};
use crate::models::{Track, Transcoding};

/// Where the resolved stream is going to be used.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum StreamKind {
    /// Prefer HLS (higher bitrate, seekable).
    Playback,
    /// Prefer the smallest advertised full rendition.
    DataSaver,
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

    // Best score first. Leave downloads and unknown protocols on the existing path.
    usable.sort_by_key(|t| std::cmp::Reverse(score(t, kind)));

    if kind != StreamKind::Download {
        // Stable sort preserves protocol and codec preferences for equal renditions.
        usable.sort_by_key(|t| quality_order(t, kind));
    }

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
                // Media3 also supports local schemes. Only forward an HTTPS media URL,
                // preserving the original signed query rather than re-serializing it.
                let Ok(target) = url::Url::parse(url) else {
                    continue;
                };
                if target.scheme() != "https"
                    || target.port().is_some()
                    || !target.username().is_empty()
                    || target.password().is_some()
                {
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

/// Presets such as aac_96k and mp3_0_1 do not all contain a bitrate.
/// Keep unknown rates behind known ones within the same quality tier.
fn quality_order(t: &Transcoding, kind: StreamKind) -> (bool, u32) {
    let rate = t.preset.split('_').find_map(|part| {
        part.strip_suffix('k')?
            .parse::<u32>()
            .ok()
            .filter(|v| *v > 0)
    });
    let hq = t.quality == "hq";
    if kind == StreamKind::DataSaver {
        (hq, rate.unwrap_or(u32::MAX))
    } else {
        (!hq, u32::MAX - rate.unwrap_or(0))
    }
}

fn score(t: &Transcoding, kind: StreamKind) -> i32 {
    let mut score = 0;
    if t.quality == "hq" {
        score += 20;
    }

    let is_hls = t.protocol() == "hls" || t.url.contains("/hls");
    score += match kind {
        StreamKind::Playback | StreamKind::DataSaver => {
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
    let hls = |url: &str| {
        let path = url
            .split(['?', '#'])
            .next()
            .unwrap_or_default()
            .to_ascii_lowercase();
        path.ends_with(".m3u8") || path.contains("/hls")
    };
    if t.protocol() == "hls" || hls(&t.url) || hls(final_url) {
        Protocol::Hls
    } else {
        Protocol::Progressive
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn playlist_detection_ignores_signed_query_parameters() {
        let t = Transcoding {
            url: "https://cdn.example/track?ref=/hls".into(),
            ..Default::default()
        };
        assert_eq!(
            protocol_of(&t, "https://cdn.example/file.mp3?src=a.m3u8"),
            Protocol::Progressive
        );
        assert_eq!(
            protocol_of(&t, "https://cdn.example/stream.M3U8?sig=123"),
            Protocol::Hls
        );
    }

    #[test]
    fn stream_preferences_use_the_advertised_tier_and_rate() {
        let mut streams = [
            ("mp3_0_1", "sq"),
            ("aac_160k", "sq"),
            ("aac_96k", "sq"),
            ("aac_256k", "hq"),
        ]
        .map(|(preset, quality)| Transcoding {
            preset: preset.into(),
            quality: quality.into(),
            ..Default::default()
        });
        streams.sort_by_key(|t| quality_order(t, StreamKind::DataSaver));
        assert_eq!(streams[0].preset, "aac_96k");
        streams.sort_by_key(|t| quality_order(t, StreamKind::Playback));
        assert_eq!(streams[0].preset, "aac_256k");
        assert_eq!(streams[1].preset, "aac_160k");
    }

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
