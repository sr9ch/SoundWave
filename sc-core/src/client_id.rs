use crate::error::{Result, ScError};
use futures_util::stream::{self, StreamExt};
use once_cell::sync::Lazy;
use regex::Regex;
use std::collections::HashSet;
use std::time::{Duration, Instant};
use tokio::sync::{Mutex, RwLock};

/// Bundles served from the web app. The client_id lives inside one of them.
static RE_BUNDLE: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r#"https://a-v2\.sndcdn\.com/assets/[^"'\s]+\.js"#).expect("bundle regex")
});

/// Pages that still ship the client id to a plain HTTP client. The mobile
/// Next.js app carries the id in its `__NEXT_DATA__` payload and stays
/// reachable when the desktop edge blocks; desktop pages are the fallback.
const PAGES: &[&str] = &[
    "https://m.soundcloud.com/",
    "https://soundcloud.com/",
    "https://soundcloud.com/discover",
];

/// `client_id:"<32>"`, `client_id = '<32>'`, `"client_id": "<32>"`,
/// `"clientId":"<32>"`.
static RE_CLIENT_ID: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r#"client[_-]?[iI]d["']?\s*[:=]\s*["']([0-9a-zA-Z]{32})["']"#)
        .expect("client_id regex")
});

struct CachedId {
    value: String,
    fetched: Instant,
}

/// Harvests and caches the public web client_id.
///
/// SoundCloud rotates these on deploys and revokes leaked ones, so the value is
/// treated as disposable: cache, validate by use, rotate on 401.
pub struct ClientIdSource {
    http: reqwest::Client,
    cache: RwLock<Option<CachedId>>,
    harvest_lock: Mutex<()>,
    ttl: Duration,
}

impl ClientIdSource {
    pub fn new(http: reqwest::Client) -> Self {
        Self {
            http,
            cache: RwLock::new(None),
            harvest_lock: Mutex::new(()),
            ttl: Duration::from_secs(6 * 60 * 60),
        }
    }

    /// Skip harvesting: use a client_id copied from DevTools.
    pub async fn seed(&self, id: impl Into<String>) {
        *self.cache.write().await = Some(CachedId {
            value: id.into(),
            fetched: Instant::now(),
        });
    }

    pub async fn get(&self) -> Result<String> {
        if let Some(cached) = self.cache.read().await.as_ref() {
            if cached.fetched.elapsed() < self.ttl {
                return Ok(cached.value.clone());
            }
        }
        // Coalesce concurrent cold-start callers into a single harvest.
        let _guard = self.harvest_lock.lock().await;
        if let Some(cached) = self.cache.read().await.as_ref() {
            if cached.fetched.elapsed() < self.ttl {
                return Ok(cached.value.clone());
            }
        }
        let value = self.harvest().await?;
        *self.cache.write().await = Some(CachedId {
            value: value.clone(),
            fetched: Instant::now(),
        });
        Ok(value)
    }

    pub async fn invalidate(&self) {
        *self.cache.write().await = None;
    }

    pub(crate) async fn invalidate_if_current(&self, rejected: &str) {
        let mut cache = self.cache.write().await;
        if cache.as_ref().is_some_and(|id| id.value == rejected) {
            *cache = None;
        }
    }

    /// Pull every bundle of the first page that answers and scan for the id.
    pub async fn harvest(&self) -> Result<String> {
        let http = self.http.clone();
        let mut notes: Vec<String> = Vec::new();
        for page in PAGES {
            let response = match http
                .get(*page)
                .header(reqwest::header::ACCEPT, "text/html,application/xhtml+xml")
                .header(reqwest::header::ACCEPT_LANGUAGE, "en-US,en;q=0.9")
                .send()
                .await
            {
                Ok(resp) => resp,
                Err(err) => {
                    notes.push(format!("{page} -> {err}"));
                    continue;
                }
            };
            let status = response.status();
            let html = response.text().await.unwrap_or_default();
            notes.push(format!("{page} -> {status} {} bytes", html.len()));
            if !status.is_success() {
                continue;
            }

            if let Some(id) = extract_client_id(&html) {
                return Ok(id);
            }

            let mut seen = HashSet::new();
            let mut bundles: Vec<String> = RE_BUNDLE
                .find_iter(&html)
                .map(|m| m.as_str().to_string())
                .filter(|url| seen.insert(url.clone()))
                .collect();
            // SoundCloud places the main app chunk (containing client_id) near
            // the end of the asset list; scanning in reverse matches yt-dlp.
            bundles.reverse();
            bundles.truncate(12);
            if bundles.is_empty() {
                continue;
            }

            let mut bodies = stream::iter(bundles)
                .map(|url| {
                    let http = http.clone();
                    async move {
                        let resp = http
                            .get(url)
                            .header(reqwest::header::ACCEPT, "*/*")
                            .send()
                            .await
                            .ok()?;
                        if !resp.status().is_success() {
                            return None;
                        }
                        resp.text().await.ok()
                    }
                })
                .buffer_unordered(6);

            while let Some(body) = bodies.next().await {
                if let Some(body) = body {
                    if let Some(id) = extract_client_id(&body) {
                        return Ok(id);
                    }
                }
            }
        }

        Err(ScError::NoClientId(format!(
            "no client_id in the web bundles; pass one manually (SC_CLIENT_ID); {}",
            notes.join("; ")
        )))
    }
}

/// Extract a client_id from HTML or from a JS bundle.
pub fn extract_client_id(text: &str) -> Option<String> {
    RE_CLIENT_ID
        .captures(text)
        .and_then(|c| c.get(1))
        .map(|m| m.as_str().to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn finds_minified_and_json_forms() {
        let a = r#"var x={client_id:"a1b2c3d4e5f60718293a4b5c6d7e8f90"};"#;
        let b = r#"{"client_id": "0123456789abcdef0123456789abcdef"}"#;
        assert_eq!(
            extract_client_id(a).as_deref(),
            Some("a1b2c3d4e5f60718293a4b5c6d7e8f90")
        );
        assert_eq!(
            extract_client_id(b).as_deref(),
            Some("0123456789abcdef0123456789abcdef")
        );
    }

    #[test]
    fn ignores_short_values() {
        assert_eq!(extract_client_id(r#"client_id:"deadbeef""#), None);
    }
}
