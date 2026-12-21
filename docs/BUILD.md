# Сборка SoundWave

[О проекте](../README.md) · [Команды CLI](CLI.md) · [Проверки на Android](#4-соберите-debug-apk-и-запустите-проверки)

Команды рассчитаны на Linux и Bash. Выполняйте их из корня репозитория. Для сборки только консольного клиента достаточно Rust. Для Android сначала соберите нативные библиотеки, затем APK.

## Структура проекта

| Каталог | Назначение |
| --- | --- |
| [sc-core](../sc-core/) | Rust-ядро для работы с каталогом, сессиями, аудиопотоками и загрузками |
| [sc-cli](../sc-cli/) | Консольный клиент `sc` |
| [sc-ffi](../sc-ffi/) | Библиотека `libsc_ffi.so` и генератор Kotlin-кода UniFFI |
| [android](../android/) | Приложение на Jetpack Compose, плеер Media3 и загрузка нативной библиотеки через JNA |
| [assets](../assets/) | Исходники логотипа |

## Rust и CLI

Установите стабильную версию Rust через [rustup](https://rustup.rs/). В репозитории есть `Cargo.lock`, поэтому команды сборки используют `--locked`.

```bash
rustup toolchain install stable
rustup component add rustfmt clippy
cargo build --locked --release -p sc-cli
```

Готовый клиент находится в `target/release/sc`. Примеры поиска и скачивания приведены в [руководстве по CLI](CLI.md).

Для проверки всех модулей Rust выполните следующие команды.

```bash
cargo fmt --all -- --check
cargo test --locked --workspace --all-features
cargo clippy --locked --workspace --all-targets --all-features -- -D warnings
```

## Android

Установите JDK 17, Android SDK Platform 36, Build Tools, Platform Tools и NDK через SDK Manager в Android Studio. Версия NDK в [конфигурации приложения](../android/app/build.gradle.kts) — `29.0.14206865`. Для Gradle используйте обёртку `android/gradlew` из репозитория.

Приложение поддерживает Android 8.0 и новее (API 26+). Целевой API — 36. APK включает две архитектуры — `arm64-v8a` и `x86_64`.

### 1. Подготовьте инструменты

Укажите путь к установленному SDK. Если `ANDROID_HOME` уже задан, оставьте его значение.

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/29.0.14206865"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
rustup target add aarch64-linux-android x86_64-linux-android
cargo install cargo-ndk --locked
```

### 2. Соберите нативные библиотеки

**Этот шаг нужен после клонирования проекта и при изменениях в Rust-ядре.** Git игнорирует каталог `jniLibs`, а Gradle не вызывает Cargo автоматически. Без этих файлов APK может собраться, но клиент не сможет загрузить Rust-ядро.

```bash
RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384" \
  cargo ndk -t arm64-v8a -t x86_64 \
  -o android/app/src/main/jniLibs \
  build --locked --release -p sc-ffi
```

Параметр компоновщика задаёт выравнивание сегментов ELF для устройств со страницами памяти 16 КБ. Проверьте, что в `android/app/src/main/jniLibs/` появились файлы `arm64-v8a/libsc_ffi.so` и `x86_64/libsc_ffi.so`.

### 3. Обновите Kotlin-код при изменении интерфейса UniFFI

Сгенерированный [sc_ffi.kt](../android/app/src/main/kotlin/uniffi/sc_ffi/sc_ffi.kt) хранится в репозитории. При обычной сборке переходите к шагу 4. Если изменились экспортируемые функции, типы или настройки UniFFI, сначала соберите библиотеку для компьютера и запустите генератор.

```bash
cargo build --locked -p sc-ffi
cargo run --locked -p sc-ffi --features cli --bin uniffi-bindgen -- generate \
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

Инструментальные тесты используют отдельное приложение с суффиксом `.debug`. Проверки синхронизации с реальным аккаунтом и перехода в SoundCloud выполняются отдельно.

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

Для сборки варианта с автоматическим возвратом из SoundCloud запустите `./gradlew :app:assembleRelease -PsoundwaveAutoReturn=true` из каталога `android`. Сохраните обычный APK перед повторной сборкой, так как выходной путь совпадает. Только отдельный вариант объявляет разрешение `SYSTEM_ALERT_WINDOW`.

## GitHub Actions

[CI](../.github/workflows/ci.yml) проверяет Rust, собирает debug APK и тестовый APK, запускает JVM-тесты и Android Lint. Проверки на устройстве запускаются отдельно.

Для [публикации релиза](../.github/workflows/release.yml) настройте секреты репозитория в **Settings → Secrets and variables → Actions**.

| Секрет | Содержимое |
| --- | --- |
| `SOUNDWAVE_KEYSTORE_BASE64` | Файл хранилища в Base64 без переносов строк |
| `SOUNDWAVE_KEYSTORE_PASSWORD` | Пароль хранилища |
| `SOUNDWAVE_KEY_ALIAS` | Имя ключа |
| `SOUNDWAVE_KEY_PASSWORD` | Пароль ключа |

Публикацию запускает отправка нового тега `vX.Y.Z`. Workflow берёт имя версии из тега без `v`, задаёт код сборки по формуле `GITHUB_RUN_NUMBER + 1`, собирает CLI и нативные библиотеки, проверяет Android-код и подписывает APK и AAB. Теги с суффиксом вида `-rc.1` создают предварительные выпуски.

В стабильном выпуске должны быть файлы `SoundWave-vX.Y.Z.apk`, `SoundWave-vX.Y.Z-auto-return.apk`, `SoundWave-vX.Y.Z.aab`, `sc-linux-x86_64-vX.Y.Z` и `SHA256SUMS.txt`. Сохраняйте точное имя APK. Встроенный клиент ищет его в последнем стабильном выпуске и сверяет размер и SHA-256 с полями `size` и `digest` в API GitHub. Перед установкой он также проверяет пакет, версию, код сборки и подпись. Перед выпуском из форка убедитесь, что код сборки больше предыдущего, и настройте адрес репозитория в [GitHubReleases.kt](../android/app/src/main/kotlin/dev/soundwave/app/update/GitHubReleases.kt).
