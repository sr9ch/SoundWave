use crate::error::{Result, ScError};
use crate::USER_AGENT;
use serde::{Deserialize, Serialize};
use std::path::Path;
use std::time::{SystemTime, UNIX_EPOCH};

/// OAuth session of an account.
///
/// The token is the same `oauth_token` cookie the web player uses. api-v2
/// accepts it as `Authorization: OAuth <token>`. When the web session also
/// exposes `oauth_refresh_token`, the access token can be renewed without
/// asking the user to sign in again.
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
pub struct Session {
    pub access_token: String,
    #[serde(default)]
    pub refresh_token: Option<String>,
    #[serde(default)]
    pub expires_at: Option<i64>,
    #[serde(default)]
    pub user_id: Option<u64>,
}

#[derive(Debug, Deserialize)]
struct RefreshResponse {
    access_token: String,
    #[serde(default)]
    refresh_token: Option<String>,
    #[serde(default)]
    expires_in: Option<i64>,
}

impl Session {
    pub fn new(access_token: impl Into<String>) -> Self {
        Self {
            access_token: access_token.into(),
            ..Default::default()
        }
    }

    /// Accepts a bare token, `oauth_token=...`, or a full cookie header.
    pub fn from_cookie(raw: &str) -> Self {
        let trimmed = raw.trim().trim_matches('"');
        let token = trimmed
            .split(';')
            .map(str::trim)
            .find_map(|pair| pair.strip_prefix("oauth_token="))
            .unwrap_or(trimmed);
        Self::new(token.trim().trim_matches('"').to_string())
    }

    /// Conservative: refresh a minute before the server-declared expiry.
    pub fn is_expired(&self) -> bool {
        match self.expires_at {
            Some(exp) => now_secs() + 60 >= exp,
            None => false,
        }
    }

    /// `secure.soundcloud.com/oauth/token` is what the web player uses to
    /// rotate `oauth_token` from `oauth_refresh_token`.
    pub async fn refresh(&mut self, http: &reqwest::Client, client_id: &str) -> Result<()> {
        let refresh_token = self.refresh_token.clone().ok_or(ScError::Unauthorized)?;
        let url = format!("https://secure.soundcloud.com/oauth/token?client_id={client_id}");
        let resp = http
            .post(url)
            .header(reqwest::header::USER_AGENT, USER_AGENT)
            .header(
                reqwest::header::CONTENT_TYPE,
                "application/x-www-form-urlencoded; charset=UTF-8",
            )
            .form(&[
                ("client_id", client_id),
                ("grant_type", "refresh_token"),
                ("refresh_token", refresh_token.as_str()),
            ])
            .send()
            .await?;

        if !resp.status().is_success() {
            return Err(ScError::Unauthorized);
        }

        let body: RefreshResponse = resp.json().await?;
        if body.access_token.is_empty() {
            return Err(ScError::Unauthorized);
        }
        self.access_token = body.access_token;
        if let Some(next) = body.refresh_token {
            self.refresh_token = Some(next);
        }
        if let Some(ttl) = body.expires_in {
            self.expires_at = Some(now_secs() + ttl.max(0));
        }
        Ok(())
    }

    /// Cheap validity probe: api-auth returns 200 only for a live session.
    pub async fn verify(&self, http: &reqwest::Client, client_id: &str) -> Result<()> {
        if self.access_token.is_empty() {
            return Err(ScError::Unauthorized);
        }
        let url = format!("https://api-auth.soundcloud.com/connect/session?client_id={client_id}");
        let body = serde_json::json!({ "session": { "access_token": self.access_token } });
        let resp = http
            .post(url)
            .header(reqwest::header::USER_AGENT, USER_AGENT)
            .json(&body)
            .send()
            .await?;
        if resp.status().is_success() {
            Ok(())
        } else {
            Err(ScError::Unauthorized)
        }
    }

    pub fn load(path: &Path) -> Result<Option<Self>> {
        match std::fs::read_to_string(path) {
            Ok(raw) => Ok(Some(serde_json::from_str(&raw)?)),
            Err(err) if err.kind() == std::io::ErrorKind::NotFound => Ok(None),
            Err(err) => Err(err.into()),
        }
    }

    /// Writes 0600 atomically to a temp file, then renames. Tokens are never world-readable.
    pub fn save(&self, path: &Path) -> Result<()> {
        if let Some(parent) = path.parent() {
            std::fs::create_dir_all(parent)?;
        }
        let tmp = path.with_extension("json.tmp");
        let payload = serde_json::to_vec_pretty(self)?;
        #[cfg(unix)]
        {
            use std::io::Write;
            use std::os::unix::fs::OpenOptionsExt;
            let mut file = std::fs::OpenOptions::new()
                .write(true)
                .create(true)
                .truncate(true)
                .mode(0o600)
                .open(&tmp)?;
            file.write_all(&payload)?;
            file.sync_all()?;
        }
        #[cfg(not(unix))]
        {
            std::fs::write(&tmp, &payload)?;
        }
        std::fs::rename(&tmp, path)?;
        Ok(())
    }
}

fn now_secs() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

#[cfg(test)]
mod tests {    use super::*;

    #[test]
    fn parses_cookie_forms() {
        assert_eq!(Session::from_cookie("abc").access_token, "abc");
        assert_eq!(Session::from_cookie("oauth_token=abc").access_token, "abc");
        assert_eq!(
            Session::from_cookie("lang=en; oauth_token=abc; tz=3").access_token,
            "abc"
        );
    }
}
