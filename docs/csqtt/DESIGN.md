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

`CsqttPlugin.findExecutable` discovers it via `ACTION_NATIVE_PLUGIN` (QUERY_ALL_PACKAGES) and
delegates the trust checks to `com.v2ray.ang.core.NativePluginTrust`: pinned package
`com.v2ray.ang.plc.plugin.csqtt`, signature equal to the app's own certificate, and a path
inside that package's `nativeLibraryDir` (see `docs/SECURITY.md`).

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
  `CoreServiceManager.currentVpnInterface` (so a full restart hands over the live fd).
- On failed delivery or a teardown race the new interface is closed and the old kept.

## Lifecycle

For a `CSQTT` profile (`EConfigType.CSQTT`, stable id 113):

- `CoreVpnService.runTun2socks` skips hev-socks5-tunnel (csqtt reads the TUN).
- `CoreServiceManager.launchCore` branches to `launchCsqttCore` **before** the normal config
  build: it starts `CsqttProcess` (fd handoff) and runs Xray with `CsqttAnchorConfig` and
  `tunFd=0`. The Xray daemon remains the authority for `isRunning()`, the foreground
  notification and the speed loop; it carries no user traffic.
- `stopCoreLoop` calls `CsqttProcess.stop()`.
- A network handover does **not** reload the core for this profile
  (`CoreServiceManager.handleNetworkHandover`): the csqtt client reconnects its own TURN
  workers on the new default network and the Xray anchor has no outbound domains to
  re-resolve. A reload would restart the client while the new network may not resolve
  anything yet and leave the core stopped; all other profile types keep the in-place reload.

Because Xray carries no traffic for this profile, the speed notification reads zero from
Xray counters; csqtt `STATS` events feed the profile failover instead (see below).
Real-ping / tcping are unsupported (no SOCKS hop, peer host is display-only).

### App URL fetches

A csqtt profile has **no local proxy hop**, so an app-initiated fetch must not be sent to the
local proxy port. `SettingsManager.getUrlFetchProxy()` returns `UrlFetchProxy.DIRECT` for a
selected `CSQTT` profile and every fetch path (subscription update, geo/assets download, app
update check, IP info) then issues the request directly: the app's own process is outside this
VPN, and the anchor core answers on an ephemeral port with a freedom outbound, so a request
through it would leave directly anyway — never through the tunnel. Before this, a subscription
update under csqtt first dialed the configured local port (`10808`), which nothing listens on,
and logged `Failed to get URL content … 127.0.0.1:10808 ECONNREFUSED` before falling back to the
direct fetch (observed on a device, 2026-12-06). The anchor keeps its ephemeral port: making it
listen on the configured port would only advertise a proxy that does not tunnel.

## Profile failover

`CoreServiceManager.startFailoverMonitor` watches the active profile while the VPN runs and,
after sustained downlink silence, probes the tunnel; repeated failures rotate the selection
to the next profile in the stored list (wrapping from the last to the first). A CSQTT profile
cannot be probed like the others: the app excludes its own package from the VPN, so a daemon
socket bypasses the tunnel, and `Network.openConnection` on the VPN network is refused by
netd with `EPERM` (observed: every probe failed while the tunnel was healthy, which rotated
a working profile away every 40 s). The csqtt client therefore is the probe
(`ProfileFailoverPolicy.csqttTunnelProbe`):

- traffic: `STATS` `bytes_down`/`bytes_up` deltas per 5 s sampling window;
- liveness: the client process, and STATS freshness (the client emits every 500 ms);
- establishment: `active` workers from `STATS` (`READY` marks a new worker);
- degradation: `NETWORK_SUSPECT` (a burst of transport timeouts) or `TUN_LOST`, sticky until
  a worker connects again (`READY`);
- one-way tunnel: sustained uplink without a single downlink byte in the window (a live path
  returns at least TCP acknowledgements).

The verdict is `true` (healthy), `false` (failed) or `null` (inconclusive while the client is
still connecting — a captcha or handshake — which spends no failover evidence). A client that
connects no worker within 120 s counts as failed. A switch involving a CSQTT profile on
either side goes through the full restart command (`MSG_STATE_RESTART`) instead of the
in-place core reload, because csqtt owns the TUN with a server-assigned interface and no
tun2socks. Failover is suspended while no upstream network exists: without connectivity no
profile can come up, and the running client recovers by itself when the network returns.

## Connect watchdog

Xray is only a lifecycle anchor for a CSQTT profile, so nothing else notices a tunnel that never
comes up. While the client cannot join its VK call (its log shows `CALL_UNAVAILABLE` and keeps
printing `Активных: 0 | Трафик: 0.00 МБ`) the daemon stays up, the notification keeps running and
the UI keeps showing "connected" on a tunnel that passes nothing — observed on-device on
2026-12-06.

`CoreServiceManager.startCsqttConnectWatch` samples the client once a second through
`CsqttProcess.tunnelSample()` and applies `ProfileFailoverPolicy.csqttSessionAbandoned`:

- the supervisor will not relaunch the client (restart budget spent or relaunch failed) — the
  session is over;
- no TURN worker connected within `CSQTT_CONNECT_DEADLINE_MS` (120 s) of the client start — the
  tunnel is not going to work;
- keep waiting when a worker connected since that start (an established but idle tunnel is judged
  by the failover probe, not here), when the client is in a transport-timeout state
  (`NETWORK_SUSPECT`/`TUN_LOST`, i.e. the network is gone and it resumes by itself), or when no
  upstream network exists.

On abandonment the failover monitor rotates when profile failover is enabled and another profile
exists (it probes the same client and owns the selection); otherwise the daemon sends
`MSG_STATE_START_FAILURE` and the regular stop command, so the UI leaves "connected" and the VPN
does not stay on a blackhole tunnel.

## Groups and chains

A CSQTT profile cannot be a proxy-chain hop or a policy-group member: it is not a SOCKS hop, Xray
has no tunnel to route through, and its outbound would be a bare `freedom` — the group's traffic
would then go direct instead of through any tunnel. `CoreConfigContextBuilder` drops such a profile
from group and chain members with a warning, and `CoreOutboundBuilder` refuses it on the build
side, so neither a mixed group nor a chain can leak through it. Selecting the CSQTT profile itself
is unaffected: it has its own lifecycle branch in `CoreServiceManager.launchCore`.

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

**The VK token is obtained by the client app, never by the server.** VK disabled anonymous
joins (`error_code=960 Call requires auth: anonymous calls are disabled`), and the durable
credential is the cookie set of a logged-in browser session (`remixsid` is HttpOnly and only
VK's own pages receive it), so the only place a token can be produced without moving secrets
around is the device that logs in.

- The editor's **Sign in to VK** button opens `CsqttVkLoginActivity`: a WebView that logs in
  on VK's own page and returns the cookies of the session. It reads the site jars **and the
  login hosts** (`login.vk.ru`, `login.vk.com`, `api.vk.ru`): VK keeps `p`, `sua` and `sui`
  there, and `web_token` refuses a cookie set without them.
- The profile stores that cookie set (`csqttVkSession`). At every start `CsqttVkSession`
  mints a fresh 15-minute token from it (`login.vk.*/?act=web_token&app_id=6287487`) and hands
  it to the client as `VK_JS_BOOTSTRAP:` on stdin; the client then runs its account path
  (`--vk-hash-mode auto_js --vk-auth-mode auto_js`), creates its own call and takes TURN
  credentials from it. A ready `vk1.a.…` token pasted into the field is used as it is.
- VK has two mirrors and a session belongs to one of them, so the exchange tries `login.vk.ru`
  (origin `https://vk.ru`) first and `login.vk.com` (origin `https://vk.com`) second; the
  wrong one answers `wrong origin`/`unauthorized` and costs one request.
- VK traffic must stay outside the tunnel: `CoreVpnService.configurePerAppProxy` always
  excludes the app's own package, so the WebView login, the token exchange and the client's
  `api.vk.ru` calls travel over the underlying network — with any profile connected, CSQTT or
  not, and in VPN, proxy-only and root modes. No socket protection is needed because the
  native client runs as a child of the app (same UID).
- The server does not participate: it is a plain tunnel endpoint, never calls VK API, and the
  app never calls the panel. The panel's own VK field and `token=` link parameter stay for
  other csqtt clients that still join by call hash; this app ignores them, because a link
  cannot supply the token its owner did not log in for.

The editor asks for the peer, the VK session and the tunnel password only. The TURN overrides
(`csqttTurn`, `csqttTurnPort`, `csqttCustomTurnIps`) are not edited in the form: the account
path takes TURN credentials from the VK session, while a profile imported from a `csqtt://`
link keeps the overrides it carries and `CsqttOptions.buildArgs` still passes `--turn`, `--port`
and `--custom-turn-ips` for it.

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
- JVM: `ProfileFailoverPolicyTest` 35/35 green (covers the csqtt probe verdicts, the clamped
  counter deltas, the full-restart decision and the connect-watchdog abandonment decisions);
  `CoreOutboundBuilderCsqttTest` asserts that a csqtt profile is refused as an Xray outbound;
  `:app:testPlaystoreDebugUnitTest` runs 349 tests with 4 pre-existing `RootProcessRunnerTest`
  failures on Windows (`sh` is not on `PATH`; the class shells out to `/bin/sh` and is unrelated
  to this change); `:app:compilePlaystoreDebugKotlin` and `:app:assemblePlaystoreRelease`
  successful.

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
- Network handover (WiFi off/on): before the failover work, two in-place reloads reused the
  rebuilt interface; the restarted client received the live fd and traffic resumed (page
  loaded after the toggle).
- Profile failover on a CSQTT profile (this change, same emulator, real peer): a healthy
  profile produced `Failover CSQTT tunnel probe verdict=true workers=20 …` every 20 s for
  > 3 min with no rotation; a csqtt profile with a wrong password stayed `verdict=null`
  while connecting, turned `verdict=false` after the 120 s connect deadline, and rotated to
  the next profile, which then reported `verdict=true` again; a WiFi→mobile handover logged
  `Network handover on CSQTT, client reconnects itself` (no reload) and kept the tunnel
  healthy; with both radios off the client emitted `NETWORK_SUSPECT` and failover stayed
  suspended (no rotation) until the network returned, after which the tunnel recovered by
  itself.
- No FATAL exceptions in the whole session.

Connect watchdog (this change, same emulator, x86_64 release build plus the matching plugin, a
csqtt profile whose VK hashes VK refuses — the failure reported from a physical device on
2026-12-06):

- The client logged `VK Calls path failed … error_code=960 Call requires auth: anonymous calls
  are disabled`, fell back to auto captcha, emitted `CALL_UNAVAILABLE` and kept printing
  `Активных: 0 | Трафик: 0.00 МБ`: the tunnel never came up while the daemon and the VPN
  interface stayed healthy, exactly the state that used to look "connected".
- After 120 s the watchdog logged `CSQTT session abandoned (VPN, csqtt connect, profile=…): no
  TURN worker connected within 120 s, workers=0 degraded=false uptime=120141 ms`, the app sent
  the stop command, the VPN went `DISCONNECTED` (`reason=agentDisconnect`), the UI showed
  "Not connected" and the client process was gone. Two runs produced one failure line each,
  with no crash and no repeated stop.
- Profile-failover rotation was not exercised there: the failover setting was off, so the
  session took the stop path. The rotation decision itself is unit-tested
  (`ProfileFailoverPolicyTest`).

Not run:

- Runtime captcha solve (auto/manual WebView): VK did not demand a captcha in this session
  and it cannot be forced; the solver code is ported from the native csqtt app and the URI
  policy is unit-tested.
- A captcha solved later than the 120 s connect deadline: the watchdog counts a worker-less
  session as abandoned after that deadline unless the client is in a transport-timeout state,
  and the late-captcha case was not reproduced on a device. The deadline matches the failover
  probe constant and its boundaries are unit-tested.
- CSQTT profile inside a policy group or proxy chain on a device: the member filter and the
  outbound refusal are unit-tested (`CoreOutboundBuilderCsqttTest`), but no group or chain with
  a csqtt member was built on the emulator.
- Real-ping / tcping for CSQTT (unsupported by design, no SOCKS hop).
- Physical arm64 device for this change (verification above used the x86_64 build of the same
  client source).
