package com.v2ray.ang.naive

import com.v2ray.ang.util.Utils

/**
 * One local SOCKS listener backed by a naive upstream.
 *
 * [proxyUrl] carries credentials and must never be logged (AGENTS.md secret-redaction rule).
 */
data class NaiveEndpoint(
    val localPort: Int,
    val proxyUrl: String,
    val extraHeaders: String? = null,
    val hostResolverRules: String? = null,
    val insecureConcurrency: Int? = null,
)

/**
 * Process-local staging of endpoints produced while building a config.
 *
 * Two scopes exist:
 *  - the global scope, reset at the start of each runtime config build
 *    (CoreConfigManager.getV2rayConfig) and consumed by NaiveProcess.start();
 *  - a thread-local capture scope used by the latency-test path (NaiveTestSupport) so parallel
 *    per-node tests never share or pollute the runtime staging.
 *
 * [register] assigns a free local port and consolidates endpoints that share the same upstream
 * (proxy URL + global options) onto one listener, so a group of identical nodes runs one process.
 * Keeping this inside the naive package avoids touching upstream state.
 */
object NaiveRuntime {

    private class Scope {
        val endpoints = mutableListOf<NaiveEndpoint>()
        val portByUpstream = HashMap<String, Int>()
        val usedPorts = HashSet<Int>()
    }

    private val global = Scope()
    private val captureScope = ThreadLocal<Scope?>()

    private fun active(): Scope = captureScope.get() ?: global

    @Synchronized
    fun reset() {
        global.endpoints.clear()
        global.portByUpstream.clear()
        global.usedPorts.clear()
    }

    /** Low-level append into the active scope (used by tests and [register]). */
    @Synchronized
    fun add(endpoint: NaiveEndpoint) {
        val scope = active()
        scope.endpoints.add(endpoint)
        scope.usedPorts.add(endpoint.localPort)
    }

    @Synchronized
    fun snapshot(): List<NaiveEndpoint> = global.endpoints.toList()

    /**
     * Stage [template] (its localPort is a placeholder) and return the local port to use.
     * Identical upstreams reuse the port assigned earlier in the same scope.
     */
    @Synchronized
    fun register(template: NaiveEndpoint): Int {
        val scope = active()
        val key = upstreamKey(template)
        scope.portByUpstream[key]?.let { return it }

        var port = Utils.findRandomFreePort()
        while (port in scope.usedPorts) port = Utils.findRandomFreePort()

        scope.endpoints.add(template.copy(localPort = port))
        scope.usedPorts.add(port)
        scope.portByUpstream[key] = port
        return port
    }

    /**
     * Run [block] (a config build) with an isolated capture scope, returning its result together
     * with the endpoints staged during the build. The global runtime scope is left untouched.
     */
    fun <T> capture(block: () -> T): Pair<T, List<NaiveEndpoint>> {
        val scope = Scope()
        captureScope.set(scope)
        try {
            val result = block()
            return result to scope.endpoints.toList()
        } finally {
            captureScope.set(null)
        }
    }

    private fun upstreamKey(e: NaiveEndpoint): String = listOf(
        e.proxyUrl,
        e.extraHeaders.orEmpty(),
        e.hostResolverRules.orEmpty(),
        e.insecureConcurrency?.toString().orEmpty(),
    ).joinToString("\u0000")
}