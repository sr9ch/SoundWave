# SoundWave 1.1.0 для Linux x86_64

Консольный клиент `sc` ищет музыку в SoundCloud, показывает плейлисты и сохраняет доступные треки. Для поиска вход в аккаунт не нужен.

[Главная страница проекта](../README.md) · [Сборка из исходников](BUILD.md) · [Файлы релиза](https://github.com/sr9ch/SoundWave/releases/tag/v1.1.0)

## Установка

Понадобятся Bash, `curl`, `awk` и GNU coreutils. Команды скачивают клиент и контрольные суммы в отдельный временный каталог. Установка в `~/.local/bin` выполняется только после успешной проверки SHA-256.

```bash
(
  set -eu
  work=$(mktemp -d)
  trap 'rm -rf -- "$work"' EXIT
  cd "$work"
  base=https://github.com/sr9ch/SoundWave/releases/download/v1.1.0
  file=sc-linux-x86_64-v1.1.0
  curl -fL -o "$file" "$base/$file"
  curl -fL -o SHA256SUMS.txt "$base/SHA256SUMS.txt"
  awk -v file="$file" '$2 == file' SHA256SUMS.txt | sha256sum --check -
  install -Dm755 "$file" "$HOME/.local/bin/sc"
)
```

Добавьте каталог в `PATH` текущего терминала и вызовите `sc` без аргументов для просмотра справки.

```bash
export PATH="$HOME/.local/bin:$PATH"
sc
```

## Поиск и плейлисты

```bash
sc search "lofi hip hop"
sc playlists "ambient"
sc related 465546846
sc playlist 123456789
sc userlists "https://soundcloud.com/artist"
```

В результатах поиска первое число обозначает номер строки, второе — ID. Подставьте в `sc related` ID трека, в `sc playlist` — ID плейлиста. Команда `sc userlists` принимает ссылку на профиль или ID пользователя.

Команда `sc stream <ID>` выводит временный адрес аудиопотока. Не публикуйте эту ссылку. Для диагностики идентификатора клиента есть команда `sc id`. Если уже задана переменная `SC_CLIENT_ID`, программа использует её значение.

## Аккаунт

Если у вас есть действующий OAuth-токен своего аккаунта SoundCloud, передайте его через стандартный ввод. Bash скроет ввод и не запишет значение в историю команд.

```bash
(
  read -rsp 'Введите OAuth-токен SoundCloud и нажмите Enter ' token
  printf '\n'
  printf '%s\n' "$token" | env -u SC_OAUTH_TOKEN sc login
)
sc me
sc likes 20
sc mylists 10
sc feed
```

После проверки `sc login` сохраняет сессию в `~/.config/sc/session.json` с правами `0600`. Файл содержит токен в открытом виде. Не публикуйте его и не прикладывайте к отчётам об ошибках.

Если задана переменная `SC_OAUTH_TOKEN`, клиент использует её вместо файла. Для локального выхода удалите файл сессии и выполните `unset SC_OAUTH_TOKEN`. Сессия Android хранится отдельно.

## Загрузка музыки

Подставьте ID трека или полную ссылку на трек либо плейлист. Для плейлиста нужна именно ссылка, поскольку `sc download` трактует любой числовой аргумент как ID трека.

```bash
sc download 465546846
sc download "https://soundcloud.com/artist/track" "$HOME/Music"
sc download "https://soundcloud.com/artist/sets/playlist" "$HOME/Music"
```

По умолчанию файлы попадают в `./downloads`. Для плейлиста клиент создаёт подкаталог с его названием и сообщает, сколько треков сохранено и пропущено. Доступность зависит от прав аккаунта и региона. Скачивайте только музыку, которую вам разрешено сохранять.
