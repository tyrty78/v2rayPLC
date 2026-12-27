# About this copy / Об этой копии

This directory is a vendored copy of the olcrtc sources (server and client in
one binary) used by the `olcrtc` v2rayNG plugin. Build it and run the binary as
`mode: srv` on a VPS.

Этот каталог - копия исходников olcrtc (сервер и клиент в одном бинарнике),
которые использует плагин `olcrtc` в v2rayNG. Соберите её и запустите бинарник
в режиме `mode: srv` на VPS.

* Install guide / инструкция по установке:
  [`../docs/olcrtc/olcrtc-server-install.md`](../docs/olcrtc/olcrtc-server-install.md),
  [`../docs/olcrtc/olcrtc-server-install.ru.md`](../docs/olcrtc/olcrtc-server-install.ru.md)
* Build / сборка: `GOOS=linux GOARCH=amd64 go build -trimpath -ldflags '-s -w' -o olcrtc ./cmd/olcrtc`
* Settings / настройки: [`docs/settings.md`](docs/settings.md)
* Config reference / справочник конфига: [`docs/configuration.md`](docs/configuration.md)

Local changes on top of upstream olcrtc
(изменения поверх upstream):

* `internal/transport/vp8channel` - configurable sample cap
  (`vp8.max_frame_size`) and a KCP send window derived from the media rate
  (`vp8.kcp_window`); throughput diagnostics in the logs
  (настраиваемый кап сэмпла и окно KCP, выводимое из скорости медиапути;
  диагностика скорости в логах).
* `internal/runtime`, `internal/server`, `cmd/olcrtc` - liveness and handshake
  windows sized for the 30-75 s cold start of an SFU, startup from an embedded
  data directory without optional name dictionaries
  (окна liveness и хендшейка под холодный старт SFU; запуск из встроенного
  каталога данных без необязательных словарей имён).
