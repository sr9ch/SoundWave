use sc_core::download::sanitize;
use sc_core::{Resolved, ScError, Session, SoundCloud, StreamKind, Track};
use std::io::Write;
use std::path::PathBuf;

#[tokio::main]
async fn main() {
    if let Err(err) = run().await {
        eprintln!("error: {err}");
        std::process::exit(1);
    }
}

async fn run() -> sc_core::Result<()> {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let Some(command) = args.first().map(String::as_str) else {
        usage();
        return Ok(());
    };

    let sc = SoundCloud::new()?;
    if let Ok(client_id) = std::env::var("SC_CLIENT_ID") {
        sc.seed_client_id(client_id).await;
    }
    let stored = if matches!(command, "id" | "login") {
        None
    } else {
        attach_session(&sc).await
    };
    let result = run_command(&sc, command, &args).await;
    // A rotating refresh token has to survive the CLI process. Never persist
    // an environment override or replace a login changed by another process.
    if let Some((path, original)) = stored {
        if let Some(current) = sc.session().await {
            if current.access_token != original.access_token
                || current.refresh_token != original.refresh_token
            {
                if let Some(on_disk) = Session::load(&path)? {
                    if on_disk.access_token == original.access_token
                        && on_disk.refresh_token == original.refresh_token
                    {
                        current.save(&path)?;
                    }
                }
            }
        }
    }
    result
}

async fn run_command(sc: &SoundCloud, command: &str, args: &[String]) -> sc_core::Result<()> {
    match command {
        "id" => {
            println!("{}", sc.client_id().await?);
        }
        "login" => {
            let token = match args
                .get(1)
                .cloned()
                .or_else(|| std::env::var("SC_OAUTH_TOKEN").ok())
            {
                Some(token) => token,
                None => {
                    let mut line = String::new();
                    std::io::stdin().read_line(&mut line)?;
                    line
                }
            };
            let session = Session::from_cookie(&token);
            if session.access_token.is_empty() {
                return Err(ScError::Unauthorized);
            }
            sc.set_session(session).await?;
            let persisted = sc.session().await.ok_or(ScError::Unauthorized)?;
            if let Some(path) = session_path() {
                persisted.save(&path)?;
                println!("session verified, stored at {}", path.display());
            } else {
                println!("session verified (no HOME, not persisted)");
            }
        }
        "me" => {
            let me = sc.me().await?;
            println!("{} ({})", me.username, me.id);
            println!(
                "tracks: {}  playlists: {}  followers: {}  following: {}",
                me.track_count.unwrap_or(0),
                me.playlist_count.unwrap_or(0),
                me.followers_count.unwrap_or(0),
                me.followings_count.unwrap_or(0)
            );
        }
        "search" => {
            if args.len() < 2 {
                return Err(ScError::Other("usage: sc search <query>".into()));
            }
            let query = args[1..].join(" ");
            let page = sc.search_tracks(&query, 20).await?;
            for (index, track) in page.collection.iter().enumerate() {
                println!(
                    "{:>3}. {:>10}  {:>5}  {} - {}",
                    index + 1,
                    track.id,
                    track.duration_string(),
                    track.artist(),
                    track.title
                );
            }
            if let Some(next) = page.next_href {
                println!("next: {next}");
            }
        }
        "likes" => {
            let limit = args
                .get(1)
                .and_then(|v| v.parse::<u32>().ok())
                .unwrap_or(20);
            let me = sc.me().await?;
            let page = sc.user_likes(me.id, limit).await?;
            for (index, track) in page.collection.iter().enumerate() {
                println!(
                    "{:>3}. {:>10}  {:>5}  {} - {}",
                    index + 1,
                    track.id,
                    track.duration_string(),
                    track.artist(),
                    track.title
                );
            }
        }
        "playlists" => {
            if args.len() < 2 {
                return Err(ScError::Other("usage: sc playlists <query>".into()));
            }
            let query = args[1..].join(" ");
            let page = sc.search_playlists(&query, 20).await?;
            for (index, playlist) in page.collection.iter().enumerate() {
                println!(
                    "{:>3}. {:>10}  {:>4} tracks  {} - {}",
                    index + 1,
                    playlist.id,
                    playlist.track_count.unwrap_or(playlist.tracks.len() as u64),
                    playlist
                        .user
                        .as_ref()
                        .map(|u| u.username.as_str())
                        .unwrap_or("Unknown"),
                    playlist.title
                );
            }
        }
        "playlist" => {
            let id = args
                .get(1)
                .and_then(|v| v.parse::<u64>().ok())
                .ok_or_else(|| ScError::Other("usage: sc playlist <id>".into()))?;
            let playlist = sc.playlist(id).await?;
            println!(
                "{} - {} ({} tracks, user {})",
                playlist
                    .user
                    .as_ref()
                    .map(|u| u.username.as_str())
                    .unwrap_or("Unknown"),
                playlist.title,
                playlist.track_count.unwrap_or(playlist.tracks.len() as u64),
                playlist.user.as_ref().map(|u| u.id).unwrap_or(0)
            );
            for (index, track) in playlist.tracks.iter().enumerate() {
                println!(
                    "{:>3}. {:>10}  {:>5}  {} - {}",
                    index + 1,
                    track.id,
                    track.duration_string(),
                    track.artist(),
                    track.title
                );
            }
        }
        "mylists" => {
            let limit = args
                .get(1)
                .and_then(|v| v.parse::<u32>().ok())
                .unwrap_or(50);
            let page = sc.my_playlists(limit).await?;
            for (index, playlist) in page.collection.iter().enumerate() {
                println!(
                    "{:>3}. {:>10}  {:>4} tracks  {}",
                    index + 1,
                    playlist.id,
                    playlist.track_count.unwrap_or(playlist.tracks.len() as u64),
                    playlist.title
                );
            }
        }
        "userlists" => {
            let target = args
                .get(1)
                .ok_or_else(|| ScError::Other("usage: sc userlists <user_id|url>".into()))?;
            let user_id = if let Ok(id) = target.parse::<u64>() {
                id
            } else {
                match sc.resolve(target, None).await? {
                    Resolved::User(user) => user.id,
                    _ => return Err(ScError::Other("that url is not a user".into())),
                }
            };
            let page = sc.user_playlists(user_id, 50).await?;
            for (index, playlist) in page.collection.iter().enumerate() {
                println!(
                    "{:>3}. {:>10}  {:>4} tracks  {}",
                    index + 1,
                    playlist.id,
                    playlist.track_count.unwrap_or(playlist.tracks.len() as u64),
                    playlist.title
                );
            }
        }
        "related" => {
            let target = args
                .get(1)
                .ok_or_else(|| ScError::Other("usage: sc related <url|id>".into()))?;
            let track = resolve_track(sc, target).await?;
            let page = sc.related_tracks(track.id, 20).await?;
            for (index, related) in page.collection.iter().enumerate() {
                println!(
                    "{:>3}. {:>10}  {:>5}  {} - {}",
                    index + 1,
                    related.id,
                    related.duration_string(),
                    related.artist(),
                    related.title
                );
            }
        }
        "resolve" => {
            let target = args
                .get(1)
                .ok_or_else(|| ScError::Other("usage: sc resolve <url> [secret_token]".into()))?;
            let secret = args.get(2).map(String::as_str);
            let resolved = resolve_any(sc, target, secret).await?;
            let value = match resolved {
                Resolved::Track(track) => serde_json::to_value(track)?,
                Resolved::Playlist(playlist) => serde_json::to_value(playlist)?,
                Resolved::User(user) => serde_json::to_value(user)?,
                Resolved::Unknown(kind) => serde_json::json!({ "kind": kind }),
            };
            println!("{}", serde_json::to_string_pretty(&value)?);
        }
        "stream" => {
            let target = args
                .get(1)
                .ok_or_else(|| ScError::Other("usage: sc stream <url|id>".into()))?;
            let track = resolve_track(sc, target).await?;
            let info = sc.stream_info(&track, StreamKind::Playback).await?;
            println!(
                "{:?} | preset={} quality={} mime={}",
                info.protocol, info.preset, info.quality, info.mime
            );
            println!("{}", info.url);
        }
        "download" => {
            let target = args
                .get(1)
                .ok_or_else(|| ScError::Other("usage: sc download <url|id> [dir]".into()))?;
            let dir = args
                .get(2)
                .map(PathBuf::from)
                .unwrap_or_else(|| PathBuf::from("downloads"));
            match resolve_any(sc, target, None).await? {
                Resolved::Track(track) => {
                    let path = sc.download_track(&track, &dir).await?;
                    println!("{}", path.display());
                }
                Resolved::Playlist(mut playlist) => {
                    if playlist.tracks.is_empty() {
                        *playlist = sc.playlist(playlist.id).await?;
                    }
                    let playlist_dir = dir.join(sanitize(&playlist.title));
                    let total = playlist.tracks.len();
                    let mut failed = 0usize;
                    for (index, track) in playlist.tracks.iter().enumerate() {
                        print!(
                            "[{}/{}] {} - {} ... ",
                            index + 1,
                            total,
                            track.artist(),
                            track.title
                        );
                        let _ = std::io::stdout().flush();
                        match sc.download_track(track, &playlist_dir).await {
                            Ok(path) => println!(
                                "{}",
                                path.file_name().and_then(|n| n.to_str()).unwrap_or("ok")
                            ),
                            Err(err) => {
                                failed += 1;
                                println!("skip ({err})");
                            }
                        }
                    }
                    println!(
                        "done: {} saved, {} skipped, dir {}",
                        total - failed,
                        failed,
                        playlist_dir.display()
                    );
                    if total == failed {
                        return Err(ScError::Other("no playlist tracks downloaded".into()));
                    }
                }
                Resolved::User(_) => {
                    return Err(ScError::Other(
                        "that is a user url; download a track or playlist".into(),
                    ))
                }
                Resolved::Unknown(kind) => {
                    return Err(ScError::Other(format!("unsupported kind: {kind}")))
                }
            }
        }
        "feed" => {
            let value = sc.home(20).await?;
            println!("{}", serde_json::to_string_pretty(&value)?);
        }
        other => {
            usage();
            return Err(ScError::Other(format!("unknown command: {other}")));
        }
    }

    Ok(())
}

async fn attach_session(sc: &SoundCloud) -> Option<(PathBuf, Session)> {
    let (path, session) = match std::env::var("SC_OAUTH_TOKEN") {
        Ok(token) => (None, Session::from_cookie(&token)),
        Err(_) => {
            let path = session_path()?;
            match Session::load(&path) {
                Ok(Some(session)) => (Some(path), session),
                Ok(None) => return None,
                Err(err) => {
                    eprintln!("warning: error reading session ({err}), continuing anonymous");
                    return None;
                }
            }
        }
    };
    if let Err(err) = sc.set_session(session.clone()).await {
        eprintln!("warning: session rejected ({err}), continuing anonymous");
        return None;
    }
    path.map(|path| (path, session))
}

async fn resolve_track(sc: &SoundCloud, target: &str) -> sc_core::Result<Track> {
    match resolve_any(sc, target, None).await? {
        Resolved::Track(track) => Ok(*track),
        _ => Err(ScError::Other("that url is not a track".into())),
    }
}

async fn resolve_any(
    sc: &SoundCloud,
    target: &str,
    secret: Option<&str>,
) -> sc_core::Result<Resolved> {
    if let Ok(id) = target.parse::<u64>() {
        return Ok(Resolved::Track(Box::new(
            sc.track_with_secret(id, secret).await?,
        )));
    }
    sc.resolve(target, secret).await
}

fn session_path() -> Option<PathBuf> {
    std::env::var_os("HOME").map(|home| {
        PathBuf::from(home)
            .join(".config")
            .join("sc")
            .join("session.json")
    })
}

fn usage() {
    eprintln!(
        r#"sc — SoundCloud api-v2 client

  sc id                     harvest and print a web client_id
  sc login [token]          verify + store an oauth_token (arg, SC_OAUTH_TOKEN or stdin)
  sc me                     current account
  sc search <query>         search tracks
  sc playlists <query>      search playlists
  sc playlist <id>          show a playlist with its tracks
  sc mylists [limit]        your playlists, private included (needs session)
  sc userlists <id|url>     public playlists of any account
  sc related <url|id>       related tracks (recommendations)
  sc likes [limit]          your liked tracks
  sc resolve <url>          resolve a soundcloud.com url to JSON
  sc stream <url|id>        resolve the signed playback url
  sc download <url|id> [dir] download a track or a whole playlist
  sc feed                   your stream (needs session)

env:
  SC_OAUTH_TOKEN   oauth_token cookie value
  SC_CLIENT_ID     skip harvesting, use this client_id
"#
    );
}
