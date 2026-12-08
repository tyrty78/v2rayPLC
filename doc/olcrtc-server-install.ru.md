# Установка серверной части olcrtc

Пошаговая инструкция по запуску сервера olcrtc, к которому подключается
плагин `olcrtc` в v2rayNG (и автономный клиент). Сервер и клиент - один и тот
же Go-бинарник, отличается только `mode:`.

English version: [olcrtc-server-install.md](olcrtc-server-install.md).

Исходники лежат в [`server-olcrtc/`](../server-olcrtc) этого репозитория.

---

## 1. Что нужно

| Компонент | Комментарий |
|-----------|-------------|
| Linux VPS с публичным IP | хватает 1 vCPU / 512 МБ; на 30 fps туннель почти не грузит CPU |
| Go 1.24+ на машине сборки | проверка: `go version`; кросс-компиляция из Windows/macOS работает |
| Комната в сервисе звонков | Telemost: создайте встречу на сайте и скопируйте id комнаты из ссылки (`https://telemost.yandex.ru/j/<id комнаты>`) |
| Общий секрет | 32 случайных байта в hex (64 символа) |

Id комнаты и секрет должны **совпадать** на сервере и на каждом клиенте.
Неверный id - стороны не встретятся; неверный секрет - не пройдёт
шифрованный хендшейк и туннель не поднимется.

```bash
# сгенерировать общий секрет
openssl rand -hex 32
```

## 2. Сборка бинарника

На машине сборки, внутри `server-olcrtc/`:

```bash
# сборка под Linux на месте
go build -trimpath -ldflags '-s -w' -o olcrtc ./cmd/olcrtc

# кросс-компиляция под Linux-сервер из Windows/macOS
GOOS=linux GOARCH=amd64 go build -trimpath -ldflags '-s -w' -o olcrtc ./cmd/olcrtc
```

Скопируйте результат на сервер:

```bash
scp olcrtc root@СЕРВЕР:/usr/local/bin/olcrtc
ssh root@СЕРВЕР 'chmod +x /usr/local/bin/olcrtc'
```

## 3. Конфиг сервера

```bash
install -d /usr/local/etc/olcrtc
```

`/usr/local/etc/olcrtc/server.yaml`:

```yaml
mode: srv                      # srv = эта сторона сервер

auth:
  provider: telemost           # jitsi, telemost или wbstream

room:
  id: "1234567890"             # id комнаты из ссылки, как на клиенте

crypto:
  key: "ЗАМЕНИТЕ_64_СИМВОЛАМИ_HEX"   # openssl rand -hex 32, как на клиенте
  # key_file: "/usr/local/etc/olcrtc/olcrtc.key"   # альтернатива полю `key`

net:
  transport: vp8channel        # для Telemost стабильный вариант - vp8channel
  dns: "9.9.9.9:53"

liveness:
  interval: 10s
  timeout: 10s
  failures: 4

socks:
  proxy_addr: ""               # необязательный SOCKS5 для исходящего трафика
  proxy_port: 0

vp8:
  fps: 30
  batch_size: 64
  max_frame_size: 4096         # на Telemost 4096 - лучший замер, см. §8

debug: false
```

Закройте файл от посторонних:

```bash
chmod 600 /usr/local/etc/olcrtc/server.yaml
```

Вместо секрета в конфиге можно положить hex-строку в файл и указать
`crypto.key_file: "/usr/local/etc/olcrtc/olcrtc.key"` (права 600, без лишнего
текста). Поля `crypto.key` и `crypto.key_file` взаимоисключающие.

## 4. Создание сервиса systemd

`/etc/systemd/system/olcrtc.service`:

```ini
[Unit]
Description=OLC RTC tunnel server
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
ExecStart=/usr/local/bin/olcrtc /usr/local/etc/olcrtc/server.yaml
Restart=always
RestartSec=5
LimitNOFILE=1048576
# туннелю не нужны привилегии: запускаем под отдельным пользователем
DynamicUser=yes
StateDirectory=olcrtc
LogsDirectory=olcrtc

[Install]
WantedBy=multi-user.target
```

Подключаем и запускаем:

```bash
systemctl daemon-reload
systemctl enable --now olcrtc
systemctl status olcrtc --no-pager
journalctl -u olcrtc -f          # живой лог
```

`Restart=always` важен: сервис звонков может выкинуть участника, и сервер сам
переподключится в комнату.

## 5. Сеть

Входящие порты открывать не нужно: туннель - это исходящая WebRTC-сессия к
сервису звонков (Telemost/Jitsi/WB Stream). Разрешите исходящие UDP 443 и
TCP 443.

Если хост за жёстким фаерволом и прямой путь WebRTC не строится, медиа пойдёт
через TURN-серверы провайдера - входящие правила для этого тоже не нужны.

## 6. Подключение клиента

Конфиг клиента (`mode: cnc`) с теми же `room.id` и `crypto.key`:

```yaml
mode: cnc

auth:
  provider: telemost

room:
  id: "1234567890"

crypto:
  key: "ТЕ_ЖЕ_64_СИМВОЛА_HEX"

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
```

Проверка через SOCKS5-порт клиента:

```bash
curl --socks5-hostname 127.0.0.1:8808 https://ifconfig.me/ip
```

Признаки успеха на стороне сервера:

```bash
journalctl -u olcrtc -n 100 | grep -E 'peer session created|traffic:'
```

* `peer session created epoch=0x...` - пир зарегистрирован.
* `traffic: session=... addr=host:443 in=... out=...` - байты реально пошли.

## 7. Обновление и диагностика

```bash
# обновление
scp olcrtc root@СЕРВЕР:/usr/local/bin/olcrtc.new
ssh root@СЕРВЕР 'mv /usr/local/bin/olcrtc.new /usr/local/bin/olcrtc && systemctl restart olcrtc'
```

| Симптом | Вероятная причина |
|---------|-------------------|
| `config file not found` | неверный путь в `ExecStart` |
| ошибка `crypto key` | не 64 hex-символа, либо заданы и `key`, и `key_file` |
| сервер работает, `peer session created` нет | у клиента другой id комнаты, секрет или провайдер |
| `peer session created` есть, строк `traffic:` нет | SFU ещё не форвардит: Telemost тратит 30-75 с после входа; подождите и повторите |
| туннель поднялся, скорость единицы КБ/с | кап сэмпла мал для этой частоты кадров, см. §8 |
| туннель рвётся через минуту нагрузки | кап сэмпла велик: SFU отбрасывает кадры больше ~5 КБ |

## 8. Настройка (замеры на Telemost)

Скорость примерно равна `fps * max_frame_size`; при этом SFU ограничивает
размер одного сэмпла.

| `max_frame_size` | `fps` | Измеренное скачивание |
|:---:|:---:|:---:|
| 2048 | 30 | ~23 КБ/с |
| 4096 | 30 | ~52 КБ/с |
| 8192 и выше | 30 | медиапуть встаёт, туннель непригоден |

`kcp_window` оставляйте `0` (выводится из `fps * max_frame_size`). Фиксированное
большое окно заставляет KCP переотправлять сегменты, ещё стоящие в очереди на
отправку, и роняет туннель до единиц КБ/с.

Потолок одного трека задаёт SFU, а не код: поднимать частоту кадров бесполезно
(2048/60 даёт вдвое хуже, чем 2048/30, потому что кадры мельче и накладные
расходы на кадр те же), а сэмпл больше ~5 КБ SFU роняет целиком.

Бюджет этот - на трек и на участника. Проверено: два сервера в двух разных
комнатах, по одному клиенту на комнату, одновременное скачивание по 1 МБ дало
21.7 и 22.2 КБ/с, сумма 43.9 КБ/с против 23 КБ/с у одного туннеля. Отсюда
рабочая схема: несколько комнат плюс балансировка на клиенте. Ускоряются
параллельные потоки (браузер, обновления, несколько загрузок); одно TCP-соединение
остаётся на потолке своего туннеля.

Вторая комната - это второй юнит с тем же ключом и другим `room.id`:

```sh
cp /usr/local/etc/olcrtc/server-tml.yaml /usr/local/etc/olcrtc/server-tml2.yaml
# в новом файле поменять room.id на вторую комнату
sed 's|server-tml.yaml|server-tml2.yaml|; s|OLC RTC Server|OLC RTC Server (room 2)|' \
  /etc/systemd/system/olcrtc.service > /etc/systemd/system/olcrtc-tml2.service
systemctl daemon-reload && systemctl enable --now olcrtc-tml2
```

Не держите два юнита с одним и тем же конфигом: два процесса в одной комнате
публикуют один и тот же трек, и клиент периодически не зацепляется за сервер
(`accepted=0`, `handshake: timeout`). Проверка, что экземпляр один на комнату:

```sh
for p in $(pgrep -x olcrtc); do echo "$p $(cat /proc/$p/cgroup)"; done
```

На клиенте обе комнаты вводятся в **один** профиль: поле комнаты принимает
список через запятую (`111, 222`), ключ остаётся общим. Приложение поднимает
отдельный процесс olcrtc на каждую комнату и балансирует трафик между ними,
поэтому группа (POLICYGROUP) не нужна. Комната, которая не вошла в конференцию,
не валит сессию: туннель продолжает работать на тех, что вошли. Запускать
клиентов с паузой 3-5 с по-прежнему полезно: при одновременном входе один из
них может получить `handshake: timeout` и уйти в переподключение.

## 9. Несколько клиентов

Один сервер обслуживает много клиентов в одной комнате: у каждого свой epoch и
своя KCP-сессия. Держите комнату приватной или хотя бы непредсказуемой: любой,
кто войдёт в комнату и узнает секрет, сможет пользоваться туннелем.
