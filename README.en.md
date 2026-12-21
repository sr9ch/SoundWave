<p align="center">
  <img src="assets/soundwave-logo.png" width="88" height="88" alt="">
</p>

<h1 align="center">SoundWave</h1>

<p align="center"><a href="README.md">Русский</a> · <strong>English</strong></p>

<p align="center">An independent, open-source SoundCloud client for Android.</p>

<p align="center">
  <a href="https://github.com/sr9ch/SoundWave/releases/download/v1.1.5/SoundWave-v1.1.5.apk"><strong>Download APK 1.1.5</strong></a> ·
  <a href="https://github.com/sr9ch/SoundWave/releases/latest">Latest release</a> ·
  <a href="CHANGELOG.md">Changelog</a> ·
  <a href="docs/CLI.md">Linux CLI</a>
</p>

Search for music by title, artist, or genre, listen to your feed, and build playlists. Adjust the equalizer, reorder your queue, or tap a timestamp in a comment to jump to that point in a track. Downloaded tracks are available offline.

## Install on Android

SoundWave requires a 64-bit version of Android 8.0 or later (`arm64-v8a` or `x86_64`). The app interface is in Russian, so the instructions below include the labels you’ll see on your device.

1. On your phone, download [SoundWave-v1.1.5.apk](https://github.com/sr9ch/SoundWave/releases/download/v1.1.5/SoundWave-v1.1.5.apk) from GitHub Releases. Choose the `.apk` file, not the `.aab` bundle.
2. Open the downloaded file. If Android asks you to allow installs from your browser or file manager, verify the source before granting permission and confirming the installation.
3. On first launch, tap **Пропустить** (Skip) to try the app without an account. To sign in, tap **Скопировать код** (Copy code), then **Открыть страницу активации** (Open activation page), and confirm on SoundCloud.

**Upgrading from 1.0.0?** Install the 1.1.5 APK over your existing app. There’s no need to uninstall it first. Starting with 1.1.0, you can get updates directly in SoundWave.

## Updates from GitHub

SoundWave checks for stable releases at launch and while the app is running. After a successful check, it waits at least six hours before checking again automatically. When an update is available, SoundWave shows the version number and download size.

- **Обновить** (Update) downloads the APK. Once SoundWave verifies the file size, SHA-256 checksum, package name, version, and signature, tap **Установить** (Install) and confirm in Android.
- **Позже** (Later) dismisses the prompt until the next check.
- **Больше не показывать эту версию** (Skip this version) hides only this release. SoundWave will still notify you about the next one.

To check manually, open **Библиотека → Обновления** (Library → Updates). This also shows a release you chose to skip. You don’t need to sign in to SoundCloud to check for updates.

## Library and playback

| Task | How to do it |
| --- | --- |
| Open the full player | Swipe up on the mini player to access the queue, comments, and Audio Lab. |
| Find your playlists and stations | Sign in and open **Библиотека → Плейлисты** (Library → Playlists). Private playlists appear here without making them public. |
| Create a playlist | Tap **+**, enter a name, and save the playlist. |
| Find likes saved only on your phone | Open **Библиотека → Понравившиеся треки → Только на устройстве** (Library → Liked tracks → On this device only). Tracks appear here if SoundCloud rejects a like. |
| Export downloads to shared storage on Android 10 or later | Open **Библиотека → Скачанные** (Library → Downloads) and tap **Экспортировать в Music/SoundWave** (Export to Music/SoundWave). |

To find a specific recording, paste its public link into search, such as `https://soundcloud.com/artist/track`.

If a track has no compatible stream, SoundWave can ask the installed SoundCloud app to play it through Android. The player displays “SoundCloud”. You can still pause, seek and manage the queue from SoundWave. Playback access and listening history use the account in the SoundCloud app. If MIUI blocks background startup, open SoundCloud first or allow it to start automatically.

If SoundCloud selects a remix, SoundWave stops it and opens the exact link in the SoundCloud app. Returning to SoundWave automatically depends on Android settings. The standard build does not declare “Display over other apps”. For automatic return, download the [optional APK](https://github.com/sr9ch/SoundWave/releases/download/v1.1.5/SoundWave-v1.1.5-auto-return.apk). This APK updates the existing installation and lets you grant that special access manually. MIUI may also require permission to open windows from the background. SoundWave does not draw overlays.

Availability and audio quality depend on your region, track licensing and subscription. SoundWave itself cannot decode Widevine or FairPlay streams. Only download content you have permission to save.

## Help and documentation

The following guides are in Russian:

- [Sign-in, downloads, updates, and troubleshooting](docs/ANDROID.md)
- [Linux CLI installation and commands](docs/CLI.md)
- [Building from source and publishing a release](docs/BUILD.md)
- [Android tests](docs/BUILD.md#4-соберите-debug-apk-и-запустите-проверки)

[Report a bug](https://github.com/sr9ch/SoundWave/issues) with your SoundWave version, device model, Android version, and steps to reproduce the issue. Remove personal data and tokens from logs before sharing them.

SoundWave is not affiliated with SoundCloud. The source code is available under the [MIT License](LICENSE). The [Inter Tight](https://github.com/google/fonts/tree/main/ofl/intertight) font is distributed under the [SIL Open Font License](android/app/src/main/assets/licenses/OFL-InterTight.txt).
