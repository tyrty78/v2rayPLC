package com.v2ray.ang.dto

/**
 * The local proxy an app-initiated URL fetch (subscription update, geo assets, update check, IP
 * info, ruleset import, per-app list) may use, or [DIRECT] when it has to be issued without one.
 *
 * [port] is the port of a local core inbound. The protocol matters because the app-facing inbounds
 * depend on the core and the profile: the Xray configuration declares only a socks inbound on the
 * socks port, while the HTTP inbound one port above it exists only for the non-Xray core
 * (CoreConfigManager.configureInbounds). Dialing the socks port with the HTTP proxy protocol fails
 * for every Xray profile.
 */
data class UrlFetchProxy(
    val port: Int,
    val protocol: Protocol = Protocol.HTTP,
) {

    /** Transport spoken to the local inbound at [port]. */
    enum class Protocol {
        /** HTTP proxy: absolute-form requests, CONNECT tunnelling for HTTPS. */
        HTTP,

        /** SOCKS5 proxy: the whole stream is tunnelled. */
        SOCKS,
    }

    /** True when [port] is 0, i.e. the fetch must not be sent to a local proxy at all. */
    val isDirect: Boolean
        get() = port == 0

    /**
     * True when the fetch goes to the local HTTP inbound, which is the only inbound that carries
     * proxy credentials as a request header (`Proxy-Authorization`).
     */
    val usesHttpInbound: Boolean
        get() = !isDirect && protocol == Protocol.HTTP

    companion object {
        /** No local proxy hop: the request is issued directly. */
        val DIRECT = UrlFetchProxy(port = 0)
    }
}
