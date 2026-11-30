# OlcRTC — реестр швов (seams) в upstream-файлах

Назначение: при обновлении вслед за оригинальным v2rayNG сделать merge и затем механически
повторить перечисленные микроправки. Вся остальная логика фичи лежит в новых файлах пакета
`com.v2ray.ang.olcrtc/` и в новых ресурсах/тестах — они конфликтов не дают.

Правила:
- Каждый шов помечен комментарием `// olcrtc-proxy seam` (в XML — `<!-- olcrtc-proxy seam -->`).
- Швы append-only: добавляем записи/ветки/поля, не переписываем существующие тела.
- Значение `EConfigType.OLCRTC` стабильно навсегда (persisted int). Выбрано `112` —
  форк-локальный id вне диапазонов upstream (1..11) и форка (101..103, 110, 111, 900).
- Единственное изменение существующего шва: гейт `applyNaiveUdpRouting` (naive-proxy seam)
  расширен с `== NAIVE` на `isTcpOnlyProxyType(...)` (NAIVE || OLCRTC) — olcrtc TCP-only.
  Сам `applyNaiveUdpRouting` не переписан.

## Реестр

| # | Файл | Шов | Характер |
|---|------|-----|----------|
| 1 | `enums/EConfigType.kt` | `OLCRTC(112, AppConfig.OLCRTC)` — scheme `olcrtc://`; `OlcFmt.toUri` отдаёт часть после схемы, `shareConfig` prepend'ит protocolScheme | +1 запись enum |
| 2 | `AppConfig.kt` | `const val OLCRTC = "olcrtc://"` | +константа в блок схем |
| 3 | `dto/entities/ProfileItem.kt` | новые nullable-поля `olcAuth/olcTransport/olcRoom/olcKey/olcToken/olcDns/olcVp8Fps/olcVp8Batch/olcSeiFps/olcSeiBatch/olcSeiFrag/olcSeiAckMs` | +поля (gson backward-compatible) |
| 4 | `handler/AngConfigManager.kt` | `configFmtParsers`: `AppConfig.OLCRTC to OlcFmt::parse`; `shareConfig`: ветка `EConfigType.OLCRTC -> OlcFmt.toUri(config)`; импорт OlcFmt | +запись/ветка |
| 5 | `core/CoreOutboundBuilder.kt` | `convert`: `EConfigType.OLCRTC -> OlcOutbound.build(profileItem)`; импорт OlcOutbound | +1 ветка dispatch |
| 6 | `core/CoreConfigManager.kt` | `getV2rayConfig`: `OlcRuntime.reset()` рядом с `TtRuntime.reset()`; гейт `applyNaiveUdpRouting` через новый internal `isTcpOnlyProxyType` (NAIVE \|\| OLCRTC); импорт OlcRuntime | +1 хук, +helper, гейт расширен |
| 7 | `core/CoreServiceManager.kt` | `launchCore`: `OlcProcess.start(service)` перед `startLoop`; `stopCoreLoop`: `OlcProcess.stop()`; импорт OlcProcess | +2 хука |
| 8 | `service/RealPingWorkerService.kt` | `startRealPing`: ранняя ветка `EConfigType.OLCRTC -> OlcTestSupport.measureDelay(context, guid)`; `startTcping`: ранний -1 для OLCRTC; импорт OlcTestSupport | +2 ветки |
| 9 | `ui/mobile/main/MainActivity.kt` | `importManually`: `EConfigType.OLCRTC.value -> Intent(this, ServerOlcActivity::class.java)`; `editServer`: `EConfigType.OLCRTC -> ServerOlcActivity::class.java`; импорт | +2 ветки |
| 10 | `ui/mobile/main/component/MainImportMenu.kt` | `ImportMenuAction.Olc(...)` | +1 запись |
| 11 | `ui/mobile/server/ServerUiState.kt` | ctor-параметры + `var`-поля `olc*`; `toProfileItem`: `isOlc`, маппинг `olc*`; `fromProfileItem`: маппинг `olc*` | +поля/маппинг |
| 12 | `vm/UrlSchemeViewModel.kt` | `importFromIntent` ACTION_VIEW: ветка `uri?.scheme == "tt" \|\| "olcrtc" -> source.dataString` (deep link без host) | расширение условия |
| 13 | `AndroidManifest.xml` | `<activity android:name=".ui.mobile.server.ServerOlcActivity">`; отдельный `<intent-filter>` схемы `olcrtc` на `UrlSchemeActivity` (без host) | +1 activity, +1 filter |
| 14 | `res/values*/strings.xml` | `menu_item_import_config_manually_olcrtc` + `server_lab_olc_*` (12 ключей) во всех 10 локалях | +ключи |

## Новые файлы (не дают конфликтов)
- `olcrtc/OlcPlugin.kt`, `olcrtc/OlcFmt.kt`, `olcrtc/OlcOptions.kt` (включая internal
  `OlcConfig` — YAML-рендер), `olcrtc/OlcRuntime.kt`, `olcrtc/OlcOutbound.kt`,
  `olcrtc/OlcProcess.kt`, `olcrtc/OlcTestSupport.kt`
- `ui/mobile/server/ServerOlcActivity.kt`
- `app/src/test/java/com/v2ray/ang/olcrtc/*` (`OlcFmtTest`, `OlcConfigTest`, `OlcRuntimeTest`,
  `OlcOutboundTest`), `core/CoreConfigManagerTcpOnlyGateTest.kt`
- `plugin-olcrtc/` (APK-плагин), `compile-olcrtc.ps1`
- `docs/olcrtc/DESIGN.md`, `docs/olcrtc/SEAMS.md`

## Порядок повторного применения после merge upstream
1. Пройти таблицу сверху вниз, найти маркеры/якоря, восстановить утраченные швы.
2. Проверить, что upstream не переименовал точки dispatch (`convert`, `configFmtParsers`,
   `importManually`, `editServer`, `importFromIntent`, `applyNaiveUdpRouting`).
   При переименовании — адаптировать шов, логику не менять.
3. Прогнать валидацию по AGENTS.md (lead).