# CSQTT integration design

CSQTT (`github.com/amurcanov/csqtt`) is a packet-level tunnel that carries raw IP traffic
through a VK-call TURN/RTP conference, masking it as encrypted call media. The client is a
Rust binary (`rust-client`, crate `csqtt-client`, executable `client`) built with
`cargo-ndk` and packaged as `libcsqtt.so`.

## How it differs from olcrtc / trusttunnel

olcrtc and trusttunnel expose a **local SOCKS5 hop**; Xray reaches them through a `socks`
outbound (`OlcOutbound` / `TtOutbound`). csqtt is **not a SOCKS proxy**: its dispatcher reads
raw IP packets either from a TUN fd (passed over an abstract Unix socket) or from a UDP
socket. v2rayNG therefore hands csqtt the **VPN TUN fd** and lets csqtt own the tunnel,
exactly like the native csqtt app (`TunVpnService.sendTunFd`).

## Plugin

`plugin-csqtt` is a separate SagerNet-compatible APK (mirrors `plugin-olcrtc`):

- `libcsqtt.so` per ABI in `jniLibs` (the executable Rust client).
- `NativePluginProvider` answers `sagernet:getExecutable` with the binary path.
- meta-data id `csqtt-plugin`, authority `com.v2ray.ang.plc.plugin.csqtt.nativeplugin`.

`CsqttPlugin.findExecutable` discovers it via `ACTION_NATIVE_PLUGIN` (QUERY_ALL_PACKAGES).

## Host package `com.v2ray.ang.csqtt`

- `CsqttOptions` — profile → `CsqttEndpoint`, CLI argv (`buildArgs`) and environment
  (`CSQTT_PASSWORD`, `CSQTT_EVENTS=1`, `LD_LIBRARY_PATH`, `RAYON_NUM_THREADS`). The password
  is never on the command line and never logged.
- `CsqttFmt` — `csqtt://<peer>?vk=<hashes>&pw=<password>&...#<remarks>` share codec.
- `CsqttProcess` / `CsqttCompanion` — launch `libcsqtt.so <args>`, bounded restart supervisor,
  stdout drain (diagnostics + `__CSQTT_EVENT__|` events + `CAPTCHA_SOLVE|` requests), stdin
  control (`CAPTCHA_RESULT|`, `STOP`), and the TUN-fd handoff.
- `CsqttAnchorConfig` — minimal Xray config (loopback SOCKS inbound + freedom outbound).
- `CsqttTunConfig` — pure parser for the server-assigned `TUNCONF:<clientIp>:<dns>` config.
- `CsqttCaptchaUriPolicy`, `CsqttAutoCaptcha`, `CsqttManualCaptcha`, `CsqttCaptchaActivity`,
  `CsqttCaptchaSolver` — VK not-robot captcha solving (ported from the csqtt app).

## TUN-fd handoff

The client binds an abstract UDS (`--tun-uds v2rayng_csqtt_tun`). `CsqttProcess` connects
with `android.net.LocalSocket` (Namespace.ABSTRACT), `setFileDescriptorsForSend([tunFd])`,
writes byte `1`, and reads the ack byte `1` (SCM_RIGHTS). It retries up to 60×500 ms and
blocks `start()` until the fd is accepted, so the core launch fails if the tunnel cannot be
established. The original `ParcelFileDescriptor` stays owned by `CoreVpnService`.

## Server-assigned tunnel config (TUNCONF)

The csqtt server assigns the tunnel client IP and DNS servers at session setup; the client
reports them as `CONFIG {"config":"TUNCONF:<clientIp>:<dns1,dns2>"}`. v2rayNG's default
interface address (`10.10.14.1/30`) and DNS are **not routable by the server** — without
applying TUNCONF the tunnel connects (workers READY) but user traffic/DNS fails. This was
found on-device: the native csqtt app builds its TUN from these values
(`TunVpnService.startVpn`: `addAddress(clientIp, 32)`, config DNS, MTU 1500).

v2rayNG builds the TUN before the core starts, so the interface is rebuilt when CONFIG
arrives:

- `CsqttCompanion.handleEvent` parses CONFIG via `CsqttTunConfig` and invokes the
  `onTunConfig` callback wired by `launchCsqttCore` to `CoreVpnService.rebuildCsqttInterface`.
- `CoreVpnService` (VPN-mode owner of the interface) establishes a new interface with
  `clientIp/32`, route `0.0.0.0/0`, the config DNS (each also a `/32` route), MTU 1500 and
  the usual per-app proxy rules (self-exclusion keeps the client's TURN sockets outside the
  tunnel). It runs in a service-owned scope, guarded by `interfaceLock` against teardown,
  and is idempotent for an unchanged config (client restarts re-emit the same CONFIG).
- The new fd is handed to the **running** client over the same abstract UDS
  (`CsqttProcess.redeliverTunFd`); the client's receiver keeps listening after the first fd
  and swaps the interface in place (`dispatcher.rs` io_task loop). Only after the client acks
  does the service commit the new `mInterface`, close the old one and update
  `CoreServiceManager.currentVpnInterface` (so a network-handover reload uses the live fd).
- On failed delivery or a teardown race the new interface is closed and the old kept.

## Lifecycle

For a `CSQTT` profile (`EConfigType.CSQTT`, stable id 113):

- `CoreVpnService.runTun2socks` skips hev-socks5-tunnel (csqtt reads the TUN).
- `CoreServiceManager.launchCore` branches to `launchCsqttCore` **before** the normal config
  build: it starts `CsqttProcess` (fd handoff) and runs Xray with `CsqttAnchorConfig` and
  `tunFd=0`. The Xray daemon remains the authority for `isRunning()`, the foreground
  notification and the speed loop; it carries no user traffic.
- `stopCoreLoop` calls `CsqttProcess.stop()`.

Because Xray carries no traffic for this profile, the speed notification reads zero from
Xray counters; csqtt `STATS` events are parsed and stored on the companion for future use.
Real-ping / tcping are unsupported (no SOCKS hop, peer host is display-only).

## Captcha

The client emits `CAPTCHA_SOLVE|<mode>|<redirect_uri>|<session_token>` when VK demands a
not-robot check. `CsqttCaptchaSolver` mirrors the csqtt orchestration:

- `auto` — one headless auto attempt (`CsqttAutoCaptcha`, offscreen WebView, human-like
  checkbox touch, intercepts `captchaNotRobot.check` for `success_token`).
- `manual` — `CsqttManualCaptcha` shows a full-screen notification opening
  `CsqttCaptchaActivity` for the user to solve a slider.
- other (`selected`) — up to two auto attempts, falling back to manual on timeout/slider.

The token (or `error:<reason>`) is written back as `CAPTCHA_RESULT|<...>` on stdin.
Dismissing the VK dialog stops the tunnel via `CsqttManualCaptcha.onCancelAndStop`.

## Credentials

A profile stores the peer (`address:port`), VK call hashes and the tunnel password. VK
hashes are obtained out-of-band (e.g. from the csqtt app or a VK call link); the plugin
consumes them. `csqttVkAuthMode` defaults to `vkcalls`; `auto_js` (account token bootstrap)
is not exposed in v1.

## Build

`libcsqtt.so` (arm64-v8a) is cross-compiled from `D:\!\Git\csqtt\rust-client`:

```
cargo +1.95-x86_64-pc-windows-gnu ndk -t arm64-v8a -P 26 build --release --ignore-rust-version
```

(GNU host toolchain because the MSVC linker is absent; `--ignore-rust-version` because the
crate MSRV is 1.97.1 while the installed toolchain is 1.95; cmake/ninja from `F:\CMake` /
`F:\Ninja` for aws-lc-rs.) The artifact is copied to
`plugin-csqtt/src/main/jniLibs/arm64-v8a/libcsqtt.so`.

## Verification

Static cross-check against the client source (`D:\!\Git\csqtt`, HEAD `d02da9b`, clean
`rust-client`/`shared` tree; the `.so` was built after the newest source file):

- UDS handoff: client binds `UnixAddr::new_abstract(name)` (`tun.rs`), receives one byte +
  `SCM_RIGHTS` fd, acks with byte `1`; host connects abstract `v2rayng_csqtt_tun`, sends
  byte `1` + fd, reads ack `1`. Retry budgets are compatible (client 30×100 ms bind retry,
  host 60×500 ms connect retry, 32 s bounded handoff wait — same pattern as the olcrtc
  seam's 30 s `awaitReady`).
- CLI: all 18 argv flags emitted by `CsqttOptions.buildArgs` match the clap `Arguments`
  struct in `main.rs` (`--peer`, `-n`, `--listen`, `--tun-uds`, `--vk`, `--vk-hash-mode`,
  `--fingerprint`, `--client-ids`, `--obfs`, `--turn-transport`, `--srtp-mode`,
  `--vk-auth-mode`, `--captcha-mode`, `--turn`, `--port`, `--custom-turn-ips`, `--gen`,
  `--salt`).
- Env: client requires `CSQTT_PASSWORD` (bails without it) and enables events on
  `CSQTT_EVENTS=1`; both are set by `CsqttOptions.environment`.
- Events: prefix `__CSQTT_EVENT__|`, kinds READY/STOPPED/ACTIVE_ZERO/TUN_LOST/ERROR and
  STATS keys `active`/`bytes_up`/`bytes_down` match `events.rs` exactly.
- Captcha IPC: client emits `CAPTCHA_SOLVE|<mode>|<uri>|<token>` (`captcha.rs`), reads
  `CAPTCHA_RESULT|` and `STOP` on stdin (`main.rs`); host parses/emits the same shapes.
- Plugin contract: provider authority discovered dynamically via
  `ACTION_NATIVE_PLUGIN` + meta-data id `csqtt-plugin`; `sagernet:getExecutable` returns
  `nativeLibraryDir/libcsqtt.so`.
- Packaging: host APK dex contains all 70 csqtt classes; manifest declares
  `ServerCsqttActivity`, `CsqttCaptchaActivity` and the `csqtt://` deep-link scheme;
  17 csqtt strings present in all 10 locales; plugin APK ZIP contains
  `lib/arm64-v8a/libcsqtt.so`.
- JVM: 276/276 unit tests green (51 suites; `CsqttFmtTest` 6, `CsqttOptionsTest` 5,
  `CsqttCaptchaUriPolicyTest` 2), `:app:compilePlaystoreDebugKotlin` and
  `:app:assemblePlaystoreDebug` successful.

Device verification (emulator API 33 x86_64, AVD on `F:\AndroidAvd`; a temporary x86_64
`libcsqtt.so` was cross-compiled for the emulator because the image has no ARM translation —
the shipping plugin stays arm64-v8a; host x86_64 split APK, real csqtt peer/VK-hashes/password):

- Cold start: plugin discovered, client launched, TUN fd delivered over the abstract UDS,
  20 workers READY, TURN allocations + DTLS established.
- **TUNCONF bug found and fixed here**: with v2rayNG's default interface address/DNS the
  tunnel connected but DNS/user traffic failed (`DNS_PROBE_FINISHED_NO_INTERNET`). After the
  CONFIG-driven rebuild (`tun1: 10.66.67.2/32`, server DNS) the replacement fd was accepted
  and real pages loaded through the tunnel (Wikipedia, example.com; ~0.6 MB transferred).
- Normal stop: VPN DISCONNECTED, client process gone, UI "Not connected", no crash.
- Reconnect after stop: full cycle repeats, interface rebuilt again from CONFIG.
- Two equivalent consecutive start commands: second rejected ("Start already in progress"),
  exactly one client process and one interface.
- Stop while setup in flight: no leftover client process, clean disconnected state.
- Network handover (WiFi off/on): two in-place reloads reused the rebuilt interface; the
  restarted client received the live fd and traffic resumed (page loaded after the toggle).
- No FATAL exceptions in the whole session.

Not run:

- Runtime captcha solve (auto/manual WebView): VK did not demand a captcha in this session
  and it cannot be forced; the solver code is ported from the native csqtt app and the URI
  policy is unit-tested.
- Real-ping / tcping for CSQTT (unsupported by design, no SOCKS hop).
- Physical arm64 device (none attached; emulator verification above used the x86_64 build of
  the same client source).