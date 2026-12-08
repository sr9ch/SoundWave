use crate::error::{Result, ScError};
use crate::USER_AGENT;
use aes::cipher::{block_padding::Pkcs7, generic_array::GenericArray, BlockDecryptMut, KeyIvInit};
use futures_util::stream::{self, StreamExt};
use m3u8_rs::{Key, KeyMethod, Map, MediaPlaylist, Playlist};
use reqwest::StatusCode;
use std::collections::{HashMap, HashSet};
use std::path::Path;
use tokio::io::{AsyncWriteExt, BufWriter};
use url::Url;

type Aes128CbcDec = cbc::Decryptor<aes::Aes128>;
const HLS_CONCURRENCY: usize = 6;

/// Download an audio-only HLS stream: pick the fattest variant, fetch every
/// segment, decrypt AES-128 when the playlist asks for it, concatenate to `dest`.
pub async fn download(http: &reqwest::Client, master_url: &str, dest: &Path) -> Result<u64> {
    let master = fetch_playlist(http, master_url).await?;

    let (media, playlist_url): (MediaPlaylist, Url) = match master {
        Playlist::MediaPlaylist(media) => (media, Url::parse(master_url)?),
        Playlist::MasterPlaylist(master) => {
            let base = Url::parse(master_url)?;
            let variant = master
                .variants
                .iter()
                .max_by_key(|v| v.bandwidth)
                .ok_or_else(|| ScError::Hls("master playlist has no variants".into()))?;
            let variant_url = base.join(&variant.uri)?;
            match fetch_playlist(http, variant_url.as_str()).await? {
                Playlist::MediaPlaylist(media) => (media, variant_url),
                Playlist::MasterPlaylist(_) => {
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
        map_url: Option<String>,
        segment_url: String,
        key: Option<Key>,
        sequence: u64,
    }

    let mut current_key: Option<Key> = None;
    let mut current_map: Option<Map> = None;
    let mut seen_maps: HashSet<String> = HashSet::new();
    let mut key_urls: Vec<String> = Vec::new();
    let mut seen_keys: HashSet<String> = HashSet::new();
    let mut plans: Vec<SegmentPlan> = Vec::with_capacity(media.segments.len());

    for (index, segment) in media.segments.iter().enumerate() {
        if let Some(key) = &segment.key {
            current_key = Some(key.clone());
        }
        if let Some(map) = &segment.map {
            current_map = Some(map.clone());
        }
        let map_url = match current_map.as_ref() {
            Some(map) if seen_maps.insert(map.uri.clone()) => {
                Some(playlist_url.join(&map.uri)?.to_string())
            }
            _ => None,
        };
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
            map_url,
            segment_url: playlist_url.join(&segment.uri)?.to_string(),
            key: current_key.clone(),
            sequence: media.media_sequence.saturating_add(index as u64),
        });
    }

    let mut keys: HashMap<String, Vec<u8>> = HashMap::with_capacity(key_urls.len());
    for key_url in key_urls {
        let bytes = fetch_bytes(http, &key_url).await?;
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
                let init = match plan.map_url.as_deref() {
                    Some(url) => Some(fetch_bytes(&http, url).await?),
                    None => None,
                };
                let data = fetch_bytes(&http, &plan.segment_url).await?;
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

async fn fetch_playlist(http: &reqwest::Client, url: &str) -> Result<Playlist> {
    let bytes = fetch_bytes(http, url).await?;
    m3u8_rs::parse_playlist_res(&bytes)
        .map_err(|err| ScError::Hls(format!("playlist parse: {err:?}")))
}

async fn fetch_bytes(http: &reqwest::Client, url: &str) -> Result<Vec<u8>> {
    let mut last_err: Option<reqwest::Error> = None;
    for attempt in 0..3 {
        if attempt > 0 {
            tokio::time::sleep(std::time::Duration::from_millis(250 * attempt as u64)).await;
        }
        match http
            .get(url)
            .header(reqwest::header::USER_AGENT, USER_AGENT)
            .send()
            .await
        {
            Ok(resp) => match resp.error_for_status() {
                Ok(ok_resp) => match ok_resp.bytes().await {
                    Ok(bytes) => return Ok(bytes.to_vec()),
                    Err(err) => last_err = Some(err),
                },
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
        let cipher =
            Aes128CbcEnc::new(GenericArray::from_slice(&key), GenericArray::from_slice(&iv));
        let encrypted = cipher
            .encrypt_padded_mut::<Pkcs7>(&mut buf, plaintext.len())
            .unwrap()
            .to_vec();
        let decrypted = decrypt_in_place(&key, &iv, encrypted).unwrap();
        assert_eq!(decrypted, plaintext);
    }
}
