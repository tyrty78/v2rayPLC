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
credentials не логируются. Readiness — TCP-probe локального SOCKS-порта с таймаутом **30 с**
(listener поднимается только после установки WebRTC-сессии; olcbox ждёт 60 с). stdout
дренируется и форвардится в logcat на уровне **WARN** (префикс `OLC:`).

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
`olcSeiFps`/`olcSeiBatch`/`olcSeiFrag`/`olcSeiAckMs` (Int?). `server`/`serverPort` —
display-only. Существующие поля НЕ переименованы; `duplicateIdentity()` включает новые (copy).

## 6. YAML-конфиг (`OlcConfig.render`)

`mode: cnc`; `auth.provider` (+`auth.token` если задан); `room.id`; `crypto.key`;
`net.transport` + `net.dns`; `socks.host: 127.0.0.1` + `socks.port`; секции `vp8:`/`sei:`
только для выбранного транспорта и только с заданными полями (остальное — дефолты CLI);
`data:` (приватный каталог); `debug: false`. Строки — YAML double-quoted с экранированием
`\`, `"`, управляющих символов. SOCKS user/pass не задаются (loopback-only listener).

## 7. Real-ping / speedtest

`RealPingWorkerService.startRealPing` для OLCRTC делегирует в `OlcTestSupport.measureDelay`
(изолированный capture + короткоживущий companion, как у TT). `startTcping` для OLCRTC
возвращает -1: прямого адреса у комнаты нет.

## 8. Валидация

JVM-тесты (JUnit Jupiter): `OlcFmtTest` (векторы из docs/uri.md + roundtrip + reject-ветки +
percent-кодек), `OlcConfigTest` (YAML), `OlcRuntimeTest` (staging/capture), `OlcOutboundTest`,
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