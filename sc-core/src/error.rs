use thiserror::Error;

#[derive(Debug, Error)]
pub enum ScError {
    #[error("http: {0}")]
    Http(#[source] reqwest::Error),
    #[error("json: {0}")]
    Json(#[from] serde_json::Error),
    #[error("io: {0}")]
    Io(#[from] std::io::Error),
    #[error("url: {0}")]
    Url(#[from] url::ParseError),

    /// Non-2xx answer that is not a session problem.
    #[error("api {status}: {body}")]
    Api { status: u16, body: String },

    #[error("unauthorized: oauth token missing, expired or revoked")]
    Unauthorized,

    #[error("client_id unavailable: {0}")]
    NoClientId(String),

    #[error("no playable stream for track {0}")]
    NoStream(u64),

    /// 30s preview: Go+ / policy SNIP. The full file is not in the API answer.
    #[error("track {0} is a preview only (30s, Go+ needed)")]
    Preview(u64),

    /// Widevine/FairPlay: the media is encrypted with a CDM, not with a plain AES key.
    #[error("track {0} is DRM protected (widevine/fairplay), no decryption key in reach")]
    Drm(u64),

    #[error("hls: {0}")]
    Hls(String),

    #[error("{0}")]
    Other(String),
}

impl From<reqwest::Error> for ScError {
    fn from(error: reqwest::Error) -> Self {
        // Signed media and private track URLs must not reach UI errors or logs.
        Self::Http(error.without_url())
    }
}

pub type Result<T> = std::result::Result<T, ScError>;
