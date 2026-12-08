# OlcRTC — дизайн интеграции в v2rayPLC

Интеграция выполнена ПОЛНОСТЬЮ по аналогии с TrustTunnel (`com.v2ray.ang.trusttunnel`), которая
сама повторяет NaiveProxy. Вся логика фичи лежит в новом пакете `com.v2ray.ang.olcrtc/`;
upstream-файлы получают только append-only швы с маркером `// olcrtc-proxy seam`
(в XML `<!-- olcrtc-proxy seam -->`). Реестр швов — `docs/olcrtc/SEAMS.md`.

Источник протокола: `D:\!\Git\olcrtc` (openlibrecommunity/olcrtc, Go) и его Android-оболочка
`D:\!\Git\olcbox`. olcrtc туннелирует TCP через WebRTC-конференцию на carrier-сервисе
(jitsi / telemost / wbstream); транспорты datachannel / vp8channel / seichannel.
Клиентский CLI (`olcrtc <config.yaml>`) поднимает локальный SOCKS5 после установки
WebRTC-сессии.

## 1. Архитектура

```
Xray core ──socks──> 127.0.0.1:<stagedPort> ──> olcrtc CLI (libolcrtc.so <config.yaml>)
                                                  │  WebRTC (carrier room) + smux + crypto
                                                  └──> конференция jitsi/telemost/wbstream
```

* `OlcPlugin` обнаруживает отдельно установленный SagerNet-совместимый плагин.
* `OlcRuntime` staging локальных портов (global scope + thread-local capture для real-ping).
* `OlcOutbound` строит socks-outbound на loopback:stagedPort для Xray.
* `OlcOptions` маппит `ProfileItem` → `OlcEndpoint`; `OlcConfig` рендерит YAML CLI-конфига.
* Комнат в профиле может быть несколько (через запятую): `CoreConfigContextBuilder`
  разворачивает такой профиль в один outbound на комнату и помечает план как `BALANCED`,
  `CoreConfigManager` строит на них balancer `roundRobin` (§10).
* `OlcCompanion`/`OlcProcess` поднимают/останавливают процессы (один процесс на endpoint).
* `OlcFmt` парсит/кодирует deep-link `olcrtc://` (olcrtc/docs/uri.md).
* `OlcTestSupport` изолированный замер задержки (real-ping).

## 2. Контракт плагина (зеркалит TtPlugin/NaivePlugin)

Плагин-пакет: `com.v2ray.ang.plc.plugin.olcrtc`; исполняемый ELF `libolcrtc.so` в его
`nativeLibraryDir`. Обнаружение — тот же SagerNet-контракт:

* экспортированный `ContentProvider` с action `io.nekohasekai.sagernet.plugin.ACTION_NATIVE_PLUGIN`;
* meta-data `io.nekohasekai.sagernet.plugin.id` = **`olcrtc-plugin`**;
* call `sagernet:getExecutable` → `EXTRA_ENTRY` с абсолютным путём к бинарнику;
  проверяется `File.canExecute()`.

Перед обращением к провайдеру `NativePluginTrust` (пакет `com.v2ray.ang.core`) проверяет
пакет-владельца `com.v2ray.ang.plc.plugin.olcrtc`, совпадение подписи с подписью приложения и
то, что возвращённый путь лежит в `nativeLibraryDir` этого пакета (`docs/SECURITY.md`).

Видимость пакетов на Android 11+ уже обеспечена существующим `QUERY_ALL_PACKAGES`.

Запуск: `ProcessBuilder(executable, <config.yaml>)` — CLI принимает ровно один аргумент
(путь к YAML), без флагов. Процесс в нашем UID; self-exclusion VPN покрывает дочерние
процессы — защита сокетов не требуется. YAML пишется в `filesDir` (`olcrtc-<port>.yaml`);
credentials не логируются. Readiness — TCP-probe локального SOCKS-порта с таймаутом **60 с**
(listener поднимается только после установки WebRTC-сессии; olcbox ждёт те же 60 с).
Достаточно, чтобы ответил **хотя бы один** listener: при нескольких комнатах та, что не
вошла за 60 с, только пишется в лог, а сессия живёт на остальных (проверка «ни одна не
поднялась» — единственный фатальный исход). stdout дренируется и форвардится в logcat на
уровне **WARN** (префикс `OLC:`).

**CA-стор не нужен.** В отличие от TrustTunnel, olcrtc — Go: crypto/x509 на Android сам
читает системный стор `/system/etc/security/cacerts`, а резолвер carrier-хостов направлен
на настроенный `net.dns` pure-Go резолвером (`configureDefaultResolver`). Пользовательские
CA при этом не учитываются (ограничение платформы).

**Watchdog.** CLI olcrtc не имеет внутреннего recovery-цикла: при фатальной смерти
конференции процесс выходит (транзиентные сбои транспорт переподключает сам). Поэтому
`OlcCompanion` супервизит каждый процесс: неожиданный выход → рестарт с тем же конфигом
(пауза 2 с, не более 3 рестартов подряд; счётчик сбрасывается после 60 с стабильной работы).
Это защищает Xray от «closed pipe» на мёртвом SOCKS-хопе до ручного рестарта.

**Data-каталог.** CLI требует непустой `data:`; используется приватный
`filesDir/olcrtc-data` (словари имён встроены в бинарник, файлы-переопределения опциональны).

## 3. Отличия от TrustTunnel

| Аспект | TrustTunnel | OlcRTC |
|---|---|---|
| UDP | туннелирует UDP сам | **TCP-only** (SOCKS CONNECT, без UDP ASSOCIATE) → naive-style UDP/DNS workaround: гейт `applyNaiveUdpRouting` расширен на OLCRTC через `isTcpOnlyProxyType` |
| Endpoint | адрес:порт + TLS | комната конференции на carrier (room id/URL), ключ 64-hex |
| Share-формат | `tt://?<base64url TLV>` | `olcrtc://<auth>?<transport><params>@<room>#<key>$<name>` (docs/uri.md) |
| Конфиг процесса | TOML, `--config <toml>` | YAML, единственный позиционный аргумент |
| CA | экспорт AndroidCAStore + SSL_CERT_FILE | не нужен (Go читает системный стор Android) |
| Recovery | внутри клиента (fall_into_recovery) | watchdog-рестарт процесса в companion |
| tcping | первый адрес | невозможен (room — не хост): ранний -1, только real-ping |

`videochannel` НЕ поддерживается: требует внешний ffmpeg, которого в плагине нет.
Парсер отклоняет такие ссылки; транспорты — datachannel / vp8channel / seichannel.

## 4. Deep-link `olcrtc://` (olcrtc/docs/uri.md)

```
olcrtc://<Auth>?<Transport><key=value&...>@<RoomID>#<EncryptionKey>$<MIMO>
```

Разделители — первое вхождение `?`, `@`, `#`, `$` по порядку; payload между `<` и `>`.
Ключи payload: vp8channel — `vp8-fps`, `vp8-batch`; seichannel — `fps`, `batch`, `frag`,
`ack-ms` (значения по умолчанию в CLI: 30/64 и 30/64/900/2000).

Правила парсера: неизвестные ключи payload игнорируются; неизвестный транспорт и
videochannel — reject; нецелые значения известных ключей — reject; auth/room/key обязательны;
key — строго 64 hex (консервативно, как у TtFmt). Имена carrier-провайдеров принимаются
как есть (forward compatibility: новые провайдеры импортируются, CLI валидирует их сам).
olcbox эмитит поля без экранирования; наш кодек дополнительно percent-кодирует набор
разделителей и `%` (симметрично при encode/decode), декодер принимает обе формы.
`remarks` fallback — room id; `server`/`serverPort` — host room-URL (или сам room id) и 443,
только для отображения.

Подписки (olcrtc/docs/sub.md): plain-text список `olcrtc://`-строк с комментариями `#`/`##` —
импортируется существующим `parseBatchConfig` без изменений (строки-комментарии не совпадают
ни с одной схемой и пропускаются).

## 5. Маппинг ProfileItem (новые nullable-поля, backward-compatible gson)

`olcAuth`, `olcTransport`, `olcRoom`, `olcKey`, `olcToken` (wbstream account token),
`olcDns` (host:port, default 8.8.8.8:53), `olcVp8Fps`/`olcVp8Batch`,
`olcSeiFps`/`olcSeiBatch`/`olcSeiFrag`/`olcSeiAckMs` (Int?). `olcRoom` — endpoint: одна
комната, несколько через запятую/перевод строки (`OlcOptions.rooms`; пустые и дубли
отбрасываются, больше `OlcOptions.MAX_ROOMS` = 8 — игнорируются). `server`/`serverPort` —
display-only: идентичность первой комнаты (host room-URL или её id). Существующие поля НЕ
переименованы; `duplicateIdentity()` включает новые (copy).

## 6. YAML-конфиг (`OlcConfig.render`)

`mode: cnc`; `auth.provider` (+`auth.token` если задан); `room.id`; `crypto.key`;
`net.transport` + `net.dns`; `socks.host: 127.0.0.1` + `socks.port`; секции `vp8:`/`sei:`
только для выбранного транспорта и только с заданными полями (остальное — дефолты CLI);
`data:` (приватный каталог); `debug: false`. Строки — YAML double-quoted с экранированием
`\`, `"`, управляющих символов. SOCKS user/pass не задаются (loopback-only listener).

## 7. Real-ping / speedtest

`RealPingWorkerService.startRealPing` для OLCRTC делегирует в `OlcTestSupport.measureDelay`
(изолированный capture + короткоживущий companion, как у TT). `startTcping` для OLCRTC
возвращает -1: прямого адреса у комнаты нет. При нескольких комнатах нативный замер идёт
первым outbound'ом конфига (`core.Dial` → `outbounds[0]`), то есть через первую комнату;
companion при этом поднимает только те listener'ы, что успели появиться (§2).

## 8. Валидация

JVM-тесты (JUnit Jupiter): `OlcFmtTest` (векторы из docs/uri.md + roundtrip + reject-ветки +
percent-кодек), `OlcConfigTest` (YAML), `OlcRuntimeTest` (staging/capture), `OlcOutboundTest`,
`OlcRoomsTest` (список комнат: разбор, дедуп, cap, копии профиля, display-идентичность),
`PolicyGroupMemberEndpointTest` (член группы/цепочки: комната+ключ вместо `server`),
`CoreConfigManagerTcpOnlyGateTest` (гейт UDP-workaround: NAIVE+OLCRTC, TT исключён).

Сценарии жизненного цикла сервиса (start/stop/reload/handover в VPN/proxy-only/root) и
real-ping на устройстве — см. отчёт о проверке; JVM/APK их не заменяют.

## 9. Нативный бинарник и плагин-APK

CLI olcrtc компилируется для Android **с cgo через NDK clang** (таргет API 24):

```powershell
.\compile-olcrtc.ps1            # arm64-v8a по умолчанию; -Abis для остальных
```

`GOOS=android GOARCH=arm64 CGO_ENABLED=1 CC="<ndk>/…/clang.exe --target=aarch64-linux-android24"
go build -trimpath -ldflags "-s -w -checklinkname=0" ./cmd/olcrtc` →
`plugin-olcrtc/src/main/jniLibs/arm64-v8a/libolcrtc.so`. Флаг `-checklinkname=0` добавляет и
upstream magefile для android-таргетов (linkname-шимы pion). Исходный репозиторий: sibling
`../olcrtc`, override `OLCRTC_REPO`; NDK — `OLCRTC_NDK`/`ANDROID_NDK_HOME`/новейший в
`$ANDROID_HOME\ndk`. Ревизия: **`f3ad8fb`** (upstream master) + локальный патч
`loadNameOverrides` (см. ниже).

**Почему не `9b2b316`:** на старой ревизии EndpointMessage уходил в формате, который JVB
на части сборок дропает (`jitsi/jitsi-videobridge#2424`, исправлено upstream `14fac07` и
рядом других). Симптом: ICE встаёт, `bridge open sctp (endpoints=[])`, но peer epoch не
латчится → `client: handshake: read welcome: timeout` → процесс выходит. На `f3ad8fb`
туннель поднимается и трафик идёт (проверено end-to-end: `generate_204` → 204, `ya.ru` → 302).

**Локальный патч `cmd/olcrtc/main.go` (`loadNameOverrides`):** новый CLI требует файлы
`names`/`surnames` в data-каталоге (операторские словари). Плагин создаёт пустой приватный
каталог, поэтому патч возвращает встроенные словари (`names.init()`), когда каталог
существует, но оба файла отсутствуют. Отсутствующий каталог или частичный override
(только один файл) по-прежнему ошибка (`os.ErrNotExist` / `LoadNameFiles`). Покрыто
`TestLoadNameOverrides` в olcrtc. Без патча пришлось бы писать словари из app-модуля и
пересобирать app-APK; патч ограничивает пересборку плагином.

**Почему cgo обязателен:** Android 11+ (API 30) SELinux запрещает untrusted_app
`netlink_route_socket` (b/155595000), поэтому `net.Interfaces()` падает с
`netlinkrib: permission denied` — это ломало ICE-кандидатов pion (`jingle setup failed`).
`internal/protect/pionnet_android.go` перечисляет интерфейсы через `getifaddrs(3)` (cgo,
без netlink); pure-Go сборка компилирует заведомо нерабочий fallback
(`pionnet_android_nocgo.go`). API 24 — минимум, где `getifaddrs` есть в bionic; совпадает
с minSdk приложения.

Плагин-APK: `plugin-olcrtc/` (com.android.application, Java-провайдер `NativePluginProvider`,
SagerNet-контракт); собирается тем же gradlew:
`gradlew.bat -p ..\plugin-olcrtc assembleDebug`.

## 10. Агрегация нескольких комнат

Бюджет SFU считается на трек/участника, а не на IP и не на комнату: один туннель
Telemost держит ~20-25 КБ/с (замеры в `server-olcrtc/docs/settings.ru.md`),
`fps`/`max_frame_size` его не поднимают. Зато бюджеты складываются: два сервера в
двух разных комнатах, по одному клиенту, одновременные загрузки по 1 МБ дали
21.7 и 22.2 КБ/с, сумма 43.9 КБ/с против 23 КБ/с у одного туннеля.

Включение — в одном профиле, без групп и подписок: поле **Room ID / URL** принимает
несколько комнат через запятую (`111, 222`), ключ и настройки транспорта общие.

Как это устроено:

* `CoreConfigContextBuilder.resolveOutbound` для `EConfigType.OLCRTC` разворачивает профиль
  в один `ProfileEntry` на комнату (`OlcOptions.roomProfiles`) и ставит типу плана
  `CoreResolvedType.BALANCED`; одна комната остаётся обычным `NORMAL` (один socks-outbound).
* `CoreConfigManager.handleBalancedResolvedOutbound` строит по outbound'у на комнату
  (`OlcOutbound` → `OlcRuntime.register` → свой порт) и balancer со стратегией `roundRobin`
  и общим для них selector'ом; tag профиля (`proxy`) переписывается на tag balancer'а
  (`balancer-main`) в routing-правилах и в DNS, как у `POLICYGROUP`. Это тот же код, что
  и для групп: тип плана выбирает только источник стратегии (группа — из
  `policyGroupType`, комнаты — всегда `roundRobin`: цель комнат - сложить их полосы, а не
  выбрать самую быструю).
* `OlcCompanion` поднимает по процессу на endpoint; готовность — по первому поднявшемуся
  listener'у (§2), так что одна комната, не вошедшая в конференцию, не валит сессию.
  Observability у `roundRobin` та же, что у группы: `fallbackTag` + observatory по
  `PREF_DELAY_TEST_URL`, исключают комнату, до которой проба не доходит. Интервал проб
  для комнат — свой, 30 с (`CoreConfigManager.BALANCED_OBSERVATORY_PROBE_INTERVAL`), а не
  общий групповой: ядро стартует **до** того, как комнаты подняли SOCKS-порт, поэтому
  первая проба у всех падает (`connection refused`) и до следующего тика Xray держит их
  вне ротации, отдавая весь трафик `fallbackTag` — первой комнате. С интервалом группы
  (3 мин) это давало минуты однокомнатного трафика и `ERR_NAME_NOT_RESOLVED` во всех
  приложениях, пока проба не пройдёт; с 30 с окно сокращается до ~30 с после коннекта
  (замер на телефоне: `dead` в 17:36:24 → `alive` в 17:36:55).

Ограничения, которые надо помнить:

* одно TCP-соединение не ускоряется - оно целиком уходит в один outbound;
* в группе или цепочке OLCRTC-профиль участвует одной комнатой (первой): член группы -
  это один outbound, а балансировка живёт только на выбранном/маршрутизируемом профиле;
* при одновременном старте двух комнат один join может получить
  `handshake: timeout` и уйти в переподключение (супервизор перезапускает
  процесс); в замерах помогал запуск с паузой 3-5 с;
* две комнаты - это два join'а, два KCP и два SOCKS-порта: CPU и батарея растут
  линейно, время готовности определяется самым быстрым join'ом (остальные догоняют);
* real-ping показывает задержку первой комнаты (§7);
* первые ~30 с после «Подключено» трафик идёт только через `fallbackTag` (первую комнату):
  ядро уже работает, а проба ещё не подтвердила остальные. Если первая комната в этот
  момент не поднялась, приложения получат ошибку до первой успешной пробы; лечится
  переносом старта ядра за готовность listener'ов — это правка жизненного цикла сервиса
  (старт ядра сейчас синхронный), отдельная задача.

Профили в группе (`POLICYGROUP`) остаются рабочим вариантом, когда комнаты должны быть
отдельными профилями (разные ключи/провайдеры/транспорты). Для этого и был ослаблен гейт
`profileReachesOutbound`: раньше член группы/цепочки обязан был иметь `server` = IP или
URL, а у OLCRTC там id комнаты, поэтому профили молча выпадали. Теперь для `EConfigType.OLCRTC`
проверяются комнаты и ключ, для остальных транспортов проверка прежняя, `CSQTT` по-прежнему
исключён (`admitsAsOutboundMember`). Покрыто `PolicyGroupMemberEndpointTest`.

### Клиентская опция `separate_control_track`

Приложение её **не** выставляет: `vp8:` содержит только `fps`/`batch_size`. Причины:

* поле есть только в пропатченном клиенте (`../olcrtc`), а `plugin-olcrtc/src/main/jniLibs`
  собираются локально (`*.so` в `.gitignore`), поэтому любой старый бинарник плагина падает
  на разборе YAML (`field separate_control_track not found in type config.VP8`) — профиль
  OLCRTC вообще не стартует;
* на стендовой проверке (эмулятор x86_64) data-plane не прошёл ни с опцией, ни без неё
  (сервер: `accept` есть, `traffic: … in=0 out=0`, отключение пира по liveness через ~3 мин;
  клиент: `WriteSample blocked` на секунды), то есть выигрыш от опции не подтверждён.

Включать её снова стоит только после проверки на телефоне и пересборки плагина под все ABI
(`compile-olcrtc.ps1 -Abis arm64-v8a,armeabi-v7a,x86,x86_64`), и тогда же — отдельным
коммитом/PR.
