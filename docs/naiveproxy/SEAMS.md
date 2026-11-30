# NaiveProxy — реестр швов (seams) в upstream-файлах

Назначение: при обновлении вслед за оригинальным v2rayNG сделать merge и затем механически
повторить перечисленные микроправки. Вся остальная логика фичи лежит в новых файлах пакета
`com.v2ray.ang.naive/` и в новых ресурсах/тестах — они конфликтов не дают.

Правила:
- Каждый шов помечен комментарием `// naive-proxy seam` (в XML — `<!-- naive-proxy seam -->`).
- Швы append-only: добавляем записи/ветки, не переписываем существующие тела.
- Значение `EConfigType.NAIVE` стабильно навсегда (persisted int). Выбрано `110` —
  форк-локальный id вне диапазонов upstream (1..11) и форка (101..103, 900).
- Не трогаем: `ProfileItem`, `CoreConfigContextBuilder`, DTO `V2rayConfig`, шаблоны конфигов,
  `updateOutboundWithGlobalSettings`. DNS/routing-билдеры не переписываем: naive-добавления —
  append-only gated-функции (шов #13).

## Реестр

| # | Файл | Шов | Характер |
|---|------|-----|----------|
| 1 | `enums/EConfigType.kt` | `NAIVE(110, "")` — protocolScheme пуст (схема зависит от транспорта, её эмитит NaiveFmt.toUri); импорт регистрирует обе схемы явно | +1 запись enum |
| 2 | `AppConfig.kt` | `const val NAIVE = "naive+https://"`; `const val NAIVE_QUIC = "naive+quic://"` | +константы в блок схем |
| 3 | `handler/AngConfigManager.kt` | `configFmtParsers`: `AppConfig.NAIVE to NaiveFmt::parse`, `AppConfig.NAIVE_QUIC to NaiveFmt::parse`; `shareConfig`: ветка `EConfigType.NAIVE -> NaiveFmt.toUri(config)`; импорт NaiveFmt | +записи/ветка |
| 4 | `core/CoreOutboundBuilder.kt` | `convert`: `EConfigType.NAIVE -> NaiveOutbound.build(profileItem)`; импорт NaiveOutbound | +1 ветка dispatch |
| 5 | `core/CoreConfigManager.kt` | `getV2rayConfig`: `NaiveRuntime.reset()` в начале try; импорт NaiveRuntime | +1 хук |
| 6 | `core/CoreServiceManager.kt` | `launchCore`: `NaiveProxy.startCompanion(service)` перед `startLoop`; `stopCoreLoop`: `NaiveProxy.stopCompanion()`; импорт NaiveProxy | +2 хука |
| 7 | `ui/mobile/server/ServerUiState.kt` | `toProfileItem`: `val isNaive = ...`; `username = if (isSocksOrHttp \|\| isNaive) ...`; `headers = if (isMasque \|\| isNaive) ...` | +3 микроправки |
| 8 | `ui/mobile/main/MainActivity.kt` | `importManually`: `EConfigType.NAIVE.value -> Intent(this, ServerNaiveActivity::class.java)`; `editServer`: `EConfigType.NAIVE -> ServerNaiveActivity::class.java`; импорт | +2 ветки |
| 9 | `ui/mobile/main/component/MainImportMenu.kt` | `ImportMenuAction.Naive(...)` | +1 запись |
| 10 | `AndroidManifest.xml` | `<activity android:name=".ui.mobile.server.ServerNaiveActivity">`. `<queries>` НЕ нужен: видимость пакетов уже даёт существующий `QUERY_ALL_PACKAGES` | +1 activity |
| 11 | `res/values*/strings.xml` | `menu_item_import_config_manually_naive` во всех 10 локалях; этап 2: `server_lab_naive_extra_headers/host_resolver/concurrency/concurrency_hint` во всех 10 локалях | +ключи |
| 12 | `service/RealPingWorkerService.kt` | `startRealPing`: ранняя ветка `EConfigType.NAIVE -> NaiveTestSupport.measureDelay(context, guid)`; импорт NaiveTestSupport | +1 ветка |
| 13 | `core/CoreConfigManager.kt` | `buildUnifiedConfig`: вызов `applyNaiveUdpRouting(naiveActive, remoteDns, v2rayConfig)` после `configureRootModeDns`; новая internal append-only функция `applyNaiveUdpRouting` (hijack 53 → dns-out, UDP-resolver → direct, catch-all udp → direct) | +1 вызов, +1 gated-функция |

## Новые файлы (не дают конфликтов)
- `naive/NaiveProxy.kt`, `naive/NaiveFmt.kt`, `naive/NaiveOptions.kt`, `naive/NaiveOutbound.kt`,
  `naive/NaiveRuntime.kt`, `naive/NaivePlugin.kt`, `naive/NaiveProcess.kt`, `naive/NaiveTestSupport.kt`
- `ui/mobile/server/ServerNaiveActivity.kt`
- `app/src/test/java/com/v2ray/ang/naive/*` (включая `NaiveRuntimeStageTest.kt`)
- `app/src/test/java/com/v2ray/ang/core/CoreConfigManagerNaiveUdpTest.kt`

Этап 2 меняет только внутренности пакета naive (capture/register в NaiveRuntime, NaiveCompanion
в NaiveProcess, делегирование в NaiveOutbound) — новых швов в upstream это не добавляет, кроме #12.
Фикс UDP/DNS на устройстве добавил шов #13 (gated-функция, не переписывает upstream-билдеры).

## Порядок повторного применения после merge upstream
1. Пройти таблицу сверху вниз, найти маркеры/якоря, восстановить утраченные швы.
2. Проверить, что upstream не переименовал точки dispatch (`convert`, `configFmtParsers`,
   `importManually`, `editServer`). При переименовании — адаптировать шов, логику не менять.
3. Прогнать валидацию по AGENTS.md.