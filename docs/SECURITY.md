# Security notes

This page records the security decisions that are not obvious from the code, including the
risks this fork accepts on purpose. It was written during the 2.4.5 review pass.

## Native transport plugins

The SagerNet native-plugin contract is a discovery protocol only: a plugin advertises
`io.nekohasekai.sagernet.plugin.ACTION_NATIVE_PLUGIN`, a metadata id (`csqtt-plugin`,
`olcrtc-plugin`, `trusttunnel-plugin`, `naive-plugin`) and an exported `ContentProvider`
that answers `sagernet:getExecutable` with a file path. Nothing in the protocol proves who
wrote that file.

`com.v2ray.ang.core.NativePluginTrust` therefore verifies three things before the path is
used, for every plugin separately:

1. the provider belongs to the one pinned package for that transport
   (`com.v2ray.ang.plc.plugin.<name>`, or `io.nekohasekai.sagernet.plugin.naive`);
2. every signer of that package is trusted — the app's own signing certificate for the plugins
   built here, the pinned upstream certificate for NaiveProxy (both lists accept the app
   certificate, so a self-built plugin signed with the app key still works);
3. the returned path is an executable file directly inside that package's `nativeLibraryDir`,
   compared after `canonicalFile`, so `..` or a symlink cannot escape.

The provider is contacted only after checks 1 and 2 pass. A rejected plugin is logged without
any secret and reported to the user as a missing plugin.

When the NaiveProxy author rotates the signing key, refresh `NAIVE_CERT_SHA256` in
`NativePluginTrust.kt`:

```sh
apksigner verify --print-certs naiveproxy-plugin_<version>_<abi>.apk   # lower-case hex digest
```

## Network security configuration

`network_security_config.xml` keeps `cleartextTrafficPermitted="true"` because subscription
URLs and proxy endpoints are user supplied and may be plain HTTP; disabling it would break
those users with no in-app alternative.

User-installed CAs are **not** trusted. A VPN client's own HTTPS traffic (subscriptions,
remote API calls) is exactly what a local MITM proxy targets, and the app has no feature that
needs a private CA.

## Logging

Generated configurations are never written to logcat. The Xray config carries UUIDs,
passwords and private keys, the hev tun2socks config carries the SOCKS username and password,
so both call sites log only the configuration size. `LogUtil` also hides `debug` output unless
the user raises the log level.

## CSQTT worker count

`csqtt://` deep links are untrusted input and may carry `n=<workers>`. `CsqttOptions.clampWorkers`
bounds the value to `1..CsqttOptions.MAX_WORKERS` (64) and falls back to `DEFAULT_WORKERS` for
values that are missing or not positive; the importer and the profile editor apply the same
bound, so a hostile link cannot ask the native client for an unbounded number of carrier
workers.

## Captcha WebViews

The CSQTT captcha flow (automatic and manual) no longer registers a JavaScript interface.
Both WebViews allowed only VK/OK origins, but `addJavascriptInterface` is reachable from any
frame of the allowed page, so an embedded iframe could have forged a captcha result or
stopped the tunnel. The injected interceptor now writes the first result into a page global
and Kotlin polls it with `evaluateJavascript` (`csqtt/CsqttCaptchaJs.kt`), so page JavaScript
has no way to call into the app.

Origin restrictions stay in `CsqttCaptchaUriPolicy`; SSL errors are still cancelled.

## Accepted risk: Tasker / Locale broadcasts

`receiver/TaskerReceiver` stays `exported="true"` and unprotected. It implements the Locale
plugin protocol (`com.twofortyfouram.locale.intent.action.FIRE_SETTING`), which third-party
automation apps use; a signature permission or a sender allowlist would break hosts whose
signatures we cannot pin, and the sender identity (`getSentFromUid`) only exists from API 34.
The payload is limited to a switch and a profile GUID, so a hostile app can start or stop the
tunnel for an already configured profile, but cannot execute commands, read app data or
change settings. The widget receiver (`WidgetProvider`) has the same property for its own
`<applicationId>.action.*` actions.
