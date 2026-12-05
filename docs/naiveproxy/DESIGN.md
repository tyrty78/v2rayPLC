# NaiveProxy в v2rayNG — дизайн и архитектура

Статус: черновик реализации (этап 2). Код пишется по правилам корневого `AGENTS.md` и
`V2rayNG/app/src/main/java/com/v2ray/ang/service/AGENTS.md`.

## 1. Возможность

NaiveProxy — сетевой стек Chromium (C++). Ядро v2rayNG (`libv2ray`/AndroidLibXrayLite) — Go.
Вшить naive в ядро нельзя, поэтому naive работает **отдельным нативным процессом**, а Xray
остаётся маршрутизатором. Готовый плагин уже есть в чекауте naiveproxy: каталог `apk/`
(пакет `io.nekohasekai.sagernet.plugin.naive`) упаковывает исполняемый `naive` как `libnaive.so`
и отдаёт его по контракту SagerNet native-plugin. Это тот же плагин, что используют
Exclave / husi / NekoBox.

### Ключевое упрощение именно для v2rayNG
v2rayNG исключает **собственный пакет** из VPN
(`CoreVpnService.configurePerAppProxy` → `addDisallowedApplication(selfPackageName)` во всех ветках).
Дочерний процесс naive, запущенный из v2rayNG, наследует её UID → его трафик автоматически
минует tun. **Не нужны** protect-сокеты, передача fd через Unix-socket и патч нативной части
(в отличие от SagerNet/NekoBox, которые гонят трафик ядра через VPN и защищают upstream-fd).
Условие: запускать naive именно как дочерний процесс v2rayNG.

## 2. Путь трафика (VPN-режим)

```
Приложения -> TUN -> hev-socks5-tunnel -> SOCKS-inbound Xray
                                            |
                        routing / DNS / split-tunnel / правила / балансировка
                                            |
                  outbound "naive" = socks://127.0.0.1:<PORT>   (локальный хоп)
                                            |
                                 процесс naive (UID = v2rayNG)
                                            |  HTTPS/QUIC CONNECT, отпечаток Chrome
                                            v
                     фронт-сервер (Caddy forwardproxy / HAProxy) -> Интернет
```

Xray продолжает делать маршрутизацию, DNS, per-app, правила, группы/цепочки.
Naive — транспорт последнего хопа. Соединение Xray->naive идёт по loopback (через tun не
маршрутизируется). Upstream-сокеты naive минуют tun (UID исключён). Петли нет.

## 3. Структура проекта, дружественная к обновлению upstream

Форк уже сильно расходится с оригиналом (Compose,重构 core/). Цель — минимальная
«маржинальная дельта», которую добавляет фича.

### 3.1 Изолированный пакет новых файлов (ноль конфликтов)
`com.v2ray.ang.naive/`:
- `NaiveProxy.kt` — фасад фичи (единая точка входа для швов).
- `NaiveFmt.kt` — парсинг/сборка ссылок `naive+https://`, `naive+quic://`.
- `NaiveOptions.kt` — маппинг полей профиля в конфиг/аргументы naive.
- `NaiveOutbound.kt` — построение локального SOCKS-outbound; порт выделяет `NaiveRuntime.register`.
- `NaiveRuntime.kt` — staging endpoint'ов: глобальный scope (runtime) + thread-local capture
  (тесты); `register` выделяет порт и консолидирует одинаковые upstream'ы на один листенер.
- `NaivePlugin.kt` — обнаружение плагина (контракт ContentProvider).
- `NaiveProcess.kt` — `NaiveCompanion` (изолированный набор процессов, консолидация листенеров)
  + `NaiveProcess` (runtime-companion, привязан к жизненному циклу ядра).
- `NaiveTestSupport.kt` — замер задержки для NAIVE: изолированный capture + короткоживущий companion.
- UI: `ServerNaiveActivity.kt` (новый файл в `ui/mobile/server/`).
- Тесты: `app/src/test/java/com/v2ray/ang/naive/`.

Эти файлы upstream не трогает → конфликтов нет.

### 3.2 Крошечные append-only швы в существующих файлах
Каждый шов — 1–3 строки, делегирующие в пакет, помечены `// naive-proxy seam`.
Полный реестр — в `SEAMS.md`. Сводно:
1. `EConfigType` — +`NAIVE`.
2. `AppConfig` — +константы схем.
3. `AngConfigManager` — +запись парсера, +ветка `toUri`.
4. `CoreOutboundBuilder.convert` — +ветка dispatch.
5. `CoreServiceManager` — +хуки start/stop (без переписывания тела launchCore).
6. `MainActivity` — +ветки importManually/editServer.
7. `MainImportMenu` — +запись меню.
8. `AndroidManifest` — `<queries>` + `<activity>`.
9. строки — новые ключи `naive_*` во всех локалях.

### 3.3 Не трогаем волатильные внутренности
- `ProfileItem` не меняем: переиспользуем существующие поля (см. §5).
- Никаких правок DNS/routing-билдеров, `CoreConfigContextBuilder`, DTO `V2rayConfig`, шаблонов.
- Координация порта/спеки — целиком в `NaiveRuntime` внутри пакета.
- Mux не трогаем: outbound.protocol = `socks`, а `updateOutboundWithGlobalSettings` уже
  отключает mux для socks.

### 3.4 Обновление вслед за upstream
Merge upstream → повторное применение ~9 микропатчей по `SEAMS.md` (механически, по маркерам).
Альтернативы (отдельный Gradle-модуль; только CUSTOM_OUTBOUND без нового типа) рассмотрены
и отклонены: модуль усложняет сборку, а CUSTOM_OUTBOUND ухудшает UX и всё равно требует
хуков жизненного цикла и импорта. Выделенный тип повторяет уже принятый в форке паттерн
MASQUE/HYSTERIA2 — те же места швов.

## 4. Контракт плагина (факты из naiveproxy/apk)

| Элемент | Значение |
|---|---|
| Пакет / authority | `io.nekohasekai.sagernet.plugin.naive` / `...naive.BinaryProvider` |
| Action обнаружения | `io.nekohasekai.sagernet.plugin.ACTION_NATIVE_PLUGIN` |
| Meta-data id | `io.nekohasekai.sagernet.plugin.id = "naive-plugin"` |
| Получение пути | `call("sagernet:getExecutable")` -> `EXTRA_ENTRY` = `nativeLibraryDir/libnaive.so` |
| Исполняемость | `installLocation="internalOnly"` + `extractNativeLibs` (`useLegacyPackaging=true`) |
| Интерфейс бинарника | `naive` CLI: `--listen`, `--proxy` (https/quic), `--insecure-concurrency`, `--extra-headers`, `--host-resolver-rules`, `--log`, `config.json` |

Для Android 11+ нужен `<queries>` в манифесте v2rayNG (package visibility).

Плагин собирается не в этом репозитории, поэтому `NativePluginTrust` (`com.v2ray.ang.core`)
принимает только закреплённый пакет и закреплённый сертификат автора
(`NAIVE_CERT_SHA256`, `CN=klzgrad`), а также путь внутри `nativeLibraryDir` этого пакета.
При смене ключа автора отпечаток обновляется вручную — порядок описан в `docs/SECURITY.md`.

## 5. Маппинг полей профиля (без правок ProfileItem)

| Поле ProfileItem | Смысл для NaiveProxy |
|---|---|
| `server`, `serverPort` | адрес и порт фронт-сервера |
| `username`, `password` | basic-auth forwardproxy |
| `network` | транспорт upstream: `"quic"` -> `quic://`, иначе `https://` |
| `headers` | extra-headers (CRLF-separated) |
| `host` | host-resolver-rules (`MAP host ip`) |
| `mode` | insecure-concurrency (строка-число) |
| `insecure` | не поддерживается naive (валидация через Chrome/system store) — предупреждение |

Маппинг confined в пакете naive; другие протоколы эти поля не интерпретируют для NAIVE-профилей.

## 6. Жизненный цикл и порт

Порядок в `CoreServiceManager.launchCore`:
1. `getV2rayConfig` — при построении `NaiveOutbound` выделяет свободный loopback-порт
   (`Utils.findRandomFreePort`), записывает спеку в `NaiveRuntime`, эмитит SOCKS-outbound.
2. Хук `NaiveProxy.startCompanion()` — поднимает процесс(ы) naive по записанным спекам,
   ждёт готовности листенера; при ошибке — исключение (чистый abort существующим try/catch).
3. `coreController.startLoop`.

`stopCoreLoop` — хук `NaiveProxy.stopCompanion()`. `reloadCore` покрыт через `launchCore`.
Naive — ресурс, общий для режимов → владелец в shared lifecycle layer (core/), делегирование
в пакет. Соблюдаются инварианты service/AGENTS.md (foreground до setup, собственные scope,
идемпотентный старт, порядок teardown, авторитет daemon-процесса).

## 6a. Замер задержки (real-ping / speedtest)

`RealPingWorkerService.startRealPing` для NAIVE делегирует в `NaiveTestSupport.measureDelay`:
1. `NaiveRuntime.capture { getV2rayConfig4Speedtest(...) }` — строит тестовый конфиг в
   изолированном thread-local scope, возвращая staged endpoint'ы. Параллельные тесты разных
   узлов не делят staging и не трогают runtime-companion.
2. `NaiveCompanion.start` поднимает короткоживущий процесс(ы) naive, ждёт готовности.
3. `CoreNativeManager.measureOutboundDelay` замеряет задержку через локальный SOCKS-хоп.
4. `companion.close()` уничтожает процессы и конфиги (finally).

TCP-precheck (`socketConnectTime`) для NAIVE пропускается: QUIC — UDP, TCP-пинг до сервера
не показателен. `startTcping` (onlyTcp) для NAIVE идёт общим путём (TCP-доступность сервера).

## 6b. Консолидация листенеров

naive принимает массив `listen` и позиционно-сопоставленный массив `proxy` (USAGE.txt).
`NaiveCompanion` группирует endpoint'ы по process-global опциям (extra-headers,
host-resolver-rules, insecure-concurrency) и запускает один процесс на группу с массивами
listen/proxy. Endpoint'ы с разными глобальными опциями — отдельные процессы. `NaiveRuntime.register`
дополнительно объединяет полностью одинаковые upstream'ы (proxy URL + опции) на один порт.

## 6c. UDP и DNS при naive

`CoreConfigManager.applyNaiveUdpRouting` (шов #13) включается, когда primary-цепочка outbound'ов
содержит NAIVE, и не зависит от тумблера «локальный DNS»:
1. Hijack порта 53 (inbound socks/tun) в `dns-out` — DNS-модуль ядра сам отвечает приложениям;
   сырой UDP не попадает в naive-хоп.
2. Upstream DNS-модуля через proxy только по TCP-транспорту (DoH/DoT; дефолт
   `https://cloudflare-dns.com/dns-query`). Если пользователь задал UDP-резолвер (чистый IP,
   `udp://`, `quic://`, localhost), inbound `dns-module` маршрутизируется в direct.
3. Остальной UDP (QUIC/HTTP3 и т.п.) — catch-all правилом в direct в конце списка;
   пользовательские правила добавлены раньше и сохраняют приоритет.

Без этого Chrome не открывал сайты на устройстве: в логе бесконечные ретраи
`udp:1.1.1.1:53 [socks >> proxy]`, тогда как TCP через naive работал.

## 7. Ограничения и риски

- **UDP**: naive туннелирует TCP через HTTP CONNECT; UDP-датаграммы приложений через naive-хоп
  не пойдут. При активном naive UDP маршрутизируется в direct, DNS hijack'ается в DNS-модуль
  ядра (§6c). Подтверждено на устройстве. (Транспорт `quic://` к серверу — отдельная вещь, работает.)
- **ABI** v2rayNG и плагина должны совпадать.
- **Package visibility** (Android 11+), запуск чужого `nativeLibraryDir` (разрешён, W^X ок).
- **Жизненный цикл процесса**: гарантированное уничтожение при stop/revoke/crash, без «сирот»,
  гонка выделения порта, probe готовности до старта ядра.
- **Учётные данные**: передавать через `config.json` в `filesDir` с ограниченными правами,
  не через argv; логирование с редактацией секретов (правило AGENTS.md).
- **Сертификаты**: naive использует Chrome/системный trust store; `allowInsecure` у naive нет.
- **Синхронизация версий**: отпечаток naive должен совпадать с актуальным Chrome.
- **Root-режим**: трафик перенаправляется iptables, а не self-exclusion VPN. Upstream-сокеты
  naive могут потребовать исключения (fwmark/uid) в root-правилах, иначе возможна петля.
  VPN и proxy-only режимы покрыты (self-exclusion / отсутствие tun). Root — проверить на устройстве.
- **Speedtest / real-ping** для NAIVE покрыты (§6a): изолированный companion через
  `NaiveTestSupport`, без влияния на runtime-соединение. Проверить на устройстве.
- **Консолидация** (§6b): один процесс на группу одинаковых глобальных опций; смешение
  https/quic по позициям массива proxy проверить на устройстве.

## 8. Этапы

- Этап 0 (spike): вручную запустить бинарник плагина, захардкодить SOCKS-outbound, проверить
  на устройстве проход трафика и отсутствие петли.
- Этап 1: обнаружение плагина + жизненный цикл + профиль NAIVE + outbound + минимальный UI.
- Этап 2 (реализован): speedtest/real-ping через изолированный companion, расширенные опции
  в UI (extra-headers / host-resolver-rules / insecure-concurrency), консолидация листенеров,
  тесты staging/capture. Ссылки/подписки и локализация меню — с этапа 1.
- Этап 3 (опц.): fallback со встроенным бинарником, тонкая полировка UX.

## 9. Валидация

Окружение агента настраивается на диске F (JDK 21, Android SDK/NDK, сабмодули, готовый
`libv2ray.aar` с релиза AndroidLibXrayLite, hev `.so` через WSL). Команды:
- `:app:testPlaystoreDebugUnitTest`
- `:app:compilePlaystoreDebugKotlin`
- `:app:assemblePlaystoreDebug` (манифест/ресурсы/упаковка) → APK для проверки на телефоне.
- сценарии жизненного цикла сервиса и real-ping — эмулятор/устройство.