![v2rayPLC](v2rayplc.png)

# v2rayPLC

**English** / [Русский](README_RU.md)

An Android client for V2Ray/Xray, forked from [v2rayNG](https://github.com/2dust/v2rayNG) and extended with four
additional transports and automatic profile failover.

- Application id: `com.v2ray.ang.plc` (installs alongside upstream v2rayNG)
- Android 7.0+ (`minSdk` 24), `targetSdk` 37
- Upstream core: [Xray-core](https://github.com/XTLS/Xray-core) via [AndroidLibXrayLite](https://github.com/2dust/AndroidLibXrayLite) `v26.12.2`
- License: GPL-3.0 (see [LICENSE](LICENSE))

Upstream protocols (VMess, VLESS, Shadowsocks, Trojan, WireGuard, Hysteria2, MASQUE, SOCKS, HTTP, custom configs,
subscriptions, routing, per-app proxy) come from v2rayNG unchanged. This fork adds the following.

## Added in this fork

| Feature | Share scheme | Runs as | Notes |
| --- | --- | --- | --- |
| [NaiveProxy](docs/naiveproxy/DESIGN.md) | `naive+https://`, `naive+quic://` | plugin APK | SagerNet-compatible native plugin |
| [TrustTunnel](docs/trusttunnel/DESIGN.md) | `tt://` | plugin APK | needs Android 8.0+ (plugin `minSdk` 26) |
| [OlcRTC](docs/olcrtc/DESIGN.md) | `olcrtc://` | plugin APK | WebRTC carriers over a SOCKS5 hop |
| [CSQTT](docs/csqtt/DESIGN.md) | `csqtt://` | plugin APK | packet-level TUN tunnel, not a SOCKS hop |
| Failover | — | app | switches to the next profile when the tunnel stops passing traffic or is reported degraded |

The transports are kept out of the app process on purpose: each plugin is a separate APK that publishes its native
executable through an exported `ContentProvider` (the SagerNet native-plugin contract), so the app stays small and a
plugin can be updated or removed independently.

Failover details: the app watches traffic counters and health signals from the running core, probes the tunnel from
inside the daemon, and rotates to the next profile on the first failed probe; on CSQTT it also reacts to the client's
own `NETWORK_SUSPECT`/`TUN_LOST` signals, and it leaves the core alone when no network is available. See
[docs/csqtt/DESIGN.md](docs/csqtt/DESIGN.md) for the probe contract.

## Download

Grab the files from the [latest release](https://github.com/tyrty78/v2rayPLC/releases/latest). It contains:

| Asset | Purpose |
| --- | --- |
| `v2rayPLC_<version>_arm64-v8a.apk` | phone / most devices |
| `v2rayPLC_<version>_armeabi-v7a.apk` | older 32-bit ARM devices |
| `v2rayPLC_<version>_x86_64.apk`, `_x86.apk` | emulators |
| `v2rayPLC_<version>_universal.apk` | all ABIs in one file |
| `plugin-csqtt_<version>_<abi>.apk` | CSQTT transport |
| `plugin-olcrtc_<version>_<abi>.apk` | OlcRTC transport |
| `plugin-trusttunnel_<version>_<abi>.apk` | TrustTunnel transport |
| `plugin-*_<version>_universal.apk` | any of the three transports, all ABIs in one file |
| `SHA256SUMS.txt` | checksums of every asset |

Every asset is built for all four ABIs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) plus a universal APK, so a
non-ARM64 device is not limited to the app. The NaiveProxy plugin is not built or published here: install it from the
[klzgrad/naiveproxy releases](https://github.com/klzgrad/naiveproxy/releases) (package
`io.nekohasekai.sagernet.plugin.naive`, keeps its author's signature).

> [!IMPORTANT]
> Published builds are signed with this project's release key (`CN=v2rayPLC`), not with the upstream v2rayNG key.
> If a copy of another signature is installed (`CN=Android Debug` from an earlier build, or upstream v2rayNG),
> Android rejects the update: uninstall it first. Later releases update in place. See
> [docs/PUBLISHING.md](docs/PUBLISHING.md) for the key and how it is applied.

Verify a download before installing:

```sh
sha256sum -c SHA256SUMS.txt
```

## Install

1. Install the app APK that matches the device ABI (or the universal one).
2. Install the plugin APK for each transport you intend to use.
3. Import a profile. The app queries the plugin at connect time and reports a clear error when it is missing.

The server side of OlcRTC is installed separately from the app. See
[Installing the v2rayPLC OlcRTC server on Linux](docs/olcrtc/olcrtc-server-install.md) / [по-русски](docs/olcrtc/olcrtc-server-install.ru.md).

## Build from source

Requirements: JDK 21, Android SDK with build-tools matching the Gradle/AGP versions in
[`V2rayNG/gradle/libs.versions.toml`](V2rayNG/gradle/libs.versions.toml), and Git.

```sh
git clone --recursive https://github.com/tyrty78/v2rayPLC.git
cd v2rayPLC

# libv2ray.aar must match the AndroidLibXrayLite gitlink; download it from that project's release:
TAG=$(git -C AndroidLibXrayLite describe --tags --abbrev=0)
curl -L -o V2rayNG/app/libs/libv2ray.aar \
  "https://github.com/2dust/AndroidLibXrayLite/releases/download/${TAG}/libv2ray.aar"

cd V2rayNG
./gradlew :app:assemblePlaystoreDebug        # Play Store flavor, all ABI splits
./gradlew :app:assembleFdroidDebug           # F-Droid flavor
./gradlew :app:testPlaystoreDebugUnitTest    # unit tests
```

The HEV tunnel libraries (`V2rayNG/app/libs/<abi>/libhev-socks5-tunnel.so`) are built by `compile-hevtun.sh` and are
not committed; a release build for distribution needs them. Plugin APKs are separate Gradle projects
(`plugin-csqtt`, `plugin-olcrtc`, `plugin-trusttunnel`) and are assembled with the same wrappers:

```sh
cd V2rayNG && ./gradlew -p ../plugin-csqtt assembleDebug
```

Plugin native executables are staged into `plugin-*/src/main/jniLibs/<abi>/` and are not committed either. Details,
toolchains and the exact commands are in [docs/BUILDING.md](docs/BUILDING.md).

## Repository layout

| Path | Contents |
| --- | --- |
| `V2rayNG/` | Android application (Kotlin, Compose, Material 3) |
| `V2rayNG/app/src/main/java/com/v2ray/ang/{naive,trusttunnel,olcrtc,csqtt}/` | fork packages, one per added transport |
| `plugin-csqtt/`, `plugin-olcrtc/`, `plugin-trusttunnel/` | native plugin APKs for the in-repo transports |
| `AndroidLibXrayLite/`, `hev-socks5-tunnel/`, `TrustTunnelClient/` | submodules (upstream projects) |
| `docs/` | per-transport design notes, seam registries, build and publishing guides |
| `compile-*.ps1`, `compile-hevtun.sh` | native build helpers |

## Credits

This project is a derivative of [v2rayNG](https://github.com/2dust/v2rayNG) by 2dust (GPL-3.0) and inherits its
history. It is not affiliated with, endorsed by, or supported by the v2rayNG project.

Additional components: [Xray-core](https://github.com/XTLS/Xray-core) (MPL-2.0),
[AndroidLibXrayLite](https://github.com/2dust/AndroidLibXrayLite),
[hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) (Apache-2.0),
[naiveproxy](https://github.com/klzgrad/naiveproxy) (BSD-3-Clause),
[TrustTunnel](https://github.com/TrustTunnel/TrustTunnelClient) (Apache-2.0),
[csqtt](https://github.com/amurcanov/csqtt) (PolyForm Noncommercial 1.0.0 — noncommercial use only),
[olcrtc](https://github.com/openlibrecommunity/olcrtc) (WTFPL).

> [!NOTE]
> The CSQTT transport and its plugin are covered by the PolyForm Noncommercial license. Do not sell builds that
> include it; keep `LICENSE` files of the bundled projects next to any redistribution.
