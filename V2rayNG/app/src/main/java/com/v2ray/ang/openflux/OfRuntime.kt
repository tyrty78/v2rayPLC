package com.v2ray.ang.openflux

import com.v2ray.ang.util.Utils

/**
 * Process-local staging of OpenFlux endpoints produced while building a config.
 *
 * Mirrors TtRuntime/OlcRuntime semantics (global scope reset per runtime build; thread-local
 * capture scope for the latency-test path). OpenFlux serves one carrier per process, so
 * [register] assigns a fresh free local port for each staged profile and a port is never
 * reused for an identical carrier.
 */
object OfRuntime {

    private class Scope {
        val endpoints = mutableListOf<OfEndpoint>()
        val usedPorts = HashSet<Int>()
    }

    private val global = Scope()
    private val captureScope = ThreadLocal<Scope?>()

    /**
     * Cross-process lookup installed by the Android layer (OfTestSupport): the VPN service runs
     * in `:daemon` while the latency-test worker runs in `:tasks`, so a capture-scope build can
     * only learn a live listener's port from [OfLivePort]. Null in JVM tests.
     */
    internal var livePortResolver: ((OfEndpoint) -> Int?)? = null

    private fun active(): Scope = captureScope.get() ?: global

    @Synchronized
    fun reset() {
        global.endpoints.clear()
        global.usedPorts.clear()
    }

    /** Low-level append into the active scope (used by tests and [register]). */
    @Synchronized
    fun add(endpoint: OfEndpoint) {
        val scope = active()
        scope.endpoints.add(endpoint)
        scope.usedPorts.add(endpoint.localPort)
    }

    @Synchronized
    fun snapshot(): List<OfEndpoint> = global.endpoints.toList()

    /** Stage [template] (its localPort is a placeholder) and return a fresh free local port. */
    @Synchronized
    fun register(template: OfEndpoint): Int {
        val scope = active()
        // A capture scope is the latency-test path: while a live companion is up, an OpenFlux
        // exit serves one client at a time, so a second process behind a fresh port could never
        // handshake. Point the test config at the listener that is already running instead.
        if (scope !== global) {
            global.endpoints.firstOrNull { sameCarrier(it, template) }?.let { live ->
                scope.endpoints.add(template.copy(localPort = live.localPort))
                scope.usedPorts.add(live.localPort)
                return live.localPort
            }
            livePortResolver?.invoke(template)?.let { port ->
                scope.endpoints.add(template.copy(localPort = port))
                scope.usedPorts.add(port)
                return port
            }
        }
        var port = Utils.findRandomFreePort()
        while (port in scope.usedPorts) port = Utils.findRandomFreePort()

        scope.endpoints.add(template.copy(localPort = port))
        scope.usedPorts.add(port)
        return port
    }

    /** True when two endpoints name the same carrier and would share one client process. */
    private fun sameCarrier(a: OfEndpoint, b: OfEndpoint): Boolean =
        a.transport == b.transport && a.url == b.url && a.key == b.key

    /**
     * Run [block] (a config build) with an isolated capture scope, returning its result
     * together with the endpoints staged during the build. The global runtime scope is left
     * untouched.
     */
    fun <T> capture(block: () -> T): Pair<T, List<OfEndpoint>> {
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
