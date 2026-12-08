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
    let mut track = track.clone();
    if track.transcodings().is_empty() {
        track = sc.track(track.id).await?;
    }

    let all = track.transcodings();
    if all.is_empty() {
        return Err(ScError::NoStream(track.id));
    }

    let has_drm = track.has_drm();
    let mut usable: Vec<&Transcoding> = all
        .iter()
        .filter(|t| !t.url.is_empty() && !t.preset.starts_with("abr") && !t.is_drm())
        .filter(|t| t.snipped != Some(true))
        .collect();

    if usable.is_empty() {
        if has_drm {
            return Err(ScError::Drm(track.id));
        }
        if track.is_snippet() || all.iter().any(|t| t.snipped == Some(true)) {
            return Err(ScError::Preview(track.id));
        }
        return Err(ScError::NoStream(track.id));
    }

    // Best score first.
    usable.sort_by_key(|t| std::cmp::Reverse(score(t, kind)));

    let mut attempted = 0u32;
    let mut last: Option<ScError> = None;

    for transcoding in usable {
        attempted += 1;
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
            Err(err) => last = Some(err),
        }
    }

    if attempted == 0 {
        return Err(ScError::NoStream(track.id));
    }
    Err(last.unwrap_or(ScError::NoStream(track.id)))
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
