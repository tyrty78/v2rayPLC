package com.v2ray.ang.openflux

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import java.net.URI

/**
 * One local SOCKS listener backed by an OpenFlux carrier.
 *
 * OpenFlux runs as a CLI client (`libopenflux.so`) that opens a local SOCKS5 listener once its
 * carrier reaches the exit node, so the app stages one endpoint per profile. [url] is the
 * carrier resource (a Telemost link, a document URL, a Mail.ru weblink, a Cups room list or a
 * `host:port` for the direct carrier) and [key] is the optional OpenFlux session secret:
 * both are secrets-adjacent and must never be logged (AGENTS.md secret-redaction rule).
 */
data class OfEndpoint(
    val localPort: Int,
    val transport: String,
    val url: String,
    val key: String? = null,
)

/**
 * Maps an OPENFLUX profile to the OpenFlux CLI arguments.
 *
 * The carrier carries the tunnel; the server side owns egress (it hands every flow to its local
 * xray through the server's `--exit-socks`), while this side only needs the carrier resource and,
 * optionally, the same session secret as the exit node. See docs/openflux/DESIGN.md.
 */
object OfOptions {
    /** Carriers this build offers. Names are OpenFlux's own `--transport` values. */
    val TRANSPORTS = listOf(
        "telemost",
        "yandex",
        "vyandex",
        "boards",
        "mailru",
        "cupsonline",
        "avito",
        "direct",
    )

    /**
     * Default carrier. Telemost needs only a meeting link on both peers, so a fresh node can be
     * used without an account-specific document or token.
     */
    const val DEFAULT_TRANSPORT = "telemost"

    /** The direct carrier is a session-only transport and refuses to start without a secret. */
    const val DIRECT_TRANSPORT = "direct"

    fun transport(profile: ProfileItem): String =
        profile.ofTransport?.trim()?.takeIf { it in TRANSPORTS } ?: DEFAULT_TRANSPORT

    fun url(profile: ProfileItem): String = profile.ofUrl.orEmpty().trim()

    /** Session secret (AES-256-GCM passphrase); null when the tunnel runs unencrypted. */
    fun key(profile: ProfileItem): String? = profile.ofKey?.takeIf { it.isNotBlank() }

    fun endpoint(profile: ProfileItem, localPort: Int): OfEndpoint = OfEndpoint(
        localPort = localPort,
        transport = transport(profile),
        url = url(profile),
        key = key(profile),
    )

    /**
     * Carriers whose `--url` is not a URL at all: Cups takes the exit's base64 room list and
     * Avito a room id, so the caption names the service instead of showing that blob.
     */
    private val CARRIER_HOSTS = mapOf(
        "cupsonline" to "cups.online",
        "avito" to "code.avito.ru",
    )

    /**
     * The profile-list caption. OpenFlux has no single endpoint for most carriers, so `server`
     * shows the carrier's host, or the service/carrier name when the URL carries none: display
     * only, the profile's identity lives in transport+url.
     */
    fun displayServer(transport: String, url: String): String {
        val carrier = transport.trim()
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return carrier
        runCatching { URI(trimmed) }.getOrNull()?.host?.takeIf { it.isNotBlank() }?.let { return it }
        // A `host:port` (the direct carrier).
        val head = trimmed.substringBefore('/')
        val colon = head.lastIndexOf(':')
        if (colon > 0) {
            val port = head.substring(colon + 1)
            if (port.isNotEmpty() && port.all { it.isDigit() }) return head.substring(0, colon)
        }
        return CARRIER_HOSTS[carrier] ?: carrier
    }

    /**
     * CLI arguments for one endpoint. Pure so the command line is unit-testable.
     *
     * [keyFile] is the path of the session secret written by the caller (null when the profile
     * carries no key) and [cookieStore] the private cookie jar the client may write.
     */
    fun args(
        endpoint: OfEndpoint,
        keyFile: String?,
        cookieStore: String,
    ): List<String> {
        val args = mutableListOf(
            "--role=client",
            "--inbound=socks5",
            "--socks5=${AppConfig.LOOPBACK}:${endpoint.localPort}",
            "--cookie-store=$cookieStore",
        )
        if (endpoint.transport == DIRECT_TRANSPORT) {
            // The direct carrier exists only in a session (openflux's own limitation): it needs
            // --transports with a priority and the exit's address instead of --url.
            args += "--transports=direct:100"
            args += "--direct-dial=${endpoint.url}"
        } else {
            args += "--transport=${endpoint.transport}"
            args += "--url=${endpoint.url}"
        }
        if (!keyFile.isNullOrBlank()) {
            args += "--encryption-key-file=$keyFile"
        }
        return args
    }
}
