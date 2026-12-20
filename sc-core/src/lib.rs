pub mod api;
pub mod client_id;
pub mod download;
pub mod error;
pub mod hls;
pub mod models;
pub mod session;
pub mod stream;

#[cfg(test)]
mod test_http;

pub use api::{Resolved, SoundCloud};
pub use error::{Result, ScError};
pub use models::{ChartEntry, ChartPage, Comment, Page, Playlist, Track, Transcoding, User};
pub use session::Session;
pub use stream::{Protocol, StreamInfo, StreamKind};

/// Desktop Chrome UA. SoundCloud serves the web bundle (and a client_id inside it)
/// only to something that looks like a browser.
pub const USER_AGENT: &str = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36";
