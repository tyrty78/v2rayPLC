# OpenFlux — дизайн интеграции в v2rayPLC

Интеграция выполнена по той же схеме, что TrustTunnel/OlcRTC: вся логика фичи — в новом
пакете `com.v2ray.ang.openflux/`, upstream-файлы получают только append-only швы с маркером
`// openflux-proxy seam` (в XML — `<!-- openflux-proxy seam -->`). Реестр швов —
`docs/openflux/SEAMS.md`.

Источник протокола: `D:\!\Git\OpenFlux` (p1neappleXpress/OpenFlux, Go). OpenFlux — туннель
IPv4 TCP/UDP поверх «носителей» (carrier): Yandex.Docs, Yandex Volga, Yandex Board, MAX,
Cups.online, Mail.ru Docs, Avito, Telemost, прямого TCP и подписанных JS-транспортов.
Клиентский CLI (`openflux --role=client --inbound=socks5 …`) поднимает локальный SOCKS5;
exit-нода (`--role=exit`) принимает трафик и переотправляет его в интернет.

## 1. Архитектура

```
Телефон:  приложения ──VPN──> Xray (libv2ray) ──socks──> 127.0.0.1:<port>
                                                              │
                                                              v
                                       libopenflux.so --role=client --inbound=socks5
                                                              │  carrier
                                                              v
VDS:                                        openflux --role=exit --mode=l4
                                                              │  --exit-socks
                                                              v
                                         xray mixed-inbound 127.0.0.1:2080
                                                              │
                                                              v
                                                          интернет
```

Ключевое решение: **серверная часть отдаёт весь трафик локальному xray** на
`127.0.0.1:2080` (новый флаг OpenFlux `--exit-socks`, см. §6). Поэтому egress, правила
маршрутизации, DNS и балансировка остаются у xray, который уже развёрнут на этом VDS, а
carrier-транспорт только доводит трафик до сервера. Клиент и сервер OpenFlux при этом
работают в режиме «прокси» (`l4`): exit терминирует поток в gVisor и пере-диалит пункт
назначения уже через SOCKS5.

Со стороны приложения OpenFlux — такой же socks-хоп, как TrustTunnel/OlcRTC:
`OfPlugin` находит плагин, `OfRuntime` стейджит локальный порт, `OfOutbound` отдаёт Xray
socks-outbound, `OfProcess`/`OfCompanion` запускает и супервизит процесс, `OfOptions`
маппит профиль в аргументы CLI, `OfFmt` кодирует deep-link, `OfTestSupport` меряет
задержку.

## 2. Контракт плагина (зеркалит TtPlugin/OlcPlugin)

Плагин-пакет: `com.v2ray.ang.plc.plugin.openflux`; исполняемый ELF `libopenflux.so` в его
`nativeLibraryDir`. Обнаружение — тот же SagerNet-контракт:

* экспортированный `ContentProvider` с action `io.nekohasekai.sagernet.plugin.ACTION_NATIVE_PLUGIN`;
* meta-data `io.nekohasekai.sagernet.plugin.id` = **`openflux-plugin`**;
* call `sagernet:getExecutable` → `EXTRA_ENTRY` с абсолютным путём к бинарнику.

Перед обращением к провайдеру `NativePluginTrust` проверяет пакет-владельца, совпадение
подписи с подписью приложения и то, что путь лежит в `nativeLibraryDir` этого пакета
(`docs/SECURITY.md`).

Сборка бинарника: `compile-openflux.ps1` (`-Abis`), источник — sibling `../OpenFlux`
(override `OPENFLUX_REPO`), NDK — `OPENFLUX_NDK`/`ANDROID_NDK_HOME`/новейший в
`$ANDROID_HOME\ndk`. CGO обязателен: Android 11+ запрещает untrusted_app `netlink_route_socket`
(b/155595000), из-за чего `net.Interfaces()` падает, а pion (WebRTC-транспорт Telemost) не
может собрать ICE-кандидатов; заодно cgo даёт libc-резолвер, единственный рабочий путь DNS
на Android. Цель clang — API 24 (совпадает с minSdk приложения).

## 3. Запуск процесса

Профиль без `ofUrl` не стейджится. Для обычных carrier'ов:

```
libopenflux.so --role=client --inbound=socks5 --socks5=127.0.0.1:<port> \
    --cookie-store=<filesDir>/openflux-cookies-<transport>.json \
    --transport=<transport> --url=<carrier-url> [--encryption-key-file=<filesDir>/openflux-<port>.key]
```

`direct` — единственный транспорт OpenFlux, существующий только в режиме сессии, поэтому
для него команда другая (и ключ обязателен):

```
libopenflux.so --role=client --inbound=socks5 --socks5=127.0.0.1:<port> \
    --transports=direct:100 --direct-dial=<host:port> --encryption-key-file=<…>.key
```

Рабочий каталог — `filesDir`; секрет сессии пишется в приватный файл `<filesDir>/openflux-<port>.key`
и удаляется вместе с companion. Секрет никогда не логируется (AGENTS.md).

Готовность: CLI открывает SOCKS-listener только после того, как carrier дошёл до exit-ноды
(join конференции/документа — десятки секунд), поэтому `OfCompanion.startAsync` ждёт порт в
фоне (таймаут **60 с**, опрос 200 мс), а `OfProcess.start` не блокирует главный поток
сервиса. Ошибка по таймауту уходит в `reportOlcNotReady` — тот же путь, что у olcrtc.

Watchdog: неожиданный выход процесса → рестарт с теми же аргументами (пауза 2 с, не более
3 подряд; счётчик сбрасывается после 60 с стабильной работы). stdout дренируется в logcat
с префиксом `OF:` на уровне **WARN** (при дефолтном уровне логов INFO отфильтрован).

## 4. Профиль (`ProfileItem`)

Новые nullable-поля (gson backward-compatible), `server`/`serverPort` — только отображение
(хост carrier'а):

| Поле | Смысл |
|------|-------|
| `ofTransport` | значение `--transport` OpenFlux (`telemost`, `yandex`, `vyandex`, `boards`, `mailru`, `cupsonline`, `avito`, `direct`); по умолчанию `telemost` |
| `ofUrl` | ресурс carrier'а: ссылка Telemost, URL документа, weblink Mail.ru, список комнат Cups или `host:port` для `direct` |
| `ofKey` | секрет сессии (AES-256-GCM); оба конца должны задать один и тот же. Пусто — туннель без шифрования |

`OfOptions.displayServer` строит подпись списка профилей: хост URL, `host:port` для direct,
для Cups/Avito — имя сервиса. Гейт `CoreConfigContextBuilder.profileReachesOutbound`
требует непустой `ofUrl`, а для `direct` — ещё и ключ (без него сессия не поднимется).

## 5. Deep-link

```
openflux://<transport>?url=<percent-encoded>&key=<percent-encoded>#<remarks>
```

`OfFmt.toUri` отдаёт часть после схемы, `AngConfigManager.shareConfig` подставляет
`openflux://`. Неизвестный транспорт, отсутствие `url` или чужой scheme — reject; неизвестные
query-параметры игнорируются (forward compatibility). Percent-кодек — собственный,
JVM-тестируемый, `+` остаётся плюсом.

## 6. Серверная часть

### 6.1 Новый флаг OpenFlux `--exit-socks` (этот репозиторий его не содержит)

Реализован в `D:\!\Git\OpenFlux` (пакет `socksupstream`, файл `tunnel/exitdial.go`,
флаг в `main.go`):

* `l4`-exit пере-диалит каждый поток; `--exit-socks=<host:port>` заменяет этот dial на
  SOCKS5-сессию: TCP — `CONNECT`, UDP — `UDP ASSOCIATE` (по одной ассоциации на поток,
  поэтому ответы не требуют проверки источника);
* адрес назначения передаётся прокси как есть (имя остаётся именем — резолвит прокси);
* `l3` не поддерживается (он форвардит сырые пакеты и не диалает назначение) — при
  `--mode=l3 --exit-socks` процесс завершается с понятной ошибкой.

Покрыто `socksupstream/socksupstream_test.go` (CONNECT, UDP ASSOCIATE, отказное соединение,
кодирование адреса).

### 6.2 Развёртывание на VDS (`system.chzs.org`)

`/usr/local/bin/openflux-linux` (linux/amd64, `-trimpath -ldflags "-s -w"`),
юнит `/etc/systemd/system/openflux.service` (`User=openflux`, `ProtectSystem=strict`,
`ReadWritePaths=/var/log/openflux /tmp /var/lib/openflux`), обёртка
`/usr/local/etc/openflux/run.sh` собирает флаги из `/usr/local/etc/openflux/openflux.conf`.

Текущая конфигурация:

```ini
ROLE=exit
MODE=l4
TRANSPORT=direct
DIRECT_LISTEN=0.0.0.0:8443
URL=
EXIT_SOCKS=127.0.0.1:2080
ENCRYPTION_KEY_FILE=/var/lib/openflux/openflux.key
COOKIE_STORE=/var/lib/openflux/cookies.json
CODEC=batched
DEBUG=false
```

Ключ сессии — `/var/lib/openflux/openflux.key` (тот же, что в профиле приложения).
Порт 8443 открыт в firewalld. Для carrier-режима достаточно поменять `TRANSPORT`/`URL`
(например `TRANSPORT=telemost`, `URL=https://telemost.yandex.ru/j/…`), очистив `DIRECT_LISTEN`.

### 6.3 Состояние carrier'ов (проверено 2026-12-09)

| Транспорт | Состояние |
|-----------|-----------|
| `direct` | **работает**: телефон → 78.24.222.146:8443 → exit → xray 2080 → интернет |
| `telemost` | join и публикация работают, но SFU не форвардит поток exit'а клиенту: exit получает данные клиента, клиент — почти ничего (2 RTP-пакета). Пробованы `TELEMOST_PUBLISH_KIND=camera` с обеих сторон, `sharing`+`camera`, `TELEMOST_STRIPES=1` — без изменений |
| `cupsonline` | сервис больше не релеит: падает и живой тест самого OpenFlux (`OPENFLUX_CUPS_LIVE=1 go test ./transport/cupsonline/`), комнаты закрываются при рестарте exit'а |
| `yandex`, `vyandex` | капча Яндекса отдаёт 403 на `showcaptchafast`/POST даже с решённым PoW (и с VDS, и с домашней сети) |
| `mailru`, `boards`, `avito`, `oneme` | требуют аккаунт-специфичный ресурс (публичная ссылка, доска, cookies, токен MAX); в профиле поддержаны, но этим узлом не проверялись |

Вывод: плагин от carrier'а не зависит; рабочим для этого узла остаётся `direct`, а
`telemost`/`yandex` заработают из того же профиля, когда сервисы/upstream восстановятся.

## 7. Real-ping / speedtest

`RealPingWorkerService.startRealPing` для OPENFLUX делегирует в `OfTestSupport.measureDelay`
(изолированный capture + короткоживущий companion, как у TT/OLC). Особенность: **exit
OpenFlux обслуживает одного клиента за раз**, поэтому второй клиент, поднятый тестом, не
пройдёт handshake, пока туннель подключён. Используются два пути переиспользования:

* тот же процесс: `OfRuntime.register` в capture-скоупе отдаёт порт уже поднятого
  listener'а, если транспорт/URL/ключ совпадают;
* другой процесс: VPN-сервис живёт в `:daemon`, а воркер замеров — в `:tasks`, поэтому
  `OfProcess.start` публикует порты живых listener'ов в `<filesDir>/openflux-live.json`
  (`OfLivePort`; атомарная запись, только транспорт+URL+порт, без секрета), а
  `OfTestSupport` читает запись через `OfRuntime.livePortResolver` и, если порт совпал и
  принимает соединения, измеряет через живой listener, не запуская второй процесс.

`startTcping` для OPENFLUX возвращает -1: carrier-ресурс (ссылка/список комнат) — не
TCP-адрес.

## 8. Валидация

* JVM: `OfFmtTest` (8), `OfOptionsTest` (5), `OfOutboundTest` (3), `OfRuntimeTest` (8),
  `OfLivePortTest` (4) — `:app:testPlaystoreDebugUnitTest --tests "com.v2ray.ang.openflux.*"`.
* Kotlin: `:app:compilePlaystoreDebugKotlin`; APK: `:app:assemblePlaystoreRelease`,
  `plugin-openflux:assembleRelease` (4 ABI + universal), подпись `CN=v2rayPLC`.
* Телефон (OnePlus 6, Android 15, arm64): профиль OPENFLUX импортирован deep-link'ом,
  VPN поднялся, `OF: Authenticated peer: IPv4 TCP; UDP=true` в logcat, `OF: listener ready`;
  egress: без VPN `curl https://ifconfig.me/ip` → `62.60.186.191`, через VPN
  `curl -4 https://ifconfig.me/ip` → `103.73.35.124` и `https://ipinfo.io/ip` → `103.73.35.124`
  (egress xray на VDS); real-ping без туннеля — 99 мс (свой companion), с включённым VPN —
  90 мс через живой listener (`OF: real-ping through the live listener`, второй процесс не
  поднимается).

## 9. Ограничения

* carrier-транспорты OpenFlux зависят от сторонних сервисов; см. таблицу §6.3;
* OpenFlux туннелирует только IPv4: IPv6-соединения через него не проходят
  (`OF: DialTCP` резолвит A-запись). Двухстековые сайты в браузере могут уйти напрямую,
  если устройство имеет IPv6 — это ограничение транспорта, а не плагина;
* `oneme` и `script` в профиле не выведены (нужны токен MAX и подписанный JS-файл);
* `avito` требует cookies, поле для них не выведено;
* exit обслуживает одного клиента за раз — второй профиль на тот же узел одновременно
  не подключится, поэтому замеры переиспользуют живой listener (§7).
