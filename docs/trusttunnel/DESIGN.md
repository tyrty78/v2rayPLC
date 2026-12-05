# TrustTunnel — дизайн интеграции в v2rayPLC

Интеграция выполнена ПОЛНОСТЬЮ по аналогии с NaiveProxy (`com.v2ray.ang.naive`). Вся логика фичи
лежит в новом пакете `com.v2ray.ang.trusttunnel/`; upstream-файлы получают только append-only швы
с маркером `// trusttunnel-proxy seam` (в XML `<!-- trusttunnel-proxy seam -->`). Реестр швов —
`docs/trusttunnel/SEAMS.md`.

## 1. Архитектура

```
Xray core ──socks──> 127.0.0.1:<stagedPort> ──> TrustTunnel CLI (libttclient.so --config <toml>)
                                                  │  TLS (http2/http3, mimicry) + UDP
                                                  └──> endpoint addresses
```

* `TtPlugin` обнаруживает отдельно установленный SagerNet-совместимый плагин.
* `TtRuntime` staging локальных портов (global scope + thread-local capture для real-ping).
* `TtOutbound` строит socks-outbound на loopback:stagedPort для Xray.
* `TtOptions` маппит `ProfileItem` → `TtEndpoint`; `TtConfig` рендерит TOML CLI-конфига.
* `TtCompanion`/`TtProcess` поднимают/останавливают процессы (один процесс на endpoint).
* `TtFmt` парсит/кодирует deep-link `tt://`.
* `TtTestSupport` изолированный замер задержки (real-ping).

## 2. Контракт плагина (зеркалит NaivePlugin)

Плагин-пакет: `com.v2ray.ang.plc.plugin.trusttunnel`; исполняемый ELF `libttclient.so` в его
`nativeLibraryDir`. Обнаружение — тот же SagerNet-контракт:

* экспортированный `ContentProvider` с action `io.nekohasekai.sagernet.plugin.ACTION_NATIVE_PLUGIN`;
* meta-data `io.nekohasekai.sagernet.plugin.id` = **`trusttunnel-plugin`**;
* call `sagernet:getExecutable` → `EXTRA_ENTRY` (`io.nekohasekai.sagernet.plugin.EXTRA_ENTRY`) с
  абсолютным путём к бинарнику; проверяется `File.canExecute()`.

Перед обращением к провайдеру `NativePluginTrust` (пакет `com.v2ray.ang.core`) проверяет
пакет-владельца `com.v2ray.ang.plc.plugin.trusttunnel`, совпадение подписи с подписью приложения и
то, что возвращённый путь лежит в `nativeLibraryDir` этого пакета (`docs/SECURITY.md`).

Видимость пакетов на Android 11+ уже обеспечена существующим `QUERY_ALL_PACKAGES` — `<queries>` не
нужен. Нативный бинарник и плагин-APK — §9.

Запуск: `ProcessBuilder(executable, "--config", <toml>)` в нашем процессе (same UID). Self-exclusion
VPN покрывает дочерние процессы — защита сокетов не требуется. TOML пишется в `filesDir`
(`trusttunnel-<port>.toml`); credentials не логируются (правило AGENTS.md). Readiness — TCP-probe
локального SOCKS-порта; stdout дренируется и форвардится в logcat на уровне **WARN** (дефолтный
уровень логов приложения — warning, а LogUtil фильтрует INFO при этой настройке — строки клиента
должны быть видны без смены настройки; префикс `TT:`); при ошибке частичный набор процессов
уничтожается.

**CA-стор Android.** Клиент проверяет сертификат endpoint'а через `tls_verify_cert`; встроенный
`tls_create_ca_store()` пробует Linux-пути (`/etc/ssl/...`), которых на Android нет — без внешней
подпитки верификация публично-доверенного endpoint'а всегда падает, клиент выходит, и Xray получает
«closed pipe». Поэтому `TtCompanion.start` экспортирует платформенный стор `AndroidCAStore`
(системные + пользовательские CA, включая Conscrypt APEX на Android 14+) в
`filesDir/trusttunnel-ca-bundle.pem` (атомарно: tmp+rename) и передаёт путь через env
`SSL_CERT_FILE` — его `tls_create_ca_store()` читает в первую очередь. Pinned-сертификат
(`certificate`) и `skip_verification` обрабатываются самим клиентом и в бандле не нуждаются.

## 3. Отличия от naive

| Аспект | naive | TrustTunnel |
|---|---|---|
| UDP | не туннелирует (TCP-only HTTP CONNECT); нужен `applyNaiveUdpRouting` | **туннелирует UDP сам** — UDP-workaround НЕ добавляется; `applyNaiveUdpRouting` остаётся гейтом на NAIVE |
| Процессы | консолидация одинаковых upstream в один процесс (массивы listen/proxy) | **один процесс на endpoint**, без консолидации; `TtRuntime.register` всегда даёт свежий порт |
| Share-формат | `naive+https://` / `naive+quic://` (userInfo) | `tt://?<base64url-no-pad TLV>` (RFC 9000 varint) |
| Конфиг процесса | JSON | TOML (`[endpoint]` + `[listener.socks]`, без `[listener.tun]`) |
| protocolScheme | пуст (схема зависит от транспорта) | `tt://`; `TtFmt.toUri` отдаёт query-часть, `shareConfig`.prepend |

## 4. Deep-link `tt://` (спека v2)

Источник: `TrustTunnel/TrustTunnel v1.3.1-rc.1 DEEP_LINK.md`. Payload = TLV, Tag и Length — TLS
varint (2 MSB первого байта задают длину 1/2/4/8, big-endian). Base64url без padding.

Теги: `0x00` version VarInt (default 0, max supported 2, выше — reject); `0x01` hostname;
`0x02` addresses (ПОВТОРЯЕТСЯ, +1 адрес); `0x03` custom_sni; `0x04` has_ipv6 Bool (default true);
`0x05` username; `0x06` password; `0x07` skip_verification Bool (default false); `0x08` certificate
Bytes (конкатенация DER → при импорте PEM); `0x09` upstream_protocol Byte (1=http2, 2=http3, default
http2); `0x0A` anti_dpi Bool; `0x0B` client_random_prefix String `prefix[/mask]`; `0x0C` name;
`0x0D` dns_upstreams String[]; `0x0E` subscription_url (https:// обязателен, иначе reject);
`0x0F` client_random_auth_key; `0x10` tls_profile Byte (0..6 = chrome/chrome_canary/safari/firefox/
okhttp/openssl/boringssl; неизвестное — REJECT).

Правила: неизвестные теги игнорируются; дубликаты (кроме `0x02`) — последний выигрывает;
обязательные hostname/addresses/username/password при отсутствии subscription_url — reject;
subscription-only payload (только `0x00`+`0x0E`) принимается. Энкодер эмитит version=2.

Реализация (`TtFmt`): собственные pure-Kotlin кодеки base64url/standard-base64 и TLS-varint —
JVM-тестируемо и не зависит от `android.util.Base64`/desugaring (minSdk 24). DER→PEM разбивает
конкатенацию DER-последовательностей (парсинг длины SEQUENCE) и оборачивает каждую в
`-----BEGIN/END CERTIFICATE-----` (64-символьные строки). PEM→DER — обратная конкатенация.

Консервативные reject сверх спеки (документировано): неизвестный байт `upstream_protocol` и
некорректный байт Bool (не 0/1) тоже отклоняются, чтобы не порождать невалидный TOML.

## 5. Маппинг ProfileItem (новые nullable-поля, backward-compatible gson)

Переиспользуются: `username`/`password` (credentials), `server`/`serverPort` (первый адрес —
display/tcping), `remarks` (name). Новые поля:

* `ttAddresses` — **канонически comma-separated** список `address:port` (newline тоже принимается
  на входе; выбор задокументирован). Пустой список → fallback `server:serverPort`.
* `ttHostname`, `ttCustomSni`, `ttClientRandom`, `ttClientRandomAuthKey`,
* `ttTlsProfile` (имя; default chrome), `ttUpstreamProtocol` (http2/http3; default http2),
* `ttAntiDpi`/`ttSkipVerification`/`ttHasIpv6` (Boolean?), `ttCertificate` (PEM),
* `ttDnsUpstreams` (comma-separated), `ttSubscriptionUrl`.

Существующие поля НЕ переименованы. `duplicateIdentity()` включает новые поля (copy).

## 6. TOML-конфиг (`TtConfig.render`)

Top-level: `loglevel="info"`, `vpn_mode="general"`, `killswitch_enabled=false`,
`post_quantum_group_enabled=true`, `exclusions=[]`. `[endpoint]`: hostname, addresses (массив),
has_ipv6 (default true), username, password, client_random/client_random_auth_key (если заданы),
skip_verification (default false), certificate (PEM multiline через `"""`), upstream_protocol,
tls_profile, anti_dpi (default false), custom_sni, dns_upstreams, name. `[listener.socks]`
`address="127.0.0.1:<port>"`. Секция `[listener.tun]` НЕ пишется (tun владеет v2rayNG).
TOML basic-строки экранируют `\`, `"`, управляющие символы; PEM — multiline basic string.

## 7. Real-ping / speedtest

`RealPingWorkerService.startRealPing` для TRUSTTUNNEL делегирует в `TtTestSupport.measureDelay`:
`TtRuntime.capture { getV2rayConfig4Speedtest }` → изолированный `TtCompanion.start` →
`CoreNativeManager.measureOutboundDelay` → `companion.close()` (finally). TCP-precheck пропускается
(ранняя ветка), как у naive. Параллельные тесты не делят staging и не трогают runtime-companion.

## 8. Валидация

JVM-тесты (JUnit Jupiter): `TtFmtTest` (фиксированные векторы + roundtrip + reject-ветки + DER→PEM),
`TtOutboundTest`, `TtRuntimeTest` (staging/capture, без консолидации), `TtConfigTest` (TOML),
`TtCaBundleTest` (экспорт CA-стора в PEM: все доверенные записи, пропуск key-entries, пустой стор).
Векторы сгенерированы Python-скриптом по спеке (`make-tt-vectors.py`).

JVM-валидация: `:app:testPlaystoreDebugUnitTest` — 233/233 (включая 30 TT-тестов),
`:app:compilePlaystoreDebugKotlin` и `:app:assemblePlaystoreDebug` — зелёные.
Сценарии жизненного цикла сервиса (start/stop/reload/handover в VPN/proxy-only/root) и real-ping на
устройстве — **Not run** (требуют телефона; JVM/APK их не заменяют).

## 9. Нативный бинарник и плагин-APK

Upstream CLI (`trusttunnel_client`) **не компилируется для Android как есть**: его main включает
Rust `client-ffi` (setup wizard / export deeplink), который upstream CMake гейтит `NOT ANDROID`.
Android-адаптер upstream обходится без него (JNI `lib.cpp`). Поэтому бинарник плагина — наш
минимальный `plugin-trusttunnel/native/tt_socks_main.cpp`: только публичный C++ API
(`vpnlibs_trusttunnel`), путь `run_client()` минус wizard/deeplink/Windows-service;
`AutoNetworkMonitor` и `set_system_dns` пропущены (как в Android-адаптере). Сабмодуль
`TrustTunnelClient` не модифицируется; upstream-таргеты остаются `EXCLUDE_FROM_ALL`.

Отличие от `run_client()`: `ConnectOptions.fall_into_recovery = true` (CLI использует `false`).
Хост-ядро (v2rayPLC) остаётся «подключённым», пока жив процесс; выход по первой транзиентной
ошибке оставлял бы Xray на мёртвом SOCKS-хопе («closed pipe») до ручного рестарта. С recovery
процесс переживает транзиентные сбои и переподключается сам; ошибки/ожидание recovery логируются
на INFO (`Waiting recovery: ...`), фатальный `Disconnected with error: <code> <text>` — тоже.
Верификация сертификата endpoint'а обеспечивается CA-бандлом через `SSL_CERT_FILE` (§2).

Сборка (тулчейн на F:, по образцу compile-hevtun.sh):
1. `bootstrap-trusttunnel.ps1` — экспорт кастомных Conan-рецептов AdGuard (dns-libs,
   native_libs_common) через Git-bash (`export_conan.sh`); Windows-порт
   `scripts/bootstrap_conan_deps.py`.
2. `compile-trusttunnel.ps1 [-Abis ...]` — CMake+Ninja с NDK-toolchain; Conan-зависимости
   (BoringSSL, quiche/Rust через cargo-ndk, libevent, …) собираются в `F:\Conan2`; таргет
   `tt_socks` линкуется против `vpnlibs_trusttunnel`; нестрипнутый ELF сохраняется в
   `F:\tt-symbols\<abi>\` для символизации, а в
   `plugin-trusttunnel/src/main/jniLibs/<abi>/libttclient.so` копируется версия,
   очищенная `llvm-strip --strip-unneeded` (~80 МБ debug-инфо на ABI иначе вызывают
   OutOfMemoryError в AGP `packageDebug` при дефолтном heap).
3. Плагин-APK: `plugin-trusttunnel/` (com.android.application, Java-провайдер
   `NativePluginProvider`, SagerNet-контракт); собирается тем же gradlew:
   `gradlew.bat -p ..\plugin-trusttunnel assembleDebug`.

Хост-линкер для Rust build-scripts: WinLibs GCC (`F:\WinLibs`), тулчейн
`1.95-x86_64-pc-windows-gnu` (RUSTUP_HOME/CARGO_HOME на F:); cargo-ndk — prebuilt.