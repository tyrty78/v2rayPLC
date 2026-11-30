package com.v2ray.ang.trusttunnel

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem

/**
 * Maps a TRUSTTUNNEL profile to TrustTunnel client options and the CLI TOML config.
 *
 * Field reuse: username/password reuse the existing ProfileItem fields; server/serverPort hold
 * the first endpoint address (display / tcping). The full address list lives in ttAddresses
 * (canonical comma-separated; newline also accepted on input). See docs/trusttunnel/DESIGN.md.
 */
object TtOptions {
    const val DEFAULT_TLS_PROFILE = "chrome"
    const val DEFAULT_UPSTREAM_PROTOCOL = "http2"

    val TLS_PROFILES = TtFmt.TLS_PROFILES
    val UPSTREAM_PROTOCOLS = listOf("http2", "http3")

    fun tlsProfileName(profile: ProfileItem): String =
        profile.ttTlsProfile?.takeIf { it in TLS_PROFILES } ?: DEFAULT_TLS_PROFILE

    fun upstreamProtocol(profile: ProfileItem): String =
        profile.ttUpstreamProtocol?.takeIf { it in UPSTREAM_PROTOCOLS } ?: DEFAULT_UPSTREAM_PROTOCOL

    /** Canonical address list; falls back to server:serverPort when ttAddresses is empty. */
    fun addresses(profile: ProfileItem): List<String> {
        val list = profile.ttAddresses.orEmpty()
            .split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (list.isNotEmpty()) return list
        val server = profile.server.orEmpty()
        return if (server.isBlank()) emptyList() else listOf("$server:${profile.serverPort ?: "443"}")
    }

    fun dnsUpstreams(profile: ProfileItem): List<String> =
        profile.ttDnsUpstreams.orEmpty().split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun endpoint(profile: ProfileItem, localPort: Int): TtEndpoint = TtEndpoint(
        localPort = localPort,
        hostname = profile.ttHostname.orEmpty(),
        addresses = addresses(profile),
        hasIpv6 = profile.ttHasIpv6,
        username = profile.username.orEmpty(),
        password = profile.password.orEmpty(),
        clientRandom = profile.ttClientRandom?.takeIf { it.isNotBlank() },
        clientRandomAuthKey = profile.ttClientRandomAuthKey?.takeIf { it.isNotBlank() },
        skipVerification = profile.ttSkipVerification,
        certificatePem = profile.ttCertificate?.takeIf { it.isNotBlank() },
        upstreamProtocol = upstreamProtocol(profile),
        tlsProfile = tlsProfileName(profile),
        antiDpi = profile.ttAntiDpi,
        customSni = profile.ttCustomSni?.takeIf { it.isNotBlank() },
        dnsUpstreams = dnsUpstreams(profile),
        name = profile.remarks.takeIf { it.isNotBlank() },
    )
}

/**
 * Renders the TrustTunnel CLI TOML config for one endpoint.
 *
 * Top-level routing is fixed (vpn_mode "general", killswitch off, post-quantum on, no exclusions);
 * only [listener.socks] is emitted — [listener.tun] is intentionally absent because v2rayNG owns
 * the tun device and reaches the client through the local SOCKS hop. Credentials stay in an
 * app-private file and are never logged.
 */
internal object TtConfig {

    fun render(e: TtEndpoint): String = buildString {
        appendLine("loglevel = \"info\"")
        appendLine("vpn_mode = \"general\"")
        appendLine("killswitch_enabled = false")
        appendLine("post_quantum_group_enabled = true")
        appendLine("exclusions = []")
        appendLine()
        appendLine("[endpoint]")
        appendLine("hostname = ${tomlString(e.hostname)}")
        appendLine("addresses = ${tomlArray(e.addresses)}")
        appendLine("has_ipv6 = ${e.hasIpv6 ?: true}")
        appendLine("username = ${tomlString(e.username)}")
        appendLine("password = ${tomlString(e.password)}")
        e.clientRandom?.let { appendLine("client_random = ${tomlString(it)}") }
        e.clientRandomAuthKey?.let { appendLine("client_random_auth_key = ${tomlString(it)}") }
        appendLine("skip_verification = ${e.skipVerification ?: false}")
        e.certificatePem?.let { appendLine("certificate = ${tomlMultiline(it)}") }
        appendLine("upstream_protocol = ${tomlString(e.upstreamProtocol)}")
        appendLine("tls_profile = ${tomlString(e.tlsProfile)}")
        appendLine("anti_dpi = ${e.antiDpi ?: false}")
        e.customSni?.let { appendLine("custom_sni = ${tomlString(it)}") }
        if (e.dnsUpstreams.isNotEmpty()) appendLine("dns_upstreams = ${tomlArray(e.dnsUpstreams)}")
        e.name?.let { appendLine("name = ${tomlString(it)}") }
        appendLine()
        appendLine("[listener.socks]")
        appendLine("address = ${tomlString("${AppConfig.LOOPBACK}:${e.localPort}")}")
    }

    private fun tomlArray(items: List<String>): String =
        items.joinToString(prefix = "[", postfix = "]", separator = ", ") { tomlString(it) }

    /** TOML basic string: escape backslash, quote and control characters. */
    private fun tomlString(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when {
                c == '\\' -> sb.append("\\\\")
                c == '"' -> sb.append("\\\"")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u").append(String.format("%04X", c.code))
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }

    /** TOML multiline basic string for PEM chains; newlines stay literal, \ and " are escaped. */
    private fun tomlMultiline(pem: String): String {
        val escaped = pem.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"\"\"\n$escaped\n\"\"\""
    }
}