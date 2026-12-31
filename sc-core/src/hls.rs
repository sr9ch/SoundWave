use crate::error::{Result, ScError};
use crate::USER_AGENT;
use aes::cipher::{block_padding::Pkcs7, generic_array::GenericArray, BlockDecryptMut, KeyIvInit};
use futures_util::stream::{self, StreamExt};
use m3u8_rs::{ByteRange, Key, KeyMethod, Playlist};
use reqwest::StatusCode;
use std::collections::{HashMap, HashSet};
use std::path::Path;
use tokio::io::{AsyncWriteExt, BufWriter};
use url::Url;

type Aes128CbcDec = cbc::Decryptor<aes::Aes128>;
const HLS_CONCURRENCY: usize = 6;
// Concurrent audio segments are buffered in memory on a phone.
const MAX_SEGMENT: usize = 8 * 1024 * 1024;
const MAX_PLAYLIST: usize = 4 * 1024 * 1024;

#[derive(Debug, PartialEq, Eq, Clone)]
struct Resource {
    url: Url,
    // Inclusive HTTP byte offsets.
    range: Option<(u64, u64)>,
}

impl Resource {
    fn new(
        base: &Url,
        uri: &str,
        range: Option<&ByteRange>,
        previous: Option<&Self>,
    ) -> Result<Self> {
        let url = base.join(uri)?;
        let range = if let Some(range) = range {
            let start = range
                .offset
                .or_else(|| {
                    let prev = previous.filter(|p| p.url == url)?;
                    prev.range?.1.checked_add(1)
                })
                .ok_or_else(|| ScError::Hls("missing byte range offset".into()))?;
            let end = range
                .length
                .checked_sub(1)
                .and_then(|n| start.checked_add(n))
                .ok_or_else(|| ScError::Hls("invalid byte range".into()))?;
            Some((start, end))
        } else {
            None
        };
        Ok(Self { url, range })
    }

    async fn load(&self, http: &reqwest::Client) -> Result<Vec<u8>> {
        Ok(
            fetch_bytes(http, self.url.as_str(), self.range, MAX_SEGMENT)
                .await?
                .0,
        )
    }
}

/// Download an audio-only HLS stream: pick the fattest variant, fetch every
/// segment, decrypt AES-128 when the playlist asks for it, concatenate to `dest`.
pub async fn download(http: &reqwest::Client, master_url: &str, dest: &Path) -> Result<u64> {
    let (master, base) = fetch_playlist(http, master_url).await?;

    let (media, playlist_url) = match master {
        Playlist::MediaPlaylist(media) => (media, base),
        Playlist::MasterPlaylist(master) => {
            let variant = master
                .variants
                .iter()
                .filter(|v| !v.is_i_frame)
                .max_by_key(|v| v.bandwidth)
                .ok_or_else(|| ScError::Hls("master playlist has no variants".into()))?;
            let variant_url = base.join(&variant.uri)?;
            match fetch_playlist(http, variant_url.as_str()).await? {
                (Playlist::MediaPlaylist(media), effective_url) => (media, effective_url),
                (Playlist::MasterPlaylist(_), _) => {
                    return Err(ScError::Hls("variant is a master playlist".into()))
                }
            }
        }
    };

    if media.segments.is_empty() {
        return Err(ScError::Hls("media playlist has no segments".into()));
    }

    // Pre-resolve segment plans (init maps, keys, URLs) so segment bytes can be
    // fetched with bounded concurrency while still being written strictly in order.
    struct SegmentPlan {
        init: Option<Resource>,
        segment: Resource,
        key: Option<Key>,
        sequence: u64,
    }

    let mut current_key: Option<Key> = None;
    let mut current_map: Option<Resource> = None;
    let mut key_urls: Vec<String> = Vec::new();
    let mut seen_keys: HashSet<String> = HashSet::new();
    let mut plans: Vec<SegmentPlan> = Vec::with_capacity(media.segments.len());

    for (index, segment) in media.segments.iter().enumerate() {
        if let Some(key) = &segment.key {
            current_key = Some(key.clone());
        }
        let mut init = None;
        if let Some(map) = &segment.map {
            let next = Resource::new(
                &playlist_url,
                &map.uri,
                map.byte_range.as_ref(),
                current_map.as_ref(),
            )?;
            if current_map.as_ref() != Some(&next) {
                current_map = Some(next.clone());
                init = Some(next);
            }
        }
        if let Some(key) = current_key.as_ref() {
            if matches!(key.method, KeyMethod::AES128) {
                if let Some(uri) = key.uri.as_deref() {
                    let key_url = playlist_url.join(uri)?.to_string();
                    if seen_keys.insert(key_url.clone()) {
                        key_urls.push(key_url);
                    }
                }
            }
        }
        plans.push(SegmentPlan {
            init,
            segment: Resource::new(
                &playlist_url,
                &segment.uri,
                segment.byte_range.as_ref(),
                plans.last().map(|plan| &plan.segment),
            )?,
            key: current_key.clone(),
            sequence: media
                .media_sequence
                .checked_add(index as u64)
                .ok_or_else(|| ScError::Hls("media sequence overflow".into()))?,
        });
    }

    let mut keys: HashMap<String, Vec<u8>> = HashMap::with_capacity(key_urls.len());
    for key_url in key_urls {
        let (bytes, _) = fetch_bytes(http, &key_url, None, 16).await?;
        if bytes.len() != 16 {
            return Err(ScError::Hls(format!(
                "aes key is {} bytes, expected 16",
                bytes.len()
            )));
        }
        keys.insert(key_url, bytes);
    }

    let mut fetched = stream::iter(plans)
        .map(|plan| {
            let http = http.clone();
            async move {
                let init = match plan.init {
                    Some(resource) => Some(resource.load(&http).await?),
                    None => None,
                };
                let data = plan.segment.load(&http).await?;
                Ok::<_, ScError>((init, data, plan.key, plan.sequence))
            }
        })
        .buffered(HLS_CONCURRENCY);

    let file = tokio::fs::File::create(dest).await?;
    let mut out = BufWriter::with_capacity(256 * 1024, file);
    let mut total: u64 = 0;

    while let Some(item) = fetched.next().await {
        let (init, data, key_opt, sequence) = item?;
        if let Some(init) = init {
            out.write_all(&init).await?;
            total += init.len() as u64;
        }

        let data = match key_opt.as_ref() {
            None => data,
            Some(key) => match &key.method {
                KeyMethod::None => data,
                KeyMethod::AES128 => {
                    if let Some(format) = key.keyformat.as_deref() {
                        let format = format.to_ascii_lowercase();
                        if format.contains("widevine")
                            || format.contains("fairplay")
                            || format.contains("com.apple")
                        {
                            return Err(ScError::Hls(
                                "segment keyed by a CDM (widevine/fairplay)".into(),
                            ));
                        }
                    }
                    let uri = key
                        .uri
                        .as_deref()
                        .ok_or_else(|| ScError::Hls("AES-128 key tag without URI".into()))?;
                    let key_url = playlist_url.join(uri)?;
                    let key_bytes = keys
                        .get(key_url.as_str())
                        .ok_or_else(|| ScError::Hls("missing prefetched aes key".into()))?;
                    let iv = iv_bytes(key.iv.as_deref(), sequence)?;
                    decrypt_in_place(key_bytes, &iv, data)?
                }
                KeyMethod::SampleAES => {
                    return Err(ScError::Hls("SAMPLE-AES segment (DRM)".into()))
                }
                KeyMethod::Other(method) => {
                    return Err(ScError::Hls(format!("unsupported key method: {method}")))
                }
            },
        };

        out.write_all(&data).await?;
        total += data.len() as u64;
    }

    out.flush().await?;
    Ok(total)
}

async fn fetch_playlist(http: &reqwest::Client, url: &str) -> Result<(Playlist, Url)> {
    let (bytes, effective_url) = fetch_bytes(http, url, None, MAX_PLAYLIST).await?;
    let playlist =
        m3u8_rs::parse_playlist_res(&bytes).map_err(|_| ScError::Hls("invalid playlist".into()))?;
    Ok((playlist, effective_url))
}

async fn fetch_bytes(
    http: &reqwest::Client,
    url: &str,
    range: Option<(u64, u64)>,
    limit: usize,
) -> Result<(Vec<u8>, Url)> {
    let expected = range
        .map(|(start, end)| {
            end.checked_sub(start)
                .and_then(|n| n.checked_add(1))
                .filter(|n| *n <= limit as u64)
                .ok_or_else(|| ScError::Hls("invalid or oversized byte range".into()))
        })
        .transpose()?;
    let limit = expected.map_or(limit, |n| n as usize);
    let mut last_err: Option<reqwest::Error> = None;
    'retry: for attempt in 0..3 {
        if attempt > 0 {
            tokio::time::sleep(std::time::Duration::from_millis(250 * attempt as u64)).await;
        }
        let mut request = http
            .get(url)
            .header(reqwest::header::USER_AGENT, USER_AGENT);
        if let Some((start, end)) = range {
            request = request
                .header(reqwest::header::RANGE, format!("bytes={start}-{end}"))
                .header(reqwest::header::ACCEPT_ENCODING, "identity");
        }
        match request.send().await {
            Ok(resp) => match resp.error_for_status() {
                Ok(mut ok_resp) => {
                    let effective_url = ok_resp.url().clone();
                    if let Some((start, end)) = range {
                        let requested = format!("bytes {start}-{end}/");
                        let actual = ok_resp
                            .headers()
                            .get(reqwest::header::CONTENT_RANGE)
                            .and_then(|v| v.to_str().ok())
                            .unwrap_or_default();
                        if ok_resp.status() != StatusCode::PARTIAL_CONTENT
                            || !actual.starts_with(&requested)
                        {
                            return Err(ScError::Hls(
                                "server did not return requested byte range".into(),
                            ));
                        }
                    } else if ok_resp.status() != StatusCode::OK {
                        return Err(ScError::Hls("expected a complete HLS resource".into()));
                    }
                    let oversized = || ScError::Hls("HLS resource exceeds size limit".into());
                    if ok_resp.content_length().is_some_and(|n| n > limit as u64) {
                        return Err(oversized());
                    }
                    let mut bytes = Vec::new();
                    loop {
                        match ok_resp.chunk().await {
                            Ok(Some(chunk)) if chunk.len() <= limit - bytes.len() => {
                                bytes.extend_from_slice(&chunk)
                            }
                            Ok(Some(_)) => return Err(oversized()),
                            Ok(None) => break,
                            Err(err) => {
                                last_err = Some(err);
                                continue 'retry;
                            }
                        }
                    }
                    if bytes.is_empty() || expected.is_some_and(|n| bytes.len() as u64 != n) {
                        return Err(ScError::Hls("empty or incomplete HLS resource".into()));
                    }
                    return Ok((bytes, effective_url));
                }
                Err(err) => {
                    let retryable = err
                        .status()
                        .map(|s| s.is_server_error() || s == StatusCode::TOO_MANY_REQUESTS)
                        .unwrap_or(true);
                    if !retryable {
                        return Err(err.into());
                    }
                    last_err = Some(err);
                }
            },
            Err(err) => last_err = Some(err),
        }
    }
    Err(last_err
        .map(ScError::from)
        .unwrap_or_else(|| ScError::Hls("segment fetch failed".into())))
}

/// HLS IV: explicit `0x...` or the media sequence number as a 128-bit BE int.
fn iv_bytes(iv: Option<&str>, sequence: u64) -> Result<[u8; 16]> {
    let mut out = [0u8; 16];
    match iv {
        Some(raw) => {
            let trimmed = raw.trim().trim_start_matches("0x").trim_start_matches("0X");
            let padded;
            let hex_str = if trimmed.len() % 2 == 1 {
                padded = format!("0{trimmed}");
                padded.as_str()
            } else {
                trimmed
            };
            let decoded =
                hex::decode(hex_str).map_err(|err| ScError::Hls(format!("bad iv: {err}")))?;
            if decoded.len() > 16 {
                return Err(ScError::Hls("iv longer than 16 bytes".into()));
            }
            out[16 - decoded.len()..].copy_from_slice(&decoded);
        }
        None => out[8..].copy_from_slice(&sequence.to_be_bytes()),
    }
    Ok(out)
}

fn decrypt_in_place(key: &[u8], iv: &[u8], mut buffer: Vec<u8>) -> Result<Vec<u8>> {
    if key.len() != 16 || iv.len() != 16 {
        return Err(ScError::Hls("aes key/iv size mismatch".into()));
    }
    let cipher = Aes128CbcDec::new(GenericArray::from_slice(key), GenericArray::from_slice(iv));
    let plain_len = cipher
        .decrypt_padded_mut::<Pkcs7>(&mut buffer)
        .map_err(|err| ScError::Hls(format!("aes decrypt: {err:?}")))?
        .len();
    buffer.truncate(plain_len);
    Ok(buffer)
}

#[cfg(test)]
mod tests {
    use super::*;
    use aes::cipher::BlockEncryptMut;

    #[tokio::test]
    async fn overflowing_media_sequence_fails_before_writing_segments() {
        let (http, base) = crate::test_http::serve(1, |_| {
            "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXT-X-MEDIA-SEQUENCE:18446744073709551615\n#EXTINF:1,\na\n#EXTINF:1,\nb\n#EXT-X-ENDLIST\n"
        });
        let dir = tempfile::tempdir().unwrap();
        let output = dir.path().join("audio");
        assert!(matches!(
            download(&http, base.as_str(), &output).await,
            Err(ScError::Hls(message)) if message == "media sequence overflow"
        ));
        assert!(!output.exists());
    }

    #[tokio::test]
    async fn whole_resources_reject_partial_or_unresolved_redirect_bodies() {
        for response in [
            "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-2/9\r\nConnection: close\r\n\r\nabc",
            "HTTP/1.1 302 Found\r\nConnection: close\r\n\r\nredirect",
        ] {
            let (http, base) = crate::test_http::serve(1, move |_| response);
            assert!(matches!(
                fetch_bytes(&http, base.as_str(), None, MAX_SEGMENT).await,
                Err(ScError::Hls(_))
            ));
        }
    }

    #[tokio::test]
    async fn follows_redirects_and_joins_explicit_and_implicit_ranges_in_order() {
        let (http, base) = crate::test_http::serve(4, |request| {
            if request.starts_with("GET /start ") {
                return "HTTP/1.1 302 Found\r\nLocation: /media/list.m3u8\r\nConnection: close\r\n\r\n";
            }
            if request.starts_with("GET /media/list.m3u8 ") {
                return "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXTINF:1,\n#EXT-X-BYTERANGE:3@2\nfile\n#EXTINF:1,\n#EXT-X-BYTERANGE:3\nfile\n#EXT-X-ENDLIST\n";
            }
            assert!(request.starts_with("GET /media/file "));
            if request.to_lowercase().contains("range: bytes=2-4") {
                "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 2-4/8\r\nConnection: close\r\n\r\nabc"
            } else {
                assert!(request.to_lowercase().contains("range: bytes=5-7"));
                "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 5-7/8\r\nConnection: close\r\n\r\ndef"
            }
        });
        let dir = tempfile::tempdir().unwrap();
        let output = dir.path().join("audio");
        let count = download(&http, base.join("start").unwrap().as_str(), &output)
            .await
            .unwrap();
        assert_eq!(count, 6);
        assert_eq!(std::fs::read(output).unwrap(), b"abcdef");
    }

    #[tokio::test]
    async fn rejects_server_ignoring_range() {
        let (http, base) = crate::test_http::serve(1, |_| {
            "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\nwhole file"
        });
        assert!(matches!(
            fetch_bytes(&http, base.as_str(), Some((0, 3)), MAX_SEGMENT).await,
            Err(ScError::Hls(_))
        ));
    }

    #[tokio::test]
    async fn bounds_declared_and_chunked_resources() {
        for response in [
            "HTTP/1.1 200 OK\r\nContent-Length: 9\r\nConnection: close\r\n\r\n123456789",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n4\r\nabcd\r\n5\r\nefghi\r\n0\r\n\r\n",
        ] {
            let (http, base) = crate::test_http::serve(1, move |_| response);
            assert!(matches!(fetch_bytes(&http, base.as_str(), None, 8).await, Err(ScError::Hls(_))));
        }
    }

    #[tokio::test]
    async fn exact_resource_limit_is_allowed_and_huge_range_fails_before_network() {
        let (http, base) =
            crate::test_http::serve(1, |_| "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n1234");
        assert!(matches!(
            fetch_bytes(&http, base.as_str(), Some((0, u64::MAX)), 4).await,
            Err(ScError::Hls(_))
        ));
        assert_eq!(
            fetch_bytes(&http, base.as_str(), None, 4).await.unwrap().0,
            b"1234"
        );
    }

    #[test]
    fn iv_from_sequence() {
        let iv = iv_bytes(None, 1).unwrap();
        assert_eq!(iv[15], 1);
        assert_eq!(iv[..15], [0u8; 15]);
    }

    #[test]
    fn iv_from_hex() {
        let iv = iv_bytes(Some("0x0102030405060708090a0b0c0d0e0f10"), 9).unwrap();
        assert_eq!(iv[0], 1);
        assert_eq!(iv[15], 0x10);
    }

    #[test]
    fn iv_from_odd_hex() {
        let iv = iv_bytes(Some("0x1a5"), 0).unwrap();
        assert_eq!(iv[14], 0x01);
        assert_eq!(iv[15], 0xa5);
    }

    #[test]
    fn decrypts_aes128_cbc_in_place() {
        type Aes128CbcEnc = cbc::Encryptor<aes::Aes128>;
        let key = [0x42u8; 16];
        let iv = [0x11u8; 16];
        let plaintext = b"soundwave-hls-segment-payload";
        let mut buf = vec![0u8; plaintext.len() + 16];
        buf[..plaintext.len()].copy_from_slice(plaintext);
        let cipher = Aes128CbcEnc::new(
            GenericArray::from_slice(&key),
            GenericArray::from_slice(&iv),
        );
        let encrypted = cipher
            .encrypt_padded_mut::<Pkcs7>(&mut buf, plaintext.len())
            .unwrap()
            .to_vec();
        let decrypted = decrypt_in_place(&key, &iv, encrypted).unwrap();
        assert_eq!(decrypted, plaintext);
    }
}
