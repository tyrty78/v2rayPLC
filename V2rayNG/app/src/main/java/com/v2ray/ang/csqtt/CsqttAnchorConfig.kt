package com.v2ray.ang.csqtt

import com.v2ray.ang.AppConfig

/**
 * Minimal Xray "anchor" configuration for a CSQTT profile.
 *
 * csqtt owns the TUN device and tunnels every packet itself, so Xray carries no user
 * traffic for this profile. The daemon is still started (it is the lifecycle authority for
 * [com.v2ray.ang.core.CoreServiceManager.isRunning], the foreground notification and the
 * speed loop) with a trivial loopback SOCKS inbound and a freedom outbound, and tunFd=0 so
 * the native core does not also read the TUN. The real TUN fd is handed to the csqtt client
 * over an abstract UDS by CsqttProcess.
 *
 * The listener takes an ephemeral port, not the user's configured SOCKS port: this inbound is
 * not an app-facing proxy hop (a csqtt profile has none, see SettingsManager.getUrlFetchProxyPort)
 * and a request sent through it would leave directly instead of entering the tunnel. Keeping it
 * off the configured port avoids colliding with it and avoids advertising a proxy that does not
 * tunnel.
 */
internal object CsqttAnchorConfig {

    fun render(socksPort: Int): String = """
        {
          "stats": {},
          "log": { "loglevel": "warning" },
          "policy": {
            "levels": { "8": { "handshake": 4, "connIdle": 300, "uplinkOnly": 1, "downlinkOnly": 1 } },
            "system": { "statsOutboundUplink": true, "statsOutboundDownlink": true }
          },
          "inbounds": [
            {
              "tag": "socks",
              "listen": "${AppConfig.LOOPBACK}",
              "port": $socksPort,
              "protocol": "socks",
              "settings": { "auth": "noauth", "udp": false, "userLevel": 8 }
            }
          ],
          "outbounds": [
            { "tag": "proxy", "protocol": "freedom", "settings": {} },
            { "tag": "direct", "protocol": "freedom", "settings": {} },
            { "tag": "block", "protocol": "blackhole", "settings": { "response": { "type": "http" } } }
          ],
          "routing": { "domainStrategy": "AsIs", "rules": [] },
          "dns": { "hosts": {}, "servers": [] }
        }
    """.trimIndent()
}