use crate::api::SoundCloud;
use crate::error::{Result, ScError};
use crate::hls;
use crate::models::Track;
use crate::stream::{Protocol, StreamKind};
use futures_util::StreamExt;
use std::path::{Path, PathBuf};
use tokio::io::{AsyncWriteExt, BufWriter};

/// Max UTF-8 byte length of the combined `artist - title` stem so that
/// `" (999).m4a.part"` never exceeds Linux/Android's 255-byte `NAME_MAX`.
const MAX_PART_BYTES: usize = 90;
const MAX_STEM_BYTES: usize = 190;

/// Resolve the best stream and write it to `dir`. Returns the final path.
///
/// Progressive is preferred: one signed HTTP file, no AES reassembly. HLS is the
/// fallback for tracks that only expose segmented audio.
pub async fn save_track(sc: &SoundCloud, track: &Track, dir: &Path) -> Result<PathBuf> {
    tokio::fs::create_dir_all(dir).await?;

    let info = sc.stream_info(track, StreamKind::Download).await?;
    let ext = ext_for(&info.mime, info.protocol);
    let raw_stem = format!("{} - {}", sanitize(track.artist()), sanitize(&track.title));
    let stem = truncate_utf8_bytes(&raw_stem, MAX_STEM_BYTES);
    let final_path = unique_path(dir, stem, ext).await;
    let part_path = final_path.with_extension(format!("{ext}.part"));

    let download_result = match info.protocol {
        Protocol::Progressive => fetch_to_file(sc.http(), &info.url, &part_path).await,
        Protocol::Hls => hls::download(sc.http(), &info.url, &part_path).await,
    };

    let written = match download_result {
        Ok(bytes) if bytes > 0 => bytes,
        Ok(_) => {
            let _ = tokio::fs::remove_file(&part_path).await;
            return Err(ScError::Other("download produced an empty file".into()));
        }
        Err(err) => {
            let _ = tokio::fs::remove_file(&part_path).await;
            return Err(err);
        }
    };

    if let Err(err) = tokio::fs::rename(&part_path, &final_path).await {
        let _ = tokio::fs::remove_file(&part_path).await;
        return Err(err.into());
    }
    let _ = written;

    // A tag write must never destroy a good download. Fragmented MP4 from HLS
    // is left alone: its moov sits in the init segment, tag rewriters choke on it.
    if info.protocol == Protocol::Progressive {
        let tag_path = final_path.clone();
        let tag_track = track.clone();
        let _ = tokio::task::spawn_blocking(move || tag_file(&tag_path, &tag_track)).await;
    }

    Ok(final_path)
}

fn ext_for(mime: &str, protocol: Protocol) -> &'static str {
    let mime = mime.to_ascii_lowercase();
    if mime.contains("mpeg") {
        "mp3"
    } else if mime.contains("mp4") || mime.contains("aac") || mime.contains("m4a") {
        "m4a"
    } else if mime.contains("opus") || mime.contains("ogg") {
        "ogg"
    } else if protocol == Protocol::Hls {
        "m4a"
    } else {
        "bin"
    }
}

/// Filesystem-safe stem part: control chars and path separators become `_`,
/// leading/trailing dots and spaces are dropped, UTF-8 byte length is capped
/// so Cyrillic/CJK names never trigger ENAMETOOLONG (255-byte NAME_MAX).
pub fn sanitize(input: &str) -> String {
    let mut cleaned = String::with_capacity(input.len());
    for ch in input.chars() {
        if ch.is_control() || matches!(ch, '/' | '\\' | ':' | '*' | '?' | '"' | '<' | '>' | '|') {
            cleaned.push('_');
        } else {
            cleaned.push(ch);
        }
    }
    let trimmed = cleaned.trim().trim_matches('.').trim();
    let mut out = truncate_utf8_bytes(trimmed, MAX_PART_BYTES).trim().to_string();
    if out.is_empty() {
        out.push_str("untitled");
    }
    out
}

fn truncate_utf8_bytes(s: &str, max_bytes: usize) -> &str {
    if s.len() <= max_bytes {
        return s;
    }
    let mut end = max_bytes;
    while end > 0 && !s.is_char_boundary(end) {
        end -= 1;
    }
    &s[..end]
}

async fn unique_path(dir: &Path, stem: &str, ext: &str) -> PathBuf {
    let mut candidate = dir.join(format!("{stem}.{ext}"));
    let mut n = 2;
    while tokio::fs::try_exists(&candidate).await.unwrap_or(false) && n < 1000 {
        candidate = dir.join(format!("{stem} ({n}).{ext}"));
        n += 1;
    }
    candidate
}

async fn fetch_to_file(http: &reqwest::Client, url: &str, path: &Path) -> Result<u64> {
    let resp = http.get(url).send().await?.error_for_status()?;
    let file = tokio::fs::File::create(path).await?;
    let mut writer = BufWriter::with_capacity(256 * 1024, file);
    let mut stream = resp.bytes_stream();
    let mut total = 0u64;

    while let Some(chunk) = stream.next().await {
        let chunk = chunk?;
        writer.write_all(&chunk).await?;
        total += chunk.len() as u64;
    }

    writer.flush().await?;
    Ok(total)
}

#[cfg(feature = "tagging")]
fn tag_file(path: &Path, track: &Track) -> Result<()> {
    let ext = path
        .extension()
        .and_then(|e| e.to_str())
        .map(str::to_ascii_lowercase);

    match ext.as_deref() {
        Some("mp3") => {
            use id3::TagLike;
            let mut tag = id3::Tag::new();
            tag.set_title(track.title.clone());
            tag.set_artist(track.artist().to_string());
            if let Some(genre) = &track.genre {
                tag.set_genre(genre.clone());
            }
            if let Some(label) = &track.label_name {
                tag.set_album(label.clone());
            }
            tag.write_to_path(path, id3::Version::Id3v24)
                .map_err(|err| ScError::Other(format!("id3 write: {err}")))?;
        }
        Some("m4a") => {
            let mut tag = mp4ameta::Tag::read_from_path(path)
                .map_err(|err| ScError::Other(format!("mp4 tag read: {err}")))?;
            tag.set_title(track.title.clone());
            tag.set_artist(track.artist().to_string());
            if let Some(genre) = &track.genre {
                tag.set_genre(genre.clone());
            }
            if let Some(label) = &track.label_name {
                tag.set_album(label.clone());
            }
            tag.write_to_path(path)
                .map_err(|err| ScError::Other(format!("mp4 tag write: {err}")))?;
        }
        _ => {}
    }

    Ok(())
}

#[cfg(not(feature = "tagging"))]
fn tag_file(_path: &Path, _track: &Track) -> Result<()> {
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sanitizes_path_parts() {
        assert_eq!(sanitize("AC/DC: Back?"), "AC_DC_ Back_");
        assert_eq!(sanitize("..."), "untitled");
        assert_eq!(sanitize("  "), "untitled");
    }

    #[test]
    fn keeps_unicode() {
        assert_eq!(sanitize("Кино — Звезда"), "Кино — Звезда");
    }

    #[test]
    fn caps_utf8_byte_length_for_cyrillic() {
        let long_cyrillic = "Звезда по имени Солнце ".repeat(20);
        let cleaned = sanitize(&long_cyrillic);
        assert!(cleaned.len() <= MAX_PART_BYTES);
        assert!(std::str::from_utf8(cleaned.as_bytes()).is_ok());
    }
}
