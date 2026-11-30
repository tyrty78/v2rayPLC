package com.v2ray.ang.trusttunnel

import com.v2ray.ang.util.Utils

/**
 * One local SOCKS listener backed by a TrustTunnel endpoint.
 *
 * [username]/[password]/[certificatePem] carry secrets and must never be logged
 * (AGENTS.md secret-redaction rule).
 */
data class TtEndpoint(
    val localPort: Int,
    val hostname: String,
    val addresses: List<String>,
    val hasIpv6: Boolean? = null,
    val username: String,
    val password: String,
    val clientRandom: String? = null,
    val clientRandomAuthKey: String? = null,
    val skipVerification: Boolean? = null,
    val certificatePem: String? = null,
    val upstreamProtocol: String = TtOptions.DEFAULT_UPSTREAM_PROTOCOL,
    val tlsProfile: String = TtOptions.DEFAULT_TLS_PROFILE,
    val antiDpi: Boolean? = null,
    val customSni: String? = null,
    val dnsUpstreams: List<String> = emptyList(),
    val name: String? = null,
)

/**
 * Process-local staging of endpoints produced while building a config.
 *
 * Mirrors NaiveRuntime semantics (global scope reset per runtime build; thread-local capture
 * scope for the latency-test path) with one deliberate difference: TrustTunnel runs ONE process
 * per endpoint (no listener consolidation), so [register] always assigns a fresh free port and
 * never reuses a port for an identical upstream.
 */
object TtRuntime {

    private class Scope {
        val endpoints = mutableListOf<TtEndpoint>()
        val usedPorts = HashSet<Int>()
    }

    private val global = Scope()
    private val captureScope = ThreadLocal<Scope?>()

    private fun active(): Scope = captureScope.get() ?: global

    @Synchronized
    fun reset() {
        global.endpoints.clear()
        global.usedPorts.clear()
    }

    /** Low-level append into the active scope (used by tests and [register]). */
    @Synchronized
    fun add(endpoint: TtEndpoint) {
        val scope = active()
        scope.endpoints.add(endpoint)
        scope.usedPorts.add(endpoint.localPort)
    }

    @Synchronized
    fun snapshot(): List<TtEndpoint> = global.endpoints.toList()

    /** Stage [template] (its localPort is a placeholder) and return a fresh free local port. */
    @Synchronized
    fun register(template: TtEndpoint): Int {
        val scope = active()
        var port = Utils.findRandomFreePort()
        while (port in scope.usedPorts) port = Utils.findRandomFreePort()

        scope.endpoints.add(template.copy(localPort = port))
        scope.usedPorts.add(port)
        return port
    }

    /**
     * Run [block] (a config build) with an isolated capture scope, returning its result together
     * with the endpoints staged during the build. The global runtime scope is left untouched.
     */
    fun <T> capture(block: () -> T): Pair<T, List<TtEndpoint>> {
        val scope = Scope()
        captureScope.set(scope)
        try {
            val result = block()
            return result to scope.endpoints.toList()
        } finally {
            captureScope.set(null)
        }
    }
}