package com.v2ray.ang.naive

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.extension.isNotNullEmpty
import com.v2ray.ang.util.Utils

/**
 * Maps a NAIVE profile to naive client options.
 *
 * Field reuse (no ProfileItem changes) is documented in docs/naiveproxy/DESIGN.md §5:
 * network -> upstream transport (https/quic), headers -> extra-headers,
 * host -> host-resolver-rules, mode -> insecure-concurrency.
 */
object NaiveOptions {
    const val TRANSPORT_HTTPS = "https"
    const val TRANSPORT_QUIC = "quic"

    fun isQuic(profile: ProfileItem): Boolean =
        profile.network.equals(TRANSPORT_QUIC, ignoreCase = true)

    /** Build the naive proxy URL: https://user:pass@host:port or quic://user:pass@host:port. */
    fun proxyUrl(profile: ProfileItem): String {
        val scheme = if (isQuic(profile)) TRANSPORT_QUIC else TRANSPORT_HTTPS
        val host = Utils.getIpv6Address(profile.server.orEmpty())
        val port = profile.serverPort?.toIntOrNull() ?: 443
        val auth = if (profile.username.isNotNullEmpty()) {
            Utils.encodeURIComponent(profile.username.orEmpty()) + ":" +
                Utils.encodeURIComponent(profile.password.orEmpty()) + "@"
        } else {
            ""
        }
        return "$scheme://$auth$host:$port"
    }

    fun endpoint(profile: ProfileItem, localPort: Int): NaiveEndpoint = NaiveEndpoint(
        localPort = localPort,
        proxyUrl = proxyUrl(profile),
        extraHeaders = profile.headers?.takeIf { it.isNotBlank() },
        hostResolverRules = profile.host?.takeIf { it.isNotBlank() },
        insecureConcurrency = profile.mode?.toIntOrNull()?.takeIf { it > 0 },
    )
}