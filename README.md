<p align="center">
  <img src="assets/soundwave-logo.png" width="96" height="96" alt="SoundWave logo" />
</p>

<h1 align="center">SoundWave</h1>

<p align="center">
  <a href="https://github.com/sr9ch/SoundWave/releases/latest">Скачать последний релиз (APK / AAB / CLI)</a>
</p>

Кроссплатформенное Rust-ядро (`sc-core`, `sc-ffi`, `sc-cli`) и нативный Android-клиент (Jetpack Compose + Material 3 + Media3 ExoPlayer) для SoundCloud: работа с `api-v2` без платного developer-ключа, OAuth-сессия и официальный TV/Device pairing, стриминг (HLS/progressive), скачивание треков и плейлистов с метаданными, эквалайзер, ReplayGain, Autoplay Radio и таймкод-комментарии.

## Структура проекта

- `sc-core` — Rust-библиотека: сбор `client_id`, OAuth-сессия, `api-v2`, резолв стримов, HLS + AES-128, ID3/MP4-тегирование.
- `sc-ffi` — UniFFI-интерфейс (`cdylib` + `uniffi-bindgen`) для Android.
- `sc-cli` — CLI-клиент `sc` для проверки ядра и скачивания треков/плейлистов.
- `android` — Android-приложение `dev.soundwave.app` (minSdk 26, targetSdk 36, ABIs `arm64-v8a` и `x86_64`, 16 KB ELF page alignment).
- `assets` — исходники логотипа (`soundwave-logo.png` 512×512, `soundwave-logo.svg`).

## Сборка Rust CLI

```bash
cargo build --release
```

Бинарник: `target/release/sc`.

### Быстрый старт (CLI)

```bash
# 1. добыть web client_id (кэшируется в памяти процесса)
sc id

# 2. поиск
sc search "lofi hip hop"

# 3. подписанный url стрима (progressive или HLS)
sc stream 465546846

# 4. скачать трек или целый плейлист
sc download https://soundcloud.com/artist/track ./downloads
sc download https://soundcloud.com/artist/sets/playlist ./downloads
```

### Аккаунт (CLI)

Нужен `oauth_token` из веб-сессии (`soundcloud.com` → Cookie `oauth_token`):

```bash
sc login "v2:..."          # проверит через api-auth и сохранит в ~/.config/sc/session.json (0600)
# или
export SC_OAUTH_TOKEN="v2:..."
sc me
sc likes 50
sc feed
```

| Переменная окружения | Назначение |
|---|---|
| `SC_OAUTH_TOKEN` | токен сессии, приоритетнее файла |
| `SC_CLIENT_ID` | пропустить добычу `client_id`, использовать заданный |

## Пересборка нативных библиотек и UniFFI-биндингов (Android)

Требуются Android NDK r28+ и [`cargo-ndk`](https://github.com/bbqsrc/cargo-ndk) с целями `aarch64-linux-android` и `x86_64-linux-android`:

```bash
# 1. Собрать 16 KB-выровненные libsc_ffi.so для arm64-v8a и x86_64
RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384" \
  cargo ndk -t arm64-v8a -t x86_64 -o android/app/src/main/jniLibs build -p sc-ffi --release

# 2. Перегенерировать Android-совместимые Kotlin-биндинги (используется sc-ffi/uniffi.toml)
cargo build -p sc-ffi
cargo run -p sc-ffi --features cli --bin uniffi-bindgen -- generate \
  --library target/debug/libsc_ffi.so \
  --language kotlin \
  --config sc-ffi/uniffi.toml \
  --out-dir android/app/src/main/kotlin
```

## Сборка и релиз Android

### Подпись релиза

По умолчанию `release` собирается **неподписанным** (debug-ключ никогда не подставляется молча).

#### 1. Генерация ключа подписи (один раз)

```bash
keytool -genkeypair -v \
  -keystore android/release.keystore \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -alias soundwave
```

Сохраните `android/release.keystore` и пароли в надёжном месте (файл в `.gitignore` и не попадёт в git).

#### 2. Локальная сборка

Создайте `android/keystore.properties` (игнорируется git) и укажите свои пароли:

```properties
storeFile=release.keystore
storePassword=...
keyAlias=soundwave
keyPassword=...
```

Для локальной установки R8-минифицированного release APK на тестовое устройство без release keystore можно явно передать `-PallowDebugSigning=true`.

#### 3. Автоматическая публикация в GitHub Releases

В репозитории настроены workflow [ci.yml](.github/workflows/ci.yml) и [release.yml](.github/workflows/release.yml).
Чтобы GitHub Actions автоматически собирал и подписывал релизные APK/AAB при пуше тега `v*`:

1. Закодируйте ключ в base64:
   ```bash
   base64 -w 0 android/release.keystore
   ```
2. Добавьте 4 секрета в **Settings → Secrets and variables → Actions**:
   - `SOUNDWAVE_KEYSTORE_BASE64` — строка из шага 1
   - `SOUNDWAVE_KEYSTORE_PASSWORD` — пароль хранилища (`storePassword`)
   - `SOUNDWAVE_KEY_ALIAS` — алиас ключа (`soundwave`)
   - `SOUNDWAVE_KEY_PASSWORD` — пароль ключа (`keyPassword`)
3. Создайте и запушьте тег:
   ```bash
   git tag v1.0.0 && git push origin v1.0.0
   ```
   Workflow соберёт Linux CLI (`sc`), 16 KB-выровненный `libsc_ffi.so`, подписанные `SoundWave-v1.0.0.apk` и `SoundWave-v1.0.0.aab`, `SHA256SUMS.txt` и опубликует GitHub Release.

### Команды сборки

```bash
cd android

# Релизный APK (R8 full mode + shrinkResources)
./gradlew assembleRelease

# Релизный Android App Bundle (Google Play)
./gradlew bundleRelease
```

Артефакты:
- `android/app/build/outputs/apk/release/`
- `android/app/build/outputs/bundle/release/`

## Проверка и тесты

```bash
# Rust: unit-тесты и строгий clippy
cargo test --workspace
cargo clippy --workspace --all-targets -- -D warnings

# Android: unit-тесты и Lint
cd android
./gradlew testDebugUnitTest lintDebug
```

## Ограничения

- 256 kbps и Go+-каталог — серверные гейты SoundCloud (требуют Go+-подписку на аккаунте).
- Widevine/FairPlay DRM не поддерживается.
- HLS-скачивание собирает fMP4 (`init` + медиа-сегменты); ID3/MP4-теги пишутся в progressive MP3/M4A.
