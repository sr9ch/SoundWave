use crate::api::SoundCloud;
use crate::error::{Result, ScError};
use crate::hls;
use crate::models::Track;
use crate::stream::{Protocol, StreamKind};
use futures_util::StreamExt;
use std::path::{Path, PathBuf};
use tempfile::TempPath;
use tokio::io::{AsyncWriteExt, BufWriter};

/// Leave space for a collision suffix and extension under the 255-byte NAME_MAX.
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
    // The guard removes partial files on errors and cancelled futures. Concurrent
    // downloads with the same title must never share a staging file.
    let mut part_path = staging_file(dir)?;

    let written = match info.protocol {
        Protocol::Progressive => fetch_to_file(sc.http(), &info.url, &part_path).await,
        Protocol::Hls => hls::download(sc.http(), &info.url, &part_path).await,
    }?;
    if written == 0 {
        return Err(ScError::Other("download produced an empty file".into()));
    }

    // A tag write must never destroy a good download. Fragmented MP4 from HLS
    // is left alone: its moov sits in the init segment, tag rewriters choke on it.
    if cfg!(feature = "tagging")
        && info.protocol == Protocol::Progressive
        && matches!(ext, "mp3" | "m4a")
    {
        let source = part_path.to_path_buf();
        let tag_track = track.clone();
        if let Ok(Ok(tagged)) =
            tokio::task::spawn_blocking(move || tagged_copy(&source, &tag_track, ext)).await
        {
            part_path = tagged;
        }
    }

    persist_unique(part_path, dir, stem, ext)
}

fn staging_file(dir: &Path) -> Result<TempPath> {
    Ok(tempfile::Builder::new()
        .suffix(".part")
        .tempfile_in(dir)?
        .into_temp_path())
}

fn tagged_copy(source: &Path, track: &Track, ext: &str) -> Result<TempPath> {
    let copy = staging_file(source.parent().unwrap_or_else(|| Path::new(".")))?;
    std::fs::copy(source, &copy)?;
    tag_file(&copy, track, ext)?;
    Ok(copy)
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
    let trim_char = |c: char| c == '.' || c.is_whitespace();
    let trimmed = cleaned.trim_matches(trim_char);
    let mut out = truncate_utf8_bytes(trimmed, MAX_PART_BYTES)
        .trim_end_matches(trim_char)
        .to_string();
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

fn persist_unique(mut part: TempPath, dir: &Path, stem: &str, ext: &str) -> Result<PathBuf> {
    use std::io::ErrorKind;
    for n in 1..=999 {
        let name = if n == 1 {
            format!("{stem}.{ext}")
        } else {
            format!("{stem} ({n}).{ext}")
        };
        let candidate = dir.join(name);
        match part.persist_noclobber(&candidate) {
            Ok(()) => return Ok(candidate),
            Err(e) if e.error.kind() == ErrorKind::AlreadyExists => part = e.path,
            Err(e)
                if matches!(
                    e.error.kind(),
                    ErrorKind::PermissionDenied | ErrorKind::Unsupported | ErrorKind::InvalidInput
                ) =>
            {
                part = e.path;
                match publish_reserved(&part, &candidate) {
                    Ok(()) => return Ok(candidate),
                    Err(err) if err.kind() == ErrorKind::AlreadyExists => continue,
                    Err(err) => return Err(err.into()),
                }
            }
            Err(e) => return Err(e.error.into()),
        }
    }
    Err(ScError::Other("too many downloads with this name".into()))
}

// Emulated Android storage can disallow both no-replace renames and hard
// links. Reserve the destination with exclusive create before ordinary rename.
fn publish_reserved(part: &Path, target: &Path) -> std::io::Result<()> {
    let reservation = std::fs::OpenOptions::new()
        .write(true)
        .create_new(true)
        .open(target)?;
    drop(reservation);
    if let Err(error) = std::fs::rename(part, target) {
        let _ = std::fs::remove_file(target);
        return Err(error);
    }
    Ok(())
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
fn tag_file(path: &Path, track: &Track, ext: &str) -> Result<()> {
    match ext {
        "mp3" => {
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
        "m4a" => {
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
fn tag_file(_path: &Path, _track: &Track, _ext: &str) -> Result<()> {
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn publishes_without_overwriting_matching_downloads() {
        let dir = tempfile::tempdir().unwrap();
        let first = dir.path().join("Artist - Track.mp3");
        std::fs::write(&first, "original").unwrap();
        let part = staging_file(dir.path()).unwrap();
        std::fs::write(&part, "new").unwrap();
        let saved = persist_unique(part, dir.path(), "Artist - Track", "mp3").unwrap();
        assert_eq!(saved, dir.path().join("Artist - Track (2).mp3"));
        assert_eq!(std::fs::read_to_string(first).unwrap(), "original");
        assert_eq!(std::fs::read_to_string(saved).unwrap(), "new");
    }

    #[test]
    fn reserved_publish_handles_collisions_and_cleans_failed_reservations() {
        let dir = tempfile::tempdir().unwrap();
        let target = dir.path().join("track.mp3");
        let part = staging_file(dir.path()).unwrap();
        assert_eq!(part.extension().unwrap(), "part");
        std::fs::write(&part, b"song").unwrap();
        publish_reserved(&part, &target).unwrap();
        assert_eq!(
            publish_reserved(&part, &target).unwrap_err().kind(),
            std::io::ErrorKind::AlreadyExists
        );
        assert_eq!(std::fs::read(&target).unwrap(), b"song");
        let missing = dir.path().join("missing.mp3");
        assert!(publish_reserved(&part, &missing).is_err());
        assert!(!missing.exists());
    }

    #[test]
    fn sanitizes_path_parts() {
        assert_eq!(sanitize("AC/DC: Back?"), "AC_DC_ Back_");
        assert_eq!(sanitize("..."), "untitled");
        assert_eq!(sanitize(". .. ."), "untitled");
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
