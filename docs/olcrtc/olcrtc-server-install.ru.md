# Установка серверной части OlcRTC (v2rayPLC) на Linux

[English](olcrtc-server-install.md) / **Русский**

Это подробное руководство по установке серверной части OlcRTC из форка
v2rayPLC на Linux VPS. Сервер принимает клиентов с транспортом `olcrtc` и
выпускает их трафик в интернет.

Сервер и клиент - одна и та же программа на Go. Отличается только `mode:`:
`srv` для сервера, `cnc` для клиента. Исходники сервера лежат в
[`server-olcrtc/`](../../server-olcrtc) этого репозитория. Это дерево upstream
olcrtc с локальными изменениями форка, которые перечислены в
[`VENDORED.md`](../../server-olcrtc/VENDORED.md) и кратко описаны в разделе 10.

APK в релизах GitHub - это файлы Android-клиента. Готового Linux-бинарника
сервера в релизах нет; соберите его из исходников командами ниже. Для сборки
сервера не нужны Android SDK, NDK и git-сабмодули.

Примеры команд рассчитаны на Debian/Ubuntu (`apt-get`, `ufw`) и systemd. В
Fedora/RHEL замените пакетные команды на `dnf`, а при необходимости поправьте
путь к nologin в команде `useradd`. Шаги с бинарником и systemd одинаковы.

## 1. Как это работает

```text
клиент v2rayPLC / отдельный olcrtc
              |
              v
       сервис звонков WebRTC (Telemost, Jitsi, WB Stream)
              |
              v
       сервер olcrtc (mode: srv)  --->  Интернет
```

- Клиент входит в комнату звонка в режиме `mode: cnc`. Сервер входит в ту же
  комнату в режиме `mode: srv`. SFU сервиса звонков пересылает медиа между
  ними.
- OlcRTC несёт зашифрованный туннель внутри этого медиа. Ни одна из сторон не
  принимает прямые TCP-подключения от другой стороны на входящий порт.
- Сервер выпускает трафик в интернет с VPS (или через необязательный SOCKS5-
  прокси в `socks.proxy_*`). Локальный SOCKS-порт клиента существует только в
  режиме `mode: cnc`.
- На обеих сторонах должны совпадать `auth.provider`, `room.id`, ключ `crypto`
  и `net.transport`. С другим ключом не пройдёт шифрованный handshake; с другой
  комнатой стороны просто не встретятся.
- Домен, TLS-сертификат, reverse proxy и входящий порт не нужны. Нужен
  исходящий доступ WebRTC к сервису звонков.

## 2. Требования

| Компонент | Что нужно |
|-----------|-----------|
| Linux-хост | 64-битный VPS x86_64 или arm64 с systemd и доступом sudo/root, примерно 1 vCPU / 512 МБ RAM. На 30 fps туннель нетребователен к CPU; для сборки с Go оставьте около 1 ГБ свободного места. |
| Сеть | Исходящие TCP и UDP к сервису звонков и его TURN/STUN-серверам, плюс DNS. Публичный IP желателен, но с STUN/TURN может работать и NAT. Постоянный входящий порт не нужен. |
| Go | Go 1.26.3 или новее, если собираете на VPS (точная нижняя граница задана директивой `go` в [`go.mod`](../../server-olcrtc/go.mod)). В примере ниже 1.26.5. Для кросс-компиляции на другой машине тоже нужен Go 1.26.3+. |
| Аккаунт и комната | Комната в Telemost, Jitsi или WB Stream. Отдельный аккаунт OlcRTC не требуется. |
| Общий секрет | 32 случайных байта в виде 64 hex-символов. Одно и то же значение нужно серверу и каждому клиенту. |
| Клиент | Android-приложение v2rayPLC с `plugin-olcrtc` либо отдельный клиент `olcrtc`, собранный из этих же исходников. |

Выбор провайдера и транспорта:

| Провайдер | `auth.provider` | `net.transport` | `room.id` |
|-----------|-----------------|-----------------|-----------|
| Telemost | `telemost` | `vp8channel` | ID комнаты из ссылки приглашения. Для `https://telemost.yandex.ru/j/1234567890` укажите `1234567890`, а не всю ссылку. |
| Jitsi | `jitsi` | `datachannel` | URL или имя комнаты, например `https://meet.jit.si/olcrtc-example`. Подойдёт и self-hosted Jitsi, доступный с VPS. |
| WB Stream | `wbstream` | `vp8channel` | ID комнаты, созданной на `https://stream.wb.ru`. |

Для Telemost используйте `vp8channel`: сервис больше надёжно не передаёт
DataChannel. Для DataChannel в WB Stream нужен токен аккаунта/модератора; в
гостевом режиме работает `vp8channel`. Основной пример в этом руководстве -
Telemost + `vp8channel`, потому что именно эта пара используется в
многокомнатных профилях v2rayPLC.

## 3. Подготовка Linux-хоста

Выполняйте команды от пользователя с sudo. Они ставят инструменты, нужные для
загрузки, сборки и защиты сервера.

```bash
sudo apt-get update
sudo apt-get install -y ca-certificates curl git openssl
```

Создайте отдельного системного пользователя для сервиса. Ему не нужен shell, и
он не работает от root. Команду можно повторить: если пользователь уже есть,
первая часть завершится успешно, а `useradd` не выполнится.

```bash
id olcrtc >/dev/null 2>&1 || \
  sudo useradd --system --user-group \
    --home-dir /var/lib/olcrtc --create-home \
    --shell /usr/sbin/nologin olcrtc
```

Создайте каталог конфигурации, доступный только root и группе `olcrtc`, а также
домашний/рабочий каталог сервиса:

```bash
sudo install -d -o root -g olcrtc -m 0750 /etc/olcrtc
sudo install -d -o olcrtc -g olcrtc -m 0750 /var/lib/olcrtc
```

Проверьте учётную запись:

```bash
getent passwd olcrtc
getent group olcrtc
```

## 4. Сборка и установка бинарника

### 4.1 Сборка на VPS

Сначала проверьте, установлен ли Go:

```bash
go version
```

Если версия Go 1.26.3 или новее, установку Go можно пропустить. Иначе поставьте
официальный инструментарий. На arm64 VPS замените `linux-amd64` на
`linux-arm64` (`uname -m` печатает там `aarch64`). Версию из примера можно
заменить более новым релизом 1.26.x с <https://go.dev/dl/>.

```bash
cd /tmp
GO_VERSION=1.26.5
curl -fsSLO "https://go.dev/dl/go${GO_VERSION}.linux-amd64.tar.gz"
sudo rm -rf /usr/local/go
sudo tar -C /usr/local -xzf "go${GO_VERSION}.linux-amd64.tar.gz"
printf 'export PATH=/usr/local/go/bin:$PATH\n' | \
  sudo tee /etc/profile.d/go.sh >/dev/null
export PATH=/usr/local/go/bin:$PATH
go version
```

Клонируйте форк и соберите только команду сервера. `CGO_ENABLED=0` даёт
статический бинарник, как и в собственной кросс-сборке проекта; сервер не
использует cgo.

```bash
cd ~
git clone --depth 1 https://github.com/tyrty78/v2rayPLC.git
cd v2rayPLC/server-olcrtc
go mod download
CGO_ENABLED=0 go build -trimpath -ldflags '-s -w' \
  -o /tmp/olcrtc ./cmd/olcrtc
sudo install -o root -g root -m 0755 /tmp/olcrtc /usr/local/bin/olcrtc
ls -l /usr/local/bin/olcrtc
```

Если репозиторий уже клонирован, пропустите `git clone` и перейдите в
существующий `v2rayPLC/server-olcrtc`. Первая сборка может занять несколько
минут: Go скачивает модули.

Чтобы узнать, из какого коммита собрана эта копия, запомните текущий коммит:

```bash
git -C ~/v2rayPLC rev-parse --short HEAD
```

Команда печатает коммит, из которого собран бинарник.

### 4.2 Или кросс-компиляция на другой машине

Сервер можно собрать на Windows, macOS или другом Linux-хосте и скопировать
на VPS. В Windows используйте WSL или Git Bash, чтобы кавычки в командах были
такими же, как ниже.

```bash
cd v2rayPLC/server-olcrtc
CGO_ENABLED=0 GOOS=linux GOARCH=amd64 \
  go build -trimpath -ldflags '-s -w' -o olcrtc-linux-amd64 ./cmd/olcrtc

scp olcrtc-linux-amd64 root@SERVER_IP:/tmp/olcrtc
ssh root@SERVER_IP 'install -o root -g root -m 0755 /tmp/olcrtc /usr/local/bin/olcrtc'
```

Для arm64 VPS используйте `GOARCH=arm64` и соответствующий суффикс файла.
Пользователя `olcrtc` и каталог `/etc/olcrtc` на VPS создайте по разделу 3.

## 5. Общий ключ и конфигурация сервера

### 5.1 Общий ключ

Сгенерируйте на сервере один 64-символьный hex-ключ. Не используйте пароль от
другого сервиса или старый ключ.

```bash
sudo sh -c 'umask 027; openssl rand -hex 32 > /etc/olcrtc/olcrtc.key'
sudo chown root:olcrtc /etc/olcrtc/olcrtc.key
sudo chmod 0640 /etc/olcrtc/olcrtc.key
sudo awk '{print length($0)}' /etc/olcrtc/olcrtc.key
```

Последняя команда должна вывести `64`. В конце файла есть перевод строки;
программа его обрезает, поэтому значение всё ещё 64 hex-символа. Скопируйте
ровно это значение в каждый клиентский профиль по защищённому каналу. Любой,
кто знает ID комнаты и этот ключ, сможет пользоваться туннелем.

### 5.2 Конфигурация сервера для Telemost + vp8channel

Создайте `/etc/olcrtc/server.yaml`:

```bash
sudo tee /etc/olcrtc/server.yaml >/dev/null <<'YAML'
mode: srv

auth:
  provider: telemost

room:
  id: "1234567890"

crypto:
  # Путь относительно этого YAML-файла: /etc/olcrtc/olcrtc.key
  key_file: "olcrtc.key"

net:
  transport: vp8channel
  dns: "9.9.9.9:53"

# Необязательно: выпускать исходящий трафик сервера через SOCKS5-прокси.
# socks:
#   proxy_addr: "127.0.0.1"
#   proxy_port: 1080
#   proxy_user: "user"
#   proxy_pass: "password"

vp8:
  fps: 30
  batch_size: 64
  max_frame_size: 4096     # предел сэмплов, отправляемых сервером (сервер -> клиент)
  kcp_window: 0            # 0 = окно выводится из fps * max_frame_size

debug: false
YAML
```

Затем замените placeholder ID комнаты на ID из вашей ссылки на встречу Telemost:

```bash
sudoedit /etc/olcrtc/server.yaml
```

Для Telemost `room.id` - это только ID. Не вставляйте туда полный URL
`https://telemost.yandex.ru/j/...`. У любого клиента этого сервера должны быть
те же провайдер, ID комнаты, ключ и транспорт.

Вместо `key_file` можно указать ключ прямо в YAML. Эти два способа
взаимоисключающие:

```yaml
crypto:
  key: "ВСТАВЬТЕ_64_HEX_СИМВОЛА"
```

### 5.3 Конфигурация для Jitsi

Для Jitsi поле комнаты - это полный URL комнаты. Для `datachannel` секция `vp8`
не нужна:

```bash
sudo tee /etc/olcrtc/server.yaml >/dev/null <<'YAML'
mode: srv

auth:
  provider: jitsi

room:
  id: "https://meet.jit.si/olcrtc-example"

crypto:
  key_file: "olcrtc.key"

net:
  transport: datachannel
  dns: "9.9.9.9:53"

debug: false
YAML
```

Для WB Stream укажите `auth.provider: wbstream`, `net.transport: vp8channel` и
ID комнаты с `https://stream.wb.ru`. Чтобы попробовать `datachannel` с
WB Stream, нужен токен аккаунта/модератора в `auth.token` на обеих сторонах; в
обычном гостевом режиме он не работает.

Готовые конфигурации для всех сочетаний провайдера и транспорта лежат в
[`server-olcrtc/docs/examples/server/`](../../server-olcrtc/docs/examples/server/).

### 5.4 Права на файлы

Сервис работает от пользователя `olcrtc`, а не от root. Он должен читать
конфигурацию и ключ, а остальные локальные пользователи - нет.

```bash
sudo chown root:olcrtc /etc/olcrtc/server.yaml
sudo chmod 0640 /etc/olcrtc/server.yaml
sudo -u olcrtc test -r /etc/olcrtc/server.yaml && echo 'server.yaml is readable'
sudo -u olcrtc test -r /etc/olcrtc/olcrtc.key && echo 'olcrtc.key is readable'
```

Не используйте для этих файлов `chmod 600 root:root`, если сервис работает от
`olcrtc`: он не сможет их прочитать.

YAML-парсер строгий. Опечатка в имени ключа или поле, которое этот форк не
поддерживает, приводят к ошибке разбора при старте, а не игнорируются молча.
Используйте только имена полей из этого руководства.

## 6. Создание и запуск systemd-сервиса

Создайте `/etc/systemd/system/olcrtc.service`:

```bash
sudo tee /etc/systemd/system/olcrtc.service >/dev/null <<'UNIT'
[Unit]
Description=v2rayPLC OlcRTC server
Wants=network-online.target
After=network-online.target

[Service]
Type=simple
User=olcrtc
Group=olcrtc
WorkingDirectory=/var/lib/olcrtc
ExecStart=/usr/local/bin/olcrtc /etc/olcrtc/server.yaml
Restart=always
RestartSec=5
LimitNOFILE=1048576
StateDirectory=olcrtc
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=full
ProtectHome=true

[Install]
WantedBy=multi-user.target
UNIT
```

Загрузите юнит и запустите сервис:

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now olcrtc
systemctl status olcrtc --no-pager
```

Проверьте, что сервис активен, и посмотрите лог запуска:

```bash
systemctl is-active olcrtc
systemctl is-enabled olcrtc
sudo journalctl -u olcrtc -n 100 --no-pager
```

`Restart=always` намеренный: сервис звонков может выкинуть участника, и сервер
должен сам вернуться в комнату. Если сервис не работает, в журнале будет
ошибка конфигурации или прав.

После подключения клиента главные признаки успеха - строки вида:

```text
server: peer control session created peerID=...
peer session <id> opened (peer=... device=...)
peer connected: device=... session=...
traffic: session=... addr=host:443 in=... out=...
```

Отфильтровать их:

```bash
sudo journalctl -u olcrtc -n 500 --no-pager | \
  grep -E 'peer session|peer control session|peer connected|traffic:'
```

`peer connected` означает, что handshake завершился. Строки `traffic:` означают,
что байты реально идут. Строка `traffic:` не появится, пока клиент ничего не
отправляет через туннель.

Живой лог:

```bash
sudo journalctl -u olcrtc -f
```

## 7. Сеть и фаервол

Для сервера не нужно открывать постоянный входящий порт. Не открывайте на
сервере SOCKS-порт: `socks.host` и `socks.port` относятся только к режиму
клиента. Сервер OlcRTC подключается к сервису звонков исходящими
WebRTC-соединениями, а SFU пересылает ему медиа.

Разрешите исходящий трафик. Как минимум серверу нужны:

- DNS до резолвера из `net.dns` (UDP/TCP 53 или порт, указанный у резолвера);
- TCP 443 и UDP 443 для сигнализации сервиса звонков, WebRTC и TURN fallback;
- HTTPS/WebRTC доступ к провайдеру и его STUN/TURN-серверам. Если провайдер
  использует другие UDP-порты, разрешите исходящий UDP тоже.

Самая простая рабочая политика: "разрешить весь исходящий трафик, запретить
входящий, кроме SSH для администрирования". В UFW сначала проверьте текущее
состояние. Если UFW ещё не включён и вы управляете хостом по SSH, разрешите SSH
до включения. Если UFW ещё не установлен и вы хотите его использовать,
поставьте его заранее командой `sudo apt-get install -y ufw`.

```bash
sudo ufw status verbose
sudo ufw allow OpenSSH
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw enable
sudo ufw status verbose
```

Если перед VPS стоит облачный фаервол или security group, он тоже должен
разрешать исходящий трафик. Входящие правила HTTP, TCP или UDP для OlcRTC не
нужны.

Проверьте, что имя провайдера разрешается с VPS:

```bash
getent hosts telemost.yandex.ru
```

Для Jitsi замените хост на инстанс Jitsi из `room.id`. Если DNS не работает,
сначала исправьте резолвер или исходящее правило DNS.

## 8. Подключение клиента и проверка сервера

### 8.1 Android-приложение v2rayPLC

1. Установите APK приложения v2rayPLC и `plugin-olcrtc` под ABI устройства.
2. Создайте профиль OLCRTC. Заполните поля редактора:
   - **Провайдер (carrier):** `Telemost`
   - **Транспорт:** `vp8channel`
   - **ID / URL комнаты (через запятую):** `1234567890`
   - **Ключ шифрования (64 hex):** 64 символа из `/etc/olcrtc/olcrtc.key`
   - **DNS-сервер (host:port):** `9.9.9.9:53`
   - **VP8 FPS:** `30`
   - **Размер пакета VP8:** `64`
3. Сохраните профиль и подключитесь. Приложение запросит создание VPN;
   подтвердите.
4. Дайте время на первое подключение. Telemost может тратить 30-75 секунд от
   входа сервера в комнату до пересылки первого полезного медиа. Не
   перезапускайте сервис в цикле в это время.

Смотрите журнал сервера, как в разделе 6. Как только приложение начнёт
передавать трафик, появятся строки `peer connected` и `traffic:`.

### 8.2 Проверка отдельным клиентом

Эта же программа на Go может работать клиентом на любой машине. Это удобно,
чтобы проверить выход сервера независимо от Android-приложения. Соберите для
этой машины бинарник из того же модуля `server-olcrtc`, скопируйте общий ключ
в клиентский файл с тем же содержимым и создайте рядом клиентский конфиг:

```yaml
mode: cnc

auth:
  provider: telemost

room:
  id: "1234567890"

crypto:
  key_file: "olcrtc.key"

net:
  transport: vp8channel
  dns: "9.9.9.9:53"

socks:
  host: "127.0.0.1"
  port: 8808

vp8:
  fps: 30
  batch_size: 64
  max_frame_size: 4096

debug: false
```

Запустите клиент и проверьте его SOCKS5-слушатель:

```bash
./olcrtc client.yaml
```

В другом терминале:

```bash
curl --socks5-hostname 127.0.0.1:8808 https://ifconfig.me/ip
```

Если на сервере не настроен исходящий прокси, вернувшийся адрес должен быть
публичным IP-адресом выхода VPS. Если на сервере задан `socks.proxy_*`, это
будет IP выхода прокси. Android-приложение и `curl` создают трафик только
тогда, когда вы пользуетесь туннелем, поэтому у простаивающего клиента может
быть `peer connected` без строк `traffic:`.

По возможности проверяйте с другой машины: клиент, запущенный на самом VPS,
тоже покажет адрес VPS при выходе, но это не докажет работу удалённого пути.

Сейчас Android-приложение v2rayPLC не показывает в редакторе профиля поля
`vp8.max_frame_size` и `vp8.kcp_window`; оно передаёт только FPS и размер
пакета. Значение `max_frame_size` на сервере управляет направлением
сервер -> клиент. Перед настройкой этих параметров прочитайте раздел 10.

## 9. Несколько комнат

Один процесс сервера обслуживает одну комнату. Чтобы поднять четыре комнаты
Telemost, запустите по одному процессу `olcrtc` на комнату, у каждого свой
YAML-файл и один и тот же ключ. Для дополнительных комнат используйте шаблон
systemd; основной `olcrtc.service` продолжает обслуживать комнату 1 из
`server.yaml`.

Создайте шаблон юнита:

```bash
sudo tee /etc/systemd/system/olcrtc@.service >/dev/null <<'UNIT'
[Unit]
Description=v2rayPLC OlcRTC server (room %i)
Wants=network-online.target
After=network-online.target

[Service]
Type=simple
User=olcrtc
Group=olcrtc
WorkingDirectory=/var/lib/olcrtc
ExecStart=/usr/local/bin/olcrtc /etc/olcrtc/%i.yaml
Restart=always
RestartSec=5
LimitNOFILE=1048576
StateDirectory=olcrtc
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=full
ProtectHome=true

[Install]
WantedBy=multi-user.target
UNIT
```

Создайте ещё три конфига копированием первого. Имя экземпляра - это имя файла
без расширения: `olcrtc@room2` читает `/etc/olcrtc/room2.yaml`.

```bash
sudo systemctl daemon-reload
sudo install -o root -g olcrtc -m 0640 /etc/olcrtc/server.yaml /etc/olcrtc/room2.yaml
sudo install -o root -g olcrtc -m 0640 /etc/olcrtc/server.yaml /etc/olcrtc/room3.yaml
sudo install -o root -g olcrtc -m 0640 /etc/olcrtc/server.yaml /etc/olcrtc/room4.yaml
sudoedit /etc/olcrtc/room2.yaml
sudoedit /etc/olcrtc/room3.yaml
sudoedit /etc/olcrtc/room4.yaml
```

В каждом файле замените `room.id` на ID этой комнаты. Провайдера, транспорт и
`key_file` оставьте без изменений, чтобы все комнаты использовали один ключ.
Затем запустите три дополнительных экземпляра и проверьте, что работают четыре
сервера:

```bash
sudo systemctl enable --now olcrtc@room2 olcrtc@room3 olcrtc@room4
systemctl list-units 'olcrtc*' --type=service --all --no-pager
pgrep -a olcrtc
```

Логи у каждого экземпляра свои:

```bash
sudo journalctl -u olcrtc@room2 -f
```

В Android-приложении v2rayPLC введите четыре ID комнат в один профиль OLCRTC
через запятую в поле комнаты:

```text
1111111111, 2222222222, 3333333333, 4444444444
```

Ключ для всех четырёх один. Приложение запускает по процессу клиента на
комнату и балансирует потоки между ними. Для отдельных клиентов запускайте по
одному клиентскому конфигу на комнату с разными `socks.port`; запуск этих
процессов с паузой 3-5 секунд уменьшает гонку при одновременном прогреве
handshake.

Никогда не включайте два процесса сервера для одной комнаты с одним и тем же
конфигом: два участника, публикующие один трек в одной комнате, делают
handshake клиента нестабильным. Основной `olcrtc.service` уже использует
`server.yaml`; не включайте дополнительно `olcrtc@server` и не запускайте
вторую копию этого файла.

Несколько клиентов могут работать в одной комнате через один процесс сервера:
у каждого клиента своя сессия. Дополнительные процессы на другие комнаты нужны
для дополнительных треков и суммарной пропускной способности, а не для
отдельного процесса на каждого клиента.

## 10. Особенности серверного бинарника форка и настройка

Дерево `server-olcrtc` здесь - не стоковый upstream olcrtc. Его локальные
изменения перечислены в [`VENDORED.md`](../../server-olcrtc/VENDORED.md):

- **Увеличенные окна холодного старта.** Для `vp8channel` окно handshake
  клиента - 180 секунд, а таймаут liveness контрольного потока поднимается до
  120 секунд, если настроенный таймаут не больше значения по умолчанию (15
  секунд). Бюджет handshake peer на сервере - 16 x 15 = 240 секунд. Это
  покрывает прогрев SFU Telemost в 30-75 секунд. Обычный транспорт вроде
  DataChannel сохраняет liveness-таймаут 15 секунд; его окно handshake - 120
  секунд.
- **Настраиваемые лимиты сэмпла и KCP для VP8.** `vp8.max_frame_size` задаёт
  максимальный сэмпл, который отправляет сторона (1442..32768 байт, по
  умолчанию 2048). `vp8.kcp_window` переопределяет окно отправки массового KCP
  в сегментах (32..4096 или `0`, чтобы вывести его из
  `fps * max_frame_size`). С прежним фиксированным окном 4096 сегментов KCP
  переотправлял данные, ещё стоящие в очереди на отправку, и тот же поток
  2048/30 давал около 2 КБ/с вместо примерно 23 КБ/с.
- **Встроенные словари имён.** Если `data:` указывает на существующий каталог
  без необязательных файлов `names`/`surnames`, сервер оставляет встроенные
  словари и не падает при запуске.

Измерения на Telemost для одного туннеля:

| `vp8.max_frame_size` | `vp8.fps` | Пропускная способность сервер -> клиент |
|:---:|:---:|:---:|
| 2048 | 30 | около 23 КБ/с |
| 4096 | 30 | около 52 КБ/с |
| 8192 и выше | 30 | медиапуть встаёт; туннель непригоден |

Рекомендуемые настройки сервера, уже использованные в разделе 5.2:

```yaml
vp8:
  fps: 30
  batch_size: 64
  max_frame_size: 4096
  kcp_window: 0
```

Оставляйте `kcp_window: 0`, если только не тестируете путь с совсем другим RTT.
Поднимайте `max_frame_size` выше 4096 только для экспериментов: SFU
отбрасывает сэмплы больше примерно 5 КБ целиком. Это лимит отправителя, а не
значение, которое обязано совпадать у двух сторон. В профиле Android-приложения
v2rayPLC сейчас есть только FPS и размер пакета, поэтому на телефоне
направление upload использует клиентские значения по умолчанию. Если нужно
задать `max_frame_size` и на стороне клиента, используйте отдельный клиентский
конфиг из раздела 8.2.

Бюджет SFU считается на трек и на участника. Два сервера в двух комнатах с
одним клиентом на комнату дали одновременно 21.7 и 22.2 КБ/с (всего 43.9 КБ/с)
против 23 КБ/с у одного туннеля. Поэтому параллельные потоки выигрывают от
нескольких комнат, а одно TCP-соединение остаётся близко к потолку своего
туннеля. Именно клиентская балансировка по списку комнат через запятую
превращает отдельные серверные процессы в один профиль.

Обычно блок `liveness:` в YAML сервера не нужен. Если вы всё же задаёте
`liveness.timeout`, описанное выше поведение форка сохраняется: значение не
больше 15 секунд для `vp8channel` поднимается до 120 секунд, а большее
значение используется как указано. В продакшене оставляйте `debug: false` и
включайте его только на время сбора диагностики.

## 11. Обновление и откат

Держите рабочую копию репозитория на VPS, тогда обновление - это `git pull` и
пересборка. Перед заменой сохраните текущий бинарник.

```bash
cd ~/v2rayPLC
git pull --ff-only
cd server-olcrtc
go version                         # должна удовлетворять директиве go в go.mod
CGO_ENABLED=0 go build -trimpath -ldflags '-s -w' \
  -o /tmp/olcrtc.new ./cmd/olcrtc

sudo cp -a /usr/local/bin/olcrtc /usr/local/bin/olcrtc.prev
sudo install -o root -g root -m 0755 /tmp/olcrtc.new /usr/local/bin/olcrtc.new
sudo mv /usr/local/bin/olcrtc.new /usr/local/bin/olcrtc
sudo systemctl restart olcrtc
```

Если вы включали дополнительные экземпляры по шаблону, перезапустите и их:

```bash
sudo systemctl restart olcrtc@room2 olcrtc@room3 olcrtc@room4
```

Затем снова проверьте юниты и логи:

```bash
systemctl is-active olcrtc
sudo journalctl -u olcrtc -n 100 --no-pager
```

Обновление не трогает конфигурационные файлы. Если новый релиз меняет схему
конфигурации или минимальную версию Go, прочитайте release notes репозитория
перед перезапуском.

Откат только бинарника:

```bash
sudo install -o root -g root -m 0755 /usr/local/bin/olcrtc.prev /usr/local/bin/olcrtc
sudo systemctl restart olcrtc
```

Если используете `olcrtc@roomN`, перезапустите и их. Поскольку
`server-olcrtc` собирается из этого же репозитория, бинарник для отката - это
просто ранее собранная копия из более старого коммита.

## 12. Диагностика

Начните с двух самых полезных команд:

```bash
sudo systemctl status olcrtc --no-pager -l
sudo journalctl -u olcrtc -n 200 --no-pager
```

| Симптом | Вероятная причина | Проверка или исправление |
|---------|-------------------|--------------------------|
| Сервис падает при старте | Ошибка разбора конфига, валидации или прав | Прочитайте строку в журнале. `config file not found` означает неверный путь в `ExecStart`. Ошибка `parse config` указывает на плохое поле YAML. |
| `permission denied` при открытии конфига или ключа | Файл или каталог недоступен пользователю `olcrtc` | Файлы должны быть `root:olcrtc` с режимом `0640`; `/etc/olcrtc` - `root:olcrtc` с режимом `0750`. Проверьте `sudo -u olcrtc test -r ...`. |
| `field ... not found` или `cannot unmarshal` | Опечатка или неподдерживаемый ключ YAML | Парсер строгий. Сверьте файл с разделом 5; не придумывайте поля. |
| `crypto.key and crypto.key_file cannot both be set` | Указаны оба способа ключа | Оставьте ровно один. Удалите строку `key:` или строку `key_file:`. |
| `crypto key file is empty` или invalid key | Пустой/неверный файл или ключ не 64 hex-символа | Перегенерируйте `openssl rand -hex 32`; проверьте длину через `awk`, как в разделе 5.1. |
| Сервис активен, но логов peer нет | Клиент использует другой провайдер, комнату, ключ или транспорт; либо ещё не подключился | Сопоставьте все четыре значения. Проверьте ошибку подключения клиента, затем журнал сервера. |
| Клиент пишет `handshake: timeout` | Идёт прогрев Telemost или два экземпляра сервера делят одну комнату | Подождите 30-75 секунд при первом входе. Убедитесь, что комнату обслуживает только один процесс/конфиг сервера; остановите лишний `olcrtc.service` или `olcrtc@...`. |
| Есть `peer connected`, но нет `traffic:` | Клиент подключён, но простаивает, либо его приложения не идут через туннель | Откройте страницу или выполните `curl`-тест из раздела 8.2 на клиенте. `traffic:` появляется только при движении байтов. |
| Низкая скорость | Потолок трека у SFU или неэффективные настройки vp8 | Используйте раздел 10: `max_frame_size: 4096`, `fps: 30`, `kcp_window: 0`. Несколько комнат помогают параллельным потокам; один TCP-поток ограничен своим треком. |
| Ошибки разрешения адресов назначения | `net.dns` недоступен с VPS | Попробуйте доступный резолвер, например `9.9.9.9:53` или `1.1.1.1:53`; разрешите исходящий DNS. |
| Через некоторое время сессия переподключается | Сервис звонков исключил участника или пропал сетевой путь | Для WebRTC-звонка это ожидаемо; `Restart=always` и короткий `RestartSec` возвращают сервис в работу. При постоянных переподключениях нужны логи провайдера/сети. |

Для запуска в переднем плане с прямым выводом логов сначала остановите сервис,
чтобы в комнате был только один процесс, затем запустите команду от
пользователя сервиса:

```bash
sudo systemctl stop olcrtc
sudo -u olcrtc /usr/local/bin/olcrtc /etc/olcrtc/server.yaml
```

Нажмите Ctrl+C, затем верните юнит:

```bash
sudo systemctl start olcrtc
```

Для более подробной диагностики установите `debug: true` в
`/etc/olcrtc/server.yaml`, перезапустите юнит, соберите журнал и после этого
верните `false`.

Проверьте наличие дублирующихся процессов:

```bash
pgrep -a olcrtc
```

## 13. Удаление сервера

Если оставшимся клиентам может понадобиться ключ, сначала сохраните его
резервную копию. Затем отключите и удалите юниты, бинарник, конфигурацию и
системного пользователя. Если вы включали экземпляры по шаблону, отключите и
их.

```bash
sudo systemctl disable --now olcrtc
# Если использовались:
# sudo systemctl disable --now olcrtc@room2 olcrtc@room3 olcrtc@room4

sudo rm -f /etc/systemd/system/olcrtc.service
sudo rm -f /etc/systemd/system/olcrtc@.service
sudo systemctl daemon-reload

sudo rm -f /usr/local/bin/olcrtc
sudo rm -rf /etc/olcrtc /var/lib/olcrtc
sudo userdel olcrtc
```

Если Go ставился только для этой сборки, можно также удалить `/usr/local/go` и
`/etc/profile.d/go.sh`. Работающему серверу они не нужны.

## 14. Безопасность

- Считайте ID комнаты вместе с 64-символьным hex-ключом учётными данными для
  доступа. Любой, у кого есть и то и другое, сможет отправлять трафик через
  туннель. Не помещайте ключ в публичный тикет, чат, pastebin или команду,
  которая попадёт в лог.
- Храните `server.yaml`, `olcrtc.key` и любой YAML с inline-полем `crypto.key`
  доступными только root и группе `olcrtc`. Отдельный пользователь и
  systemd-юнит не дают сетевому сервису работать от root.
- Если ключ раскрыт, смените его: сгенерируйте новый, обновите всех клиентов и
  перезапустите все экземпляры сервера. Старый ключ перестанет работать сразу
  после перезапуска.
- В обычной работе оставляйте `debug: false`. Включайте отладочные логи только
  на ограниченное время диагностики.
- Не открывайте входящий порт для OlcRTC. Серверу нужен только исходящий
  доступ WebRTC. Никогда не публикуйте клиентский SOCKS-слушатель
  (`socks.host`) на сервере.
- Запускайте один процесс на комнату. Дублирующие экземпляры сервера публикуют
  конкурирующие треки в одном звонке и вызывают проблемы handshake у клиентов.
- Соблюдайте условия использования сервиса звонков и держите комнату приватной
  или хотя бы трудноугадываемой. Сервис звонков видит, что участники вошли;
  шифрование полезной нагрузки туннеля обеспечивается собственной криптографией
  OlcRTC.
