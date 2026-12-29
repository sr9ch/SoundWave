# Contributing to SoundWave

Пишите по-русски или по-английски. Для ошибки укажите версию приложения, модель телефона, версию Android и шаги для повтора. Секреты и личные данные удалите. [Сборка](docs/BUILD.md) · [Безопасность](SECURITY.md)

English and Russian are both welcome. Search [existing issues](https://github.com/sr9ch/SoundWave/issues) before opening a report. For a feature, describe the task you want to complete and the current obstacle. Follow [SECURITY.md](SECURITY.md) for private reports.

## Local checks

Start a focused branch from `main`. See [the build guide](docs/BUILD.md) for JDK, SDK, NDK, Rust and UniFFI setup. From the project root run the checks relevant to your change.

```bash
bash .github/scripts/check_rust.sh
python3 .github/scripts/check_strings.py
python3 .github/scripts/release_notes.py
(cd android && ./gradlew :app:testDebugUnitTest :app:lintDebug)
```

- **Rust**. Keep the lockfile current and add regression tests with local fixtures. Changes to exported types require regenerating the Kotlin bindings as described in the build guide.
- **Android**. Use resources in both `values` and `values-en`. Check TalkBack labels, narrow screens and long translations. Build the ARM64 library before running on a device.
- **Playback**. For changes to streaming, try pause, seek, track change, network loss and a restricted track. Respect access limits. Only use content you have permission to save.

## Pull requests

Explain the user-visible effect, test results and checks still outstanding. Include [screenshots](docs/screenshots/README.md) for UI changes when possible. Keep private account data, signed links, local configuration, signing material, APKs and compiled libraries out of commits. Maintainers update the version code and [changelog](CHANGELOG.md) for releases.
