# TrustTunnel — реестр швов (seams) в upstream-файлах

Назначение: при обновлении вслед за оригинальным v2rayNG сделать merge и затем механически
повторить перечисленные микроправки. Вся остальная логика фичи лежит в новых файлах пакета
`com.v2ray.ang.trusttunnel/` и в новых ресурсах/тестах — они конфликтов не дают.

Правила:
- Каждый шов помечен комментарием `// trusttunnel-proxy seam` (в XML — `<!-- trusttunnel-proxy seam -->`).
- Швы append-only: добавляем записи/ветки/поля, не переписываем существующие тела.
- Значение `EConfigType.TRUSTTUNNEL` стабильно навсегда (persisted int). Выбрано `111` —
  форк-локальный id вне диапазонов upstream (1..11) и форка (101..103, 110, 900).
- Не трогаем: `CoreConfigContextBuilder`, DTO `V2rayConfig`, шаблоны конфигов,
  `updateOutboundWithGlobalSettings`, `applyNaiveUdpRouting` (UDP-workaround гейтится на NAIVE;
  TrustTunnel туннелирует UDP сам). DNS/routing-билдеры не переписываем.

## Реестр

| # | Файл | Шов | Характер |
|---|------|-----|----------|
| 1 | `enums/EConfigType.kt` | `TRUSTTUNNEL(111, AppConfig.TRUSTTUNNEL)` — scheme `tt://`; `TtFmt.toUri` отдаёт query-часть, `shareConfig` prepend'ит protocolScheme | +1 запись enum |
| 2 | `AppConfig.kt` | `const val TRUSTTUNNEL = "tt://"` | +константа в блок схем |
| 3 | `dto/entities/ProfileItem.kt` | новые nullable-поля `ttAddresses/ttHostname/ttCustomSni/ttClientRandom/ttClientRandomAuthKey/ttTlsProfile/ttUpstreamProtocol/ttAntiDpi/ttSkipVerification/ttHasIpv6/ttCertificate/ttDnsUpstreams/ttSubscriptionUrl` | +поля (gson backward-compatible) |
| 4 | `handler/AngConfigManager.kt` | `configFmtParsers`: `AppConfig.TRUSTTUNNEL to TtFmt::parse`; `shareConfig`: ветка `EConfigType.TRUSTTUNNEL -> TtFmt.toUri(config)`; импорт TtFmt | +запись/ветка |
| 5 | `core/CoreOutboundBuilder.kt` | `convert`: `EConfigType.TRUSTTUNNEL -> TtOutbound.build(profileItem)`; импорт TtOutbound | +1 ветка dispatch |
| 6 | `core/CoreConfigManager.kt` | `getV2rayConfig`: `TtRuntime.reset()` рядом с `NaiveRuntime.reset()`; импорт TtRuntime | +1 хук |
| 7 | `core/CoreServiceManager.kt` | `launchCore`: `TtProcess.start(service)` перед `startLoop`; `stopCoreLoop`: `TtProcess.stop()`; импорт TtProcess | +2 хука |
| 8 | `service/RealPingWorkerService.kt` | `startRealPing`: ранняя ветка `EConfigType.TRUSTTUNNEL -> TtTestSupport.measureDelay(context, guid)`; импорт TtTestSupport | +1 ветка |
| 9 | `ui/mobile/main/MainActivity.kt` | `importManually`: `EConfigType.TRUSTTUNNEL.value -> Intent(this, ServerTrustTunnelActivity::class.java)`; `editServer`: `EConfigType.TRUSTTUNNEL -> ServerTrustTunnelActivity::class.java`; импорт | +2 ветки |
| 10 | `ui/mobile/main/component/MainImportMenu.kt` | `ImportMenuAction.TrustTunnel(...)` | +1 запись |
| 11 | `ui/mobile/server/ServerUiState.kt` | ctor-параметры + `var`-поля `tt*`; `toProfileItem`: `isTrustTunnel`, `username \|\| isTrustTunnel`, маппинг `tt*`; `fromProfileItem`: маппинг `tt*` | +поля/маппинг |
| 12 | `vm/UrlSchemeViewModel.kt` | `importFromIntent` ACTION_VIEW: ведущая ветка `uri?.scheme == "tt" -> source.dataString` (deep link без host; существующий when по host сохранён) | +1 ветка |
| 13 | `AndroidManifest.xml` | `<activity android:name=".ui.mobile.server.ServerTrustTunnelActivity">`; отдельный `<intent-filter>` схемы `tt` на `UrlSchemeActivity` (без host) | +1 activity, +1 filter |
| 14 | `res/values*/strings.xml` | `menu_item_import_config_manually_trusttunnel` + `server_lab_tt_*` (13 ключей) во всех 10 локалях | +ключи |

## Новые файлы (не дают конфликтов)
- `trusttunnel/TtPlugin.kt`, `trusttunnel/TtFmt.kt`, `trusttunnel/TtOptions.kt` (включая internal
  `TtConfig` — TOML-рендер), `trusttunnel/TtRuntime.kt`, `trusttunnel/TtOutbound.kt`,
  `trusttunnel/TtProcess.kt`, `trusttunnel/TtTestSupport.kt`
- `ui/mobile/server/ServerTrustTunnelActivity.kt`
- `app/src/test/java/com/v2ray/ang/trusttunnel/*` (`TtFmtTest`, `TtOutboundTest`, `TtRuntimeTest`,
  `TtConfigTest`)
- `docs/trusttunnel/DESIGN.md`, `docs/trusttunnel/SEAMS.md`

`TtOptions.kt` добавлен сверх контракта по образцу `NaiveOptions.kt` (маппинг полей + TOML-рендер,
тестируется `TtConfigTest`). `UrlSchemeViewModel`-шов (#12) необходим: один manifest-filter не
импортирует `tt://`, т.к. существующий обработчик принимает только host install-config/install-sub.

## Порядок повторного применения после merge upstream
1. Пройти таблицу сверху вниз, найти маркеры/якоря, восстановить утраченные швы.
2. Проверить, что upstream не переименовал точки dispatch (`convert`, `configFmtParsers`,
   `importManually`, `editServer`, `importFromIntent`). При переименовании — адаптировать шов,
   логику не менять.
3. Прогнать валидацию по AGENTS.md (lead).