package com.v2ray.ang.olcrtc

import com.v2ray.ang.util.Utils

/**
 * One local SOCKS listener backed by an olcrtc endpoint (carrier room + transport).
 *
 * [key] and [token] carry secrets and must never be logged (AGENTS.md secret-redaction rule).
 */
data class OlcEndpoint(
    val localPort: Int,
    val auth: String,
    val transport: String,
    val room: String,
    val key: String,
    val token: String? = null,
    val dns: String = OlcOptions.DEFAULT_DNS,
    val vp8Fps: Int? = null,
    val vp8Batch: Int? = null,
    val seiFps: Int? = null,
    val seiBatch: Int? = null,
    val seiFrag: Int? = null,
    val seiAckMs: Int? = null,
)

/**
 * Process-local staging of endpoints produced while building a config.
 *
 * Mirrors TtRuntime semantics (global scope reset per runtime build; thread-local capture
 * scope for the latency-test path): olcrtc runs ONE process per endpoint (no listener
 * consolidation), so [register] always assigns a fresh free port and never reuses a port
 * for an identical upstream.
 */
object OlcRuntime {

    private class Scope {
        val endpoints = mutableListOf<OlcEndpoint>()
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
    fun add(endpoint: OlcEndpoint) {
        val scope = active()
        scope.endpoints.add(endpoint)
        scope.usedPorts.add(endpoint.localPort)
    }

    @Synchronized
    fun snapshot(): List<OlcEndpoint> = global.endpoints.toList()

    /** Stage [template] (its localPort is a placeholder) and return a fresh free local port. */
    @Synchronized
    fun register(template: OlcEndpoint): Int {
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
    fun <T> capture(block: () -> T): Pair<T, List<OlcEndpoint>> {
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