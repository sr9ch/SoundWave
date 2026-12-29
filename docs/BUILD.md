# Сборка SoundWave

[О проекте](../README.md) · [Проверки на Android](#4-соберите-debug-apk-и-запустите-проверки)

Выполняйте команды в Bash из корня репозитория. Сначала соберите нативную библиотеку для Android, затем APK.

## Структура проекта

| Каталог | Назначение |
| --- | --- |
| [sc-core](../sc-core/) | Rust-ядро для работы с каталогом, сессиями, аудиопотоками и загрузками |
| [sc-ffi](../sc-ffi/) | Библиотека `libsc_ffi.so` и генератор Kotlin-кода UniFFI |
| [android](../android/) | Приложение на Jetpack Compose, плеер Media3 и загрузка нативной библиотеки через JNA |
| [assets](../assets/) | Исходники логотипа |

## Rust

В CI и для выпуска используется Rust 1.100.1. Установите эту версию через [rustup](https://rustup.rs/). В репозитории есть `Cargo.lock`, поэтому команды сборки используют `--locked`.

```bash
rustup toolchain install 1.100.1 --profile minimal --component rustfmt,clippy
export RUSTUP_TOOLCHAIN=1.100.1
```

Для проверки всех модулей Rust выполните следующие команды.

```bash
cargo fmt --all -- --check
cargo test --locked --workspace --all-features
cargo clippy --locked --workspace --all-targets --all-features -- -D warnings
```

## Android

Установите JDK 17, Android SDK Platform 36, Build Tools, Platform Tools и NDK через SDK Manager в Android Studio. Версия NDK в [конфигурации приложения](../android/app/build.gradle.kts) — `29.0.14206865`. Для Gradle используйте обёртку `android/gradlew` из репозитория.

Приложение поддерживает Android 8.0 и новее (API 26+). Целевой API — 36. APK и AAB собираются для `arm64-v8a`.

### 1. Подготовьте инструменты

Укажите путь к установленному SDK. Если `ANDROID_HOME` уже задан, оставьте его значение.

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/29.0.14206865"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
rustup target add aarch64-linux-android
```

### 2. Соберите нативную библиотеку

**Этот шаг нужен после клонирования проекта и при изменениях в Rust-ядре.** Git игнорирует каталог `jniLibs`, а Gradle не вызывает Cargo автоматически. Без `libsc_ffi.so` приложение не сможет загрузить Rust-ядро.

На Linux x86_64 можно повторить сборку из release workflow. Скрипт берёт версии NDK и минимального Android API из Gradle и вызывает компоновщик из NDK.

```bash
bash .github/scripts/build_arm64.sh
```

Альтернативный вариант для других систем с установленным NDK использует cargo-ndk.

```bash
cargo install cargo-ndk --locked
RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384" \
  cargo ndk -t arm64-v8a \
  -o android/app/src/main/jniLibs \
  build --locked --release -p sc-ffi
```

Параметр компоновщика задаёт выравнивание сегментов ELF для устройств со страницами памяти 16 КБ. Проверьте, что появился файл `android/app/src/main/jniLibs/arm64-v8a/libsc_ffi.so`.

### 3. Обновите Kotlin-код при изменении интерфейса UniFFI

Сгенерированный [sc_ffi.kt](../android/app/src/main/kotlin/uniffi/sc_ffi/sc_ffi.kt) хранится в репозитории. При обычной сборке переходите к шагу 4. Если изменились экспортируемые функции, типы или настройки UniFFI, сначала соберите библиотеку для компьютера и запустите генератор.

```bash
cargo build --locked -p sc-ffi
cargo run --locked -p sc-ffi --all-features --bin uniffi-bindgen -- generate \
  --library target/debug/libsc_ffi.so \
  --language kotlin \
  --config sc-ffi/uniffi.toml \
  --out-dir android/app/src/main/kotlin
```

Включите обновлённый Kotlin-файл в один коммит с изменениями интерфейса.

### 4. Соберите debug APK и запустите проверки

```bash
(
  cd android
  ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest \
    :app:testDebugUnitTest :app:lintDebug
)
```

APK находится в `android/app/build/outputs/apk/debug/app-debug.apk`. Пакет `dev.soundwave.app.debug` можно установить рядом с релизным `dev.soundwave.app`. Для проверки на подключённом устройстве с включённой отладкой по USB выполните следующие команды.

```bash
adb devices
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb install -r android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w dev.soundwave.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

Инструментальные тесты используют отдельное приложение с суффиксом `.debug`. Синхронизацию с реальным аккаунтом и открытие ссылки через меню трека проверяют отдельно.

## Подпись и сборка релиза

Для обновления уже установленного приложения используйте прежний ключ подписи. Новый ключ нужен только для первого выпуска собственной сборки. Если хранилища ещё нет, его можно создать командой ниже. `keytool` запросит пароли интерактивно.

```bash
keytool -genkeypair -v \
  -keystore android/release.keystore \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -alias soundwave
```

Сохраните резервную копию хранилища и пароли в защищённом месте. Создайте локальный файл `android/keystore.properties`, заменив значения в угловых скобках. Относительный путь `storeFile` отсчитывается от каталога `android/`.

```properties
storeFile=release.keystore
storePassword=<пароль хранилища>
keyAlias=soundwave
keyPassword=<пароль ключа>
```

Git игнорирует эти файлы. Не добавляйте их в коммиты и не прикладывайте к релизу. Вместо файла Gradle также принимает переменные окружения `SOUNDWAVE_KEYSTORE_PATH`, `SOUNDWAVE_KEYSTORE_PASSWORD`, `SOUNDWAVE_KEY_ALIAS` и `SOUNDWAVE_KEY_PASSWORD`. Значения из файла имеют приоритет.

```bash
(
  cd android
  ./gradlew :app:assembleRelease :app:bundleRelease
)
```

| Результат | Путь при настроенной подписи |
| --- | --- |
| APK для установки | `android/app/build/outputs/apk/release/app-release.apk` |
| Android App Bundle | `android/app/build/outputs/bundle/release/app-release.aab` |
| Карта имён R8 | `android/app/build/outputs/mapping/release/mapping.txt` |

Без параметров подписи Gradle создаёт неподписанную сборку. Для локальной проверки R8 без релизного ключа можно явно передать `-PallowDebugSigning=true`. Такой APK подписан отладочным ключом и не подходит для обновления официальной версии.

Номер версии и код сборки задаются в [build.gradle.kts](../android/app/build.gradle.kts). Для отдельной сборки их можно переопределить параметрами `-PversionName` и `-PversionCode`. Чтобы встроенное обновление сработало, увеличьте и версию в формате `X.Y.Z`, и целочисленный код сборки.

## GitHub Actions

[CI](../.github/workflows/ci.yml) проверяет Rust, ресурсы RU/EN и наличие описания версии, собирает debug APK и тестовый APK, запускает JVM-тесты и Android Lint. Проверки на устройстве запускаются отдельно.

Для [публикации релиза](../.github/workflows/release.yml) настройте секреты репозитория в **Settings → Secrets and variables → Actions**.

| Секрет | Содержимое |
| --- | --- |
| `SOUNDWAVE_KEYSTORE_BASE64` | Файл хранилища в Base64 без переносов строк |
| `SOUNDWAVE_KEYSTORE_PASSWORD` | Пароль хранилища |
| `SOUNDWAVE_KEY_ALIAS` | Имя ключа |
| `SOUNDWAVE_KEY_PASSWORD` | Пароль ключа |

Перед выпуском поднимите `versionName` и `versionCode` в Gradle. Код должен расти с каждым выпуском, включая превью билды. Добавьте раздел с заголовком вида `## [X.Y.Z](https://github.com/sr9ch/SoundWave/releases/tag/vX.Y.Z)` в [CHANGELOG.md](../CHANGELOG.md). Проверьте текст командой `python3 .github/scripts/release_notes.py vX.Y.Z`, подставив нужную версию.

Публикацию запускает отправка тега `vX.Y.Z` или `vX.Y.Z-preview.N` для превью билда. Workflow проверяет соответствие тега исходникам, запускает проверки Rust и Android, собирает библиотеку из исходников, подписывает APK и AAB. Новая публикация получает текст из соответствующего раздела CHANGELOG. При повторном запуске для того же тега код сборки остаётся прежним.

Фиксация версий Rust и NDK упрощает повторение сборки. Побайтовое совпадение APK пока не проверено. Образ runner, версии Actions и обновления JDK могут меняться.

В стабильном выпуске должны быть файлы `SoundWave-vX.Y.Z.apk`, `SoundWave-vX.Y.Z.aab` и `SHA256SUMS.txt`. Для [постоянной ссылки на скачивание](https://github.com/sr9ch/SoundWave/releases/latest/download/SoundWave.apk) workflow также публикует копию подписанного APK под именем `SoundWave.apk`. Сохраняйте и файл с номером версии: встроенный клиент ищет его в последнем стабильном выпуске и сверяет размер и SHA-256 с полями `size` и `digest` в API GitHub. Перед установкой он также проверяет пакет, версию, код сборки и подпись. Перед выпуском из форка убедитесь, что код сборки больше предыдущего, и настройте адрес репозитория в [GitHubReleases.kt](../android/app/src/main/kotlin/dev/soundwave/app/update/GitHubReleases.kt).
