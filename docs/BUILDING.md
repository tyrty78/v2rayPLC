# Building v2rayPLC

Everything below was verified on Windows with the toolchains listed. Linux/macOS work for the app itself; the two
helper PowerShell scripts under the repository root are Windows-oriented and contain absolute paths from the
maintainer's machine — adjust the environment block at the top of a script before using it elsewhere.

## Toolchain

| Tool | Version / source |
| --- | --- |
| JDK | 21 (Gradle and AGP requirement) |
| Android SDK | compile/target SDK 37 (`V2rayNG/app/build.gradle.kts`) |
| Android NDK | 30.0.16248370 — needed by `compile-hevtun.sh` and `compile-trusttunnel.ps1` |
| Gradle | wrapper 9.9.3, AGP 9.5.2, Kotlin 2.5.0 (`V2rayNG/gradle/libs.versions.toml`) |
| Go | for the olcrtc CLI and for rebuilding the core AAR |
| Rust + cargo-ndk | TrustTunnel CLI, csqtt client |
| CMake + Ninja + Conan | TrustTunnel plugin |

## 1. Get the sources

```sh
git clone --recursive https://github.com/tyrty78/v2rayPLC.git
cd v2rayPLC
```

The submodules are upstream projects (`AndroidLibXrayLite`, `hev-socks5-tunnel`, `TrustTunnelClient`) and are not
modified by this fork.

## 2. Core AAR

`V2rayNG/app/libs/libv2ray.aar` is a generated input and is not committed. The build needs the AAR published for the
exact `AndroidLibXrayLite` commit recorded in the superproject:

```sh
TAG=$(git -C AndroidLibXrayLite describe --tags --abbrev=0)   # v26.12.2
curl -L -o V2rayNG/app/libs/libv2ray.aar \
  "https://github.com/2dust/AndroidLibXrayLite/releases/download/${TAG}/libv2ray.aar"
```

This is the same rule CI uses (`.github/workflows/build.yml`). If the gitlink is updated later, repeat the download —
an AAR from another revision is a silent runtime mismatch, not a build error.

## 3. HEV tunnel libraries

`V2rayNG/app/libs/<abi>/libhev-socks5-tunnel.so` is built from the `hev-socks5-tunnel` submodule and is not
committed:

```sh
./compile-hevtun.sh            # NDK path from ANDROID_HOME/ANDROID_NDK_HOME
```

Without these libraries the app still compiles, but the HEV transports will not work.

## 4. App

```sh
cd V2rayNG
./gradlew :app:assemblePlaystoreDebug        # Play Store flavor (ABI splits + universal)
./gradlew :app:assembleFdroidDebug           # F-Droid flavor
./gradlew :app:testPlaystoreDebugUnitTest
```

APK output: `V2rayNG/app/build/outputs/apk/<flavor>/debug/`. Output names come from `build.gradle.kts`:
`v2rayPLC_<version>_<abi>.apk`.

Two unit tests groups fail on Windows because the tests run `sh`: `RootProcessRunnerTest` (they need a POSIX host).
This is expected and pre-existing; the rest of the suite passes.

## 5. Plugins

Each plugin is an independent Gradle project with its own `settings.gradle.kts`; it shares the version catalog of the
app (`../V2rayNG/gradle/libs.versions.toml`). Build with the app's wrapper:

```sh
cd V2rayNG && ./gradlew -p ../plugin-csqtt assembleDebug
```

A plugin project has no `local.properties` of its own and Gradle never inherits the app's, so point it at the SDK
through the environment first — otherwise every plugin task stops with `SDK location not found`:

```powershell
$env:ANDROID_HOME = 'F:\AndroidSdk'    # the same SDK path as V2rayNG/local.properties
```

The native executable is not committed; stage it into `plugin-*/src/main/jniLibs/<abi>/` first.

Each plugin packages an ABI split set identical to the app's (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86` plus a
universal APK), and an ABI split only carries the executable staged for that ABI — a plugin built with one ABI present
produces an APK for that ABI only. Output files are named `plugin-<name>_<version>_<abi>.apk` after the release assets
(the Gradle default is `<project>-<abi>-<variant>.apk`).

### CSQTT (`plugin-csqtt`)

The Rust client (`csqtt-client`) comes from [amurcanov/csqtt](https://github.com/amurcanov/csqtt) `rust-client`,
cross-compiled with `cargo-ndk` for API 26 and staged as a shared library with the executable's name. The manifest
pins `rust-version` above the toolchain the plugin is built with, so pass `--ignore-rust-version`; the Android targets
must be installed for the active toolchain:

```sh
cd csqtt/rust-client
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -t x86 -P 26 build --release --ignore-rust-version
cp target/aarch64-linux-android/release/client   v2rayPLC/plugin-csqtt/src/main/jniLibs/arm64-v8a/libcsqtt.so
cp target/armv7-linux-androideabi/release/client v2rayPLC/plugin-csqtt/src/main/jniLibs/armeabi-v7a/libcsqtt.so
cp target/x86_64-linux-android/release/client    v2rayPLC/plugin-csqtt/src/main/jniLibs/x86_64/libcsqtt.so
cp target/i686-linux-android/release/client      v2rayPLC/plugin-csqtt/src/main/jniLibs/x86/libcsqtt.so
```

`libcsqtt.so` is executed as a program, not loaded as a library, which is why the SagerNet contract describes it as
an executable.

### OlcRTC (`plugin-olcrtc`)

The Go CLI comes from [openlibrecommunity/olcrtc](https://github.com/openlibrecommunity/olcrtc). This fork needs one
patch on top of upstream — keep the dictionaries embedded when the plugin provides an empty data directory; apply it
from the patch directory:

```sh
git -C ../olcrtc apply <repo>/plugin-olcrtc/patches/0001-keep-embedded-name-dictionaries.patch
pwsh ./compile-olcrtc.ps1 -Abis arm64-v8a,armeabi-v7a,x86_64,x86
cd V2rayNG && ./gradlew -p ../plugin-olcrtc assembleRelease
```

`compile-olcrtc.ps1` honors `OLCRTC_REPO`, `OLCRTC_NDK`, `ANDROID_HOME`/`ANDROID_NDK_HOME`, and expects cgo, because
Android 11+ SELinux blocks Go's netlink-based interface enumeration. The plugin keeps its own `gradle.properties`
because the universal APK (about 130 MB of `.so`) exceeds the default 512 MB Gradle heap during packaging.

### TrustTunnel (`plugin-trusttunnel`)

The client library is built from the pristine `TrustTunnelClient` submodule plus the thin C++ entry point in
`plugin-trusttunnel/native/tt_socks_main.cpp`, with AdGuard's Conan recipes:

```powershell
pwsh ./bootstrap-trusttunnel.ps1     # exports conan recipes (needs Conan, Python, Git-bash)
pwsh ./compile-trusttunnel.ps1       # cmake+NDK, stages libttclient.so for 4 ABIs
cd V2rayNG; ./gradlew -p ../plugin-trusttunnel assembleRelease
```

### NaiveProxy (`naiveproxy-plugin`)

The NaiveProxy plugin is not built or published by this repository: it is the SagerNet-compatible plugin built and
released by [klzgrad/naiveproxy](https://github.com/klzgrad/naiveproxy/releases) (`apk/`, package
`io.nekohasekai.sagernet.plugin.naive`). The app only consumes it through the native-plugin contract described in
[docs/naiveproxy/DESIGN.md](naiveproxy/DESIGN.md); take the APK from that project's releases, signed with its
author's key.

## Signing

The app reads an untracked `V2rayNG/signing.properties` and uses it for the `release` build type; without the
file the release variant stays unsigned and every APK you produce is signed with the Android debug key
(`CN=Android Debug`). Debug signing ties each APK to one machine and forces an uninstall before the first
release-signed build, so a public channel needs the release key below.

```properties
storeFile=F:/v2rayng-keystore/v2rayPLC-release.jks
storePassword=<password>
keyAlias=v2rayplc
keyPassword=<password>
```

Create the key once, and keep it with its password off the repository and off the build machine:

```powershell
keytool -genkeypair -keystore F:\v2rayng-keystore\v2rayPLC-release.jks -alias v2rayplc `
  -keyalg RSA -keysize 4096 -validity 10000 -storetype PKCS12 `
  -dname "CN=v2rayPLC, OU=Release, O=v2rayPLC, L=Yekaterinburg, ST=Sverdlovsk Oblast, C=RU"
```

In a PKCS12 store the key password must equal the store password, so set both to the same value. Then
`assembleRelease` produces signed APKs and `assemblePlaystoreDebug` is unaffected. CI keeps the upstream
contract: `assembleRelease` with `-Pandroid.injected.signing.*`, which fills the same fields when no release
signing config is defined. Verify an artifact and read its certificate without installing it:

```powershell
F:\AndroidSdk\build-tools\37.0.0\apksigner.bat verify --print-certs `
  V2rayNG\app\build\outputs\apk\playstore\release\app-playstore-arm64-v8a-release.apk
```

Losing the keystore or its password means an installed copy can never be updated again — the device rejects
an APK signed with a different key and the user has to uninstall and reconfigure. Back it up off-machine.

The three plugin projects (`plugin-csqtt`, `plugin-olcrtc`, `plugin-trusttunnel`) read the same
`../signing.properties` file, so `assembleRelease` signs them with the same key; build them with the app
wrapper, `gradlew.bat -p ..\plugin-csqtt assembleRelease`. The NaiveProxy plugin is released by
[klzgrad/naiveproxy](https://github.com/klzgrad/naiveproxy/releases) under its author's key and is not built here.
