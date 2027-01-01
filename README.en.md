<p align="center">
  <img src="assets/soundwave-banner.png" width="100%" alt="SoundWave">
</p>

<p align="center"><a href="README.md">Русский</a> · <strong>English</strong></p>

<p align="center">An independent, open-source SoundCloud client for Android.</p>

<p align="center">
  <a href="https://github.com/sr9ch/SoundWave/releases/latest/download/SoundWave.apk"><strong>Download latest APK</strong></a> ·
  <a href="https://github.com/sr9ch/SoundWave/releases/latest">Latest release</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

[![CI](https://github.com/sr9ch/SoundWave/actions/workflows/ci.yml/badge.svg)](https://github.com/sr9ch/SoundWave/actions/workflows/ci.yml)
[![GitHub Release](https://img.shields.io/github/v/release/sr9ch/SoundWave)](https://github.com/sr9ch/SoundWave/releases/latest)
[![Android 8+ ARM64](https://img.shields.io/badge/Android-8%2B%20ARM64-28754b)](docs/BUILD.md)
[![MIT](https://img.shields.io/badge/license-MIT-42639b)](LICENSE)

SoundWave brings a SoundCloud feed, an equalizer and an offline library to Android. Switch the interface between **English and Russian** in the app.

| Feature | What you can do |
| --- | --- |
| Discovery | Browse Following and Discover, search by title, artist or genre, or paste a public track link. |
| Player & track menu | Reorder the queue with drag and drop, tune the equalizer in Audio Lab, jump to a comment timestamp, and share tracks (including an offline QR code). |
| Library & followed likes | Sign in to manage playlists and follow artists, and see which followed users liked a track across lists and the track menu. Listen offline to tracks you have permission to save. |
| Data usage | Choose Data Saver for streaming or restrict new downloads to Wi-Fi. |
| Appearance | Pick *Dark / Light / System* mode across 6 universal paired themes (Classic, Vanta, Gruvbox, Catppuccin, Tokyo Night, Nord), 17 accent presets (+ system & custom HEX), and 14 adaptive launcher icons. |

[How to contribute screenshots](docs/screenshots/README.md)

## Install on Android

SoundWave requires Android 8.0 or later with ARM64 (`arm64-v8a`) support.

1. On your phone, download [SoundWave.apk](https://github.com/sr9ch/SoundWave/releases/latest/download/SoundWave.apk) from GitHub Releases.
2. Open the downloaded file. If Android asks you to allow installs from your browser or file manager, verify the source before granting permission and confirming the installation.
3. On first launch, tap **Пропустить** (Skip) to try the app without an account. To sign in, tap **Скопировать код** (Copy code), then **Открыть страницу активации** (Open activation page), and confirm on SoundCloud.
4. To switch to English, open **Библиотека → Настройки → Язык → English** (Library → Settings → Language).

## Updates and preview builds

Open **Library → Settings → Updates** for manual checks. Stable releases are the default. Enable **Preview builds** to try upcoming changes from [GitHub Releases](https://github.com/sr9ch/SoundWave/releases). Turning the option off leaves your installed version in place until a newer stable build becomes available.

SoundWave checks GitHub at launch and while the app is running. Automatic checks are at least six hours apart after success. No SoundCloud account is required. Tap **Update** to download the APK. After SoundWave checks its size, SHA-256, package, version and signature, tap **Install** and confirm in Android. **Later** dismisses the prompt and **Skip this version** hides that release.

## Library and playback

| Task | How to do it |
| --- | --- |
| Open the full player | Swipe up on the mini player to access the queue, comments, and Audio Lab. |
| Change tracks | Swipe left on the mini player to skip ahead. Swipe right to restart the current track or go back to the previous one. |
| Follow an artist | Tap the person with a plus sign next to the heart in the mini player. A checkmark means you’re following the artist. |
| Find your playlists and stations | Sign in and open **Library → Playlists**. Private playlists appear here without making them public. |
| Create a playlist | Tap **+**, enter a name, and save the playlist. |
| Find likes saved only on your phone | Open **Library → Liked tracks → On this device only**. Tracks appear here if SoundCloud rejects a like. |
| Export downloads to shared storage on Android 10 or later | Open **Library → Downloads** and tap **Export to Music/SoundWave**. |

To find a specific recording, paste a public link such as `https://soundcloud.com/artist/track` into search. To open it in SoundCloud, choose **Open in SoundCloud** from the track menu.

Your region, track licensing, and SoundCloud subscription determine which tracks you can play in full and at what quality. SoundWave does not bypass Widevine, FairPlay or subscription restrictions. Only download content you have permission to save.

## How it works

The [Android app](android/) uses Kotlin, Jetpack Compose and Material 3 for the interface and Media3 for playback. [sc-core](sc-core/) handles the catalog, sessions, streams and downloads in Rust. [sc-ffi](sc-ffi/) exposes that code to Kotlin through UniFFI and JNA. Build the ARM64 library from source before running the app.

## Roadmap and support

The next priorities proposed for the project are real-device screenshots in both languages, playback checks on a wider range of Android phones and more consistent release builds. Contributions are welcome, especially reports with a reproducible example.

If SoundWave helps you, star the repository, [suggest an improvement](https://github.com/sr9ch/SoundWave/issues/new/choose) or [contribute a fix](CONTRIBUTING.md). Please report security concerns [privately](SECURITY.md).

## Help and documentation

The following guides are in Russian:

- [Sign-in, downloads, updates, and troubleshooting](docs/ANDROID.md)
- [Building from source and publishing a release](docs/BUILD.md)
- [Android tests](docs/BUILD.md#4-соберите-debug-apk-и-запустите-проверки)

[Report a bug](https://github.com/sr9ch/SoundWave/issues) with your SoundWave version, device model, Android version, and steps to reproduce the issue. Remove personal data and tokens from logs before sharing them.

SoundWave is not affiliated with SoundCloud. The source code is available under the [MIT License](LICENSE). The [Inter Tight](https://github.com/google/fonts/tree/main/ofl/intertight) font is distributed under the [SIL Open Font License](android/app/src/main/assets/licenses/OFL-InterTight.txt).
