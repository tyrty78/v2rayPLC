package com.v2ray.ang.csqtt

/**
 * Server-assigned TUN parameters carried by the csqtt CONFIG event.
 *
 * The csqtt server assigns the tunnel client IP and DNS servers at session setup and the
 * client reports them as `CONFIG {"config":"TUNCONF:<clientIp>:<dns1,dns2>"}`. The VPN
 * interface must use that /32 address and those DNS servers (the native csqtt app builds
 * its TUN from the same values); v2rayNG's default interface address/DNS are not routable
 * by the server. Pure parser so the format decision is JVM-testable.
 */
data class CsqttTunConfig(
    val clientIp: String,
    val dnsServers: List<String>,
) {
    companion object {
        /** The native csqtt app always uses this MTU for the tunnel interface. */
        const val MTU = 1500

        /** Same fallback DNS the native csqtt app uses when the server sends none valid. */
        const val FALLBACK_DNS = "77.88.8.8"

        private const val PREFIX = "TUNCONF:"
        private val CONFIG_JSON = Regex("\"config\"\\s*:\\s*\"([^\"]*)\"")
        private val IPV4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

        /** Extracts the TUNCONF string from a CONFIG event JSON payload and parses it. */
        fun fromEventPayload(payload: String): CsqttTunConfig? {
            val raw = CONFIG_JSON.find(payload)?.groupValues?.get(1) ?: return null
            return parse(raw)
        }

        /** Parses `TUNCONF:<clientIp>:<dns1,dns2>`; null when the address is not usable. */
        fun parse(raw: String): CsqttTunConfig? {
            val s = raw.trim()
            if (!s.startsWith(PREFIX)) return null
            val parts = s.substring(PREFIX.length).split(":")
            val ip = parts.getOrNull(0)?.trim().orEmpty()
            if (!isIpv4(ip)) return null
            // Mirror the native app: keep only valid IPv4 DNS servers, fall back when none.
            val dns = parts.getOrNull(1)
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { isIpv4(it) }
                .orEmpty()
            return CsqttTunConfig(ip, dns.ifEmpty { listOf(FALLBACK_DNS) })
        }

        private fun isIpv4(s: String): Boolean {
            val m = IPV4.matchEntire(s) ?: return false
            return m.groupValues.drop(1).all { octet ->
                val n = octet.toIntOrNull() ?: return false
                n in 0..255
            }
        }
    }
}