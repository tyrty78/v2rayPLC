# OpenFlux — реестр швов (seams) в upstream-файлах

Назначение: при обновлении вслед за оригинальным v2rayNG сделать merge и затем механически
повторить перечисленные микроправки. Вся остальная логика фичи лежит в новых файлах пакета
`com.v2ray.ang.openflux/` и в новых ресурсах/тестах — они конфликтов не дают.

Правила:
- Каждый шов помечен комментарием `// openflux-proxy seam` (в XML — `<!-- openflux-proxy seam -->`).
- Швы append-only: добавляем записи/ветки/поля, не переписываем существующие тела.
- Значение `EConfigType.OPENFLUX` стабильно навсегда (persisted int). Выбрано `114` —
  форк-локальный id вне диапазонов upstream (1..11) и форка (101..103, 110..113, 900).

## Реестр

| # | Файл | Шов | Характер |
|---|------|-----|----------|
| 1 | `enums/EConfigType.kt` | `OPENFLUX(114, AppConfig.OPENFLUX)` — scheme `openflux://` | +1 запись enum |
| 2 | `AppConfig.kt` | `const val OPENFLUX = "openflux://"` | +константа в блок схем |
| 3 | `dto/entities/ProfileItem.kt` | новые nullable-поля `ofTransport/ofUrl/ofKey` | +поля (gson backward-compatible) |
| 4 | `handler/AngConfigManager.kt` | `configFmtParsers`: `AppConfig.OPENFLUX to OfFmt::parse`; `shareConfig`: ветка `EConfigType.OPENFLUX -> OfFmt.toUri(config)`; импорт OfFmt | +запись/ветка |
| 5 | `core/CoreOutboundBuilder.kt` | `convert`: `EConfigType.OPENFLUX -> OfOutbound.build(profileItem)`; импорт OfOutbound | +1 ветка dispatch |
| 6 | `core/CoreConfigManager.kt` | `getV2rayConfig`: `OfRuntime.reset()` рядом с `OlcRuntime.reset()`; импорт OfRuntime | +1 хук |
| 7 | `core/CoreConfigContextBuilder.kt` | `profileReachesOutbound`: для OPENFLUX проверяются `ofUrl`, а для `direct` ещё и ключ; импорт OfOptions | гейт уточнён |
| 8 | `core/CoreServiceManager.kt` | `launchCore`: `OfProcess.start(service) { … }` перед `startLoop`; `stopCoreLoop`: `OfProcess.stop()`; импорт OfProcess | +2 хука |
| 9 | `service/RealPingWorkerService.kt` | `startRealPing`: ветка `EConfigType.OPENFLUX -> OfTestSupport.measureDelay(context, guid)`; `startTcping`: ранний -1; импорт OfTestSupport | +2 ветки |
| 10 | `ui/mobile/main/MainActivity.kt` | `importManually`: `EConfigType.OPENFLUX.value -> Intent(this, ServerOpenFluxActivity::class.java)`; `editServer`: `EConfigType.OPENFLUX -> ServerOpenFluxActivity::class.java`; импорт | +2 ветки |
| 11 | `ui/mobile/main/component/MainImportMenu.kt` | `ImportMenuAction.OpenFlux(...)` | +1 запись |
| 12 | `ui/mobile/server/ServerUiState.kt` | ctor-параметры + `var`-поля `of*`; `toProfileItem`: `isOpenFlux`, `server = OfOptions.displayServer(ofTransport, ofUrl)`, маппинг `of*`; `fromProfileItem`: маппинг `of*`; импорт OfOptions | +поля/маппинг |
| 13 | `vm/UrlSchemeViewModel.kt` | `importFromIntent` ACTION_VIEW: в условие схем добавлен `openflux` | расширение условия |
| 14 | `AndroidManifest.xml` | `<activity android:name=".ui.mobile.server.ServerOpenFluxActivity">`; отдельный `<intent-filter>` схемы `openflux` на `UrlSchemeActivity` (без host) | +1 activity, +1 filter |
| 15 | `res/values*/strings.xml` | `menu_item_import_config_manually_openflux` + `server_lab_of_transport`/`server_lab_of_url`/`server_lab_of_key`/`server_lab_of_key_hint` во всех 11 локалях | +5 ключей |

## Новые файлы (не дают конфликтов)

- `openflux/OfPlugin.kt`, `OfOptions.kt`, `OfRuntime.kt`, `OfOutbound.kt`, `OfProcess.kt`,
  `OfFmt.kt`, `OfTestSupport.kt`
- `ui/mobile/server/ServerOpenFluxActivity.kt`
- `app/src/test/java/com/v2ray/ang/openflux/*` (`OfFmtTest`, `OfOptionsTest`, `OfRuntimeTest`,
  `OfOutboundTest`)
- `plugin-openflux/` (APK-плагин), `compile-openflux.ps1`
- `docs/openflux/DESIGN.md`, `docs/openflux/SEAMS.md`

Серверная часть живёт в соседнем репозитории OpenFlux (`--exit-socks`), см.
`docs/openflux/DESIGN.md` §6.

## Порядок повторного применения после merge upstream

1. Пройти таблицу сверху вниз, найти маркеры/якоря, восстановить утраченные швы.
2. Проверить, что upstream не переименовал точки dispatch (`convert`, `configFmtParsers`,
   `importManually`, `editServer`, `importFromIntent`, `profileReachesOutbound`,
   `launchCore`, `stopCoreLoop`, `startRealPing`, `startTcping`). При переименовании —
   адаптировать шов, логику не менять.
3. Прогнать валидацию по AGENTS.md (lead).
