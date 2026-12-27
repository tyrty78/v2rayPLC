![v2rayPLC](v2rayplc.png)

# v2rayPLC

[English](README.md) / **Русский**

Android-клиент для V2Ray/Xray, форк [v2rayNG](https://github.com/2dust/v2rayNG), дополненное четырьмя
транспортами и автоматическим переключением профилей (failover).

- Идентификатор приложения: `com.v2ray.ang.plc` (устанавливается рядом с оригинальным v2rayNG)
- Android 7.0+ (`minSdk` 24), `targetSdk` 37
- Ядро: [Xray-core](https://github.com/XTLS/Xray-core) через [AndroidLibXrayLite](https://github.com/2dust/AndroidLibXrayLite) `v26.12.2`
- Лицензия: GPL-3.0 (см. [LICENSE](LICENSE))

Протоколы самого v2rayNG (VMess, VLESS, Shadowsocks, Trojan, WireGuard, Hysteria2, MASQUE, SOCKS, HTTP, произвольные
конфиги, подписки, маршрутизация, прокси для отдельных приложений) взяты без изменений. Ниже перечислено то, что
добавляет этот форк:

## Добавлено
| Возможность | Схема ссылки | Работает как | Примечания |
| --- | --- | --- | --- |
| [NaiveProxy](docs/naiveproxy/DESIGN.md) | `naive+https://`, `naive+quic://` | APK-плагин | нативный плагин, совместимый с SagerNet |
| [TrustTunnel](docs/trusttunnel/DESIGN.md) | `tt://` | APK-плагин | требуется Android 8.0+ (`minSdk` плагина 26) |
| [OlcRTC](docs/olcrtc/DESIGN.md) | `olcrtc://` | APK-плагин | транспорт WebRTC через SOCKS5-хоп |
| [CSQTT](docs/csqtt/DESIGN.md) | `csqtt://` | APK-плагин | туннель уровня пакетов (TUN), а не SOCKS5-хоп |
| Failover | — | приложение | переключается на следующий профиль, когда туннель перестаёт пропускать трафик или сообщает о деградации |

Транспорты намеренно вынесены из процесса приложения: каждый плагин — отдельный APK, публикующий свой нативный
исполняемый файл через экспортированный `ContentProvider` (контракт нативных плагинов SagerNet), поэтому приложение
остаётся компактным, а плагин можно обновлять или удалять независимо.

Подробности про failover: приложение следит за счётчиками трафика и сигналами состояния работающего ядра, проверяет
туннель изнутри демона и переключается на следующий профиль после первой неудачной проверки; в CSQTT оно также
реагирует на собственные сигналы клиента `NETWORK_SUSPECT`/`TUN_LOST`, а при отсутствии сети ядро не трогает.
Контракт проверок описан в [docs/csqtt/DESIGN.md](docs/csqtt/DESIGN.md).

## Загрузка

Файлы лежат в [последнем релизе](https://github.com/tyrty78/v2rayPLC/releases/latest). В нём:

| Файл | Назначение |
| --- | --- |
| `v2rayPLC_<version>_arm64-v8a.apk` | телефоны и большинство устройств |
| `v2rayPLC_<version>_armeabi-v7a.apk` | старые 32-битные ARM-устройства |
| `v2rayPLC_<version>_x86_64.apk`, `_x86.apk` | эмуляторы |
| `v2rayPLC_<version>_universal.apk` | все ABI в одном файле |
| `plugin-csqtt_<version>_<abi>.apk` | транспорт CSQTT |
| `plugin-olcrtc_<version>_<abi>.apk` | транспорт OlcRTC |
| `plugin-trusttunnel_<version>_<abi>.apk` | транспорт TrustTunnel |
| `plugin-*_<version>_universal.apk` | любой из трёх транспортов, все ABI в одном файле |
| `SHA256SUMS.txt` | контрольные суммы всех файлов |

Каждый файл собран для всех четырёх ABI (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) плюс универсальный APK,
поэтому устройства не на ARM64 больше не ограничены приложением. Плагин NaiveProxy здесь не собирается и не
публикуется: ставьте его из [релизов klzgrad/naiveproxy](https://github.com/klzgrad/naiveproxy/releases) (пакет
`io.nekohasekai.sagernet.plugin.naive`, сохраняет подпись автора).

> [!IMPORTANT]
> Опубликованные сборки подписаны ключом этого проекта (`CN=v2rayPLC`), а не ключом оригинального v2rayNG.
> Если установлена копия с другой подписью (`CN=Android Debug` от более ранней сборки или оригинальный v2rayNG),
> Android отклонит обновление: сначала удалите её. Последующие релизы устанавливаются поверх. Ключ и способ его
> применения описаны в [docs/PUBLISHING.md](docs/PUBLISHING.md).

Проверка загруженного файла перед установкой:

```sh
sha256sum -c SHA256SUMS.txt
```

## Установка

1. Установите APK приложения, подходящий для ABI устройства (или универсальный).
2. Установите APK плагина для каждого транспорта, который собираетесь использовать.
3. Импортируйте профиль. При подключении приложение обращается к плагину и выдаёт понятную ошибку, если его нет.

Серверная часть OlcRTC устанавливается отдельно от приложения. См.
[установку сервера v2rayPLC OlcRTC на Linux](docs/olcrtc/olcrtc-server-install.ru.md) / [English](docs/olcrtc/olcrtc-server-install.md).

## Сборка из исходников

Требования: JDK 21, Android SDK с build-tools, соответствующими версиям Gradle/AGP из
[`V2rayNG/gradle/libs.versions.toml`](V2rayNG/gradle/libs.versions.toml), и Git.

```sh
git clone --recursive https://github.com/tyrty78/v2rayPLC.git
cd v2rayPLC

# libv2ray.aar должен соответствовать gitlink AndroidLibXrayLite; скачайте его из релиза того проекта:
TAG=$(git -C AndroidLibXrayLite describe --tags --abbrev=0)
curl -L -o V2rayNG/app/libs/libv2ray.aar \
  "https://github.com/2dust/AndroidLibXrayLite/releases/download/${TAG}/libv2ray.aar"

cd V2rayNG
./gradlew :app:assemblePlaystoreDebug        # вариант Play Store, все ABI-сплиты
./gradlew :app:assembleFdroidDebug           # вариант F-Droid
./gradlew :app:testPlaystoreDebugUnitTest    # модульные тесты
```

Библиотеки туннеля HEV (`V2rayNG/app/libs/<abi>/libhev-socks5-tunnel.so`) собираются скриптом `compile-hevtun.sh` и
в репозитории не хранятся; для релизной сборки они нужны. APK плагинов — отдельные Gradle-проекты
(`plugin-csqtt`, `plugin-olcrtc`, `plugin-trusttunnel`), собираются теми же обёртками:

```sh
cd V2rayNG && ./gradlew -p ../plugin-csqtt assembleDebug
```

Нативные исполняемые файлы плагинов кладутся в `plugin-*/src/main/jniLibs/<abi>/` и тоже в репозитории не хранятся.
Подробности, тулчейны и точные команды — в [docs/BUILDING.md](docs/BUILDING.md).

## Структура репозитория

| Путь | Содержимое |
| --- | --- |
| `V2rayNG/` | Android-приложение (Kotlin, Compose, Material 3) |
| `V2rayNG/app/src/main/java/com/v2ray/ang/{naive,trusttunnel,olcrtc,csqtt}/` | пакеты ответвления, по одному на добавленный транспорт |
| `plugin-csqtt/`, `plugin-olcrtc/`, `plugin-trusttunnel/` | нативные APK-плагины для транспортов из этого репозитория |
| `AndroidLibXrayLite/`, `hev-socks5-tunnel/`, `TrustTunnelClient/` | сабмодули (проекты-апстримы) |
| `docs/` | проектные заметки по транспортам, реестры точек подключения, руководства по сборке и публикации |
| `compile-*.ps1`, `compile-hevtun.sh` | вспомогательные скрипты сборки нативных частей |

## Благодарности

Проект является производным от [v2rayNG](https://github.com/2dust/v2rayNG) (автор 2dust, GPL-3.0) и наследует его
историю. Он не связан с проектом v2rayNG и не поддерживается им.

Дополнительные компоненты: [Xray-core](https://github.com/XTLS/Xray-core) (MPL-2.0),
[AndroidLibXrayLite](https://github.com/2dust/AndroidLibXrayLite),
[hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) (Apache-2.0),
[naiveproxy](https://github.com/klzgrad/naiveproxy) (BSD-3-Clause),
[TrustTunnel](https://github.com/TrustTunnel/TrustTunnelClient) (Apache-2.0),
[csqtt](https://github.com/amurcanov/csqtt) (PolyForm Noncommercial 1.0.0 — только некоммерческое использование),
[olcrtc](https://github.com/openlibrecommunity/olcrtc) (WTFPL).

> [!NOTE]
> Транспорт CSQTT и его плагин распространяются по лицензии PolyForm Noncommercial. Не продавайте сборки, включающие
> его; сохраняйте файлы `LICENSE` включённых проектов при любой передаче.
