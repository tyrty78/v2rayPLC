package com.v2ray.ang.olcrtc

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * An isolated set of olcrtc client processes — ONE process per endpoint (no consolidation).
 * Each process is launched as `libolcrtc.so <config.yaml>` in our process; because v2rayNG
 * excludes its own package from the VPN, these child processes (same UID) bypass the tun
 * automatically — no socket protection is required. olcrtc tunnels TCP only (SOCKS CONNECT),
 * so the UDP/DNS workaround is applied by CoreConfigManager (naive-style gate extended to
 * OLCRTC). Carrier hostname resolution uses the configured net.dns via the pure-Go resolver,
 * and carrier HTTPS verification uses the Android system CA directory that Go probes on
 * Android — no external CA bundle is needed (unlike TrustTunnel).
 *
 * The olcrtc CLI has no internal recovery loop: it exits when the conference link dies
 * fatally (the transport itself reconnects on transient failures). A per-process supervisor
 * therefore restarts an unexpectedly exited process a bounded number of times so Xray does
 * not sit on a dead SOCKS hop ("closed pipe") until a manual restart.
 *
 * A companion owns its processes and config files; [close] tears them down. The runtime path
 * (OlcProcess) keeps one global companion; the latency-test path creates short-lived ones.
 *
 * Joining a conference takes tens of seconds, so the runtime path must not wait for the listener
 * while the service starts: [startAsync] launches the processes and reports readiness from the
 * companion's own thread, and [start] keeps the blocking wait for callers already on a background
 * dispatcher (the latency-test path).
 */
class OlcCompanion private constructor(private val items: List<Running>) {

    @Volatile
    private var closed = false

    /** True once at least one local listener accepts connections; false while still connecting. */
    @Volatile
    private var ready = false

    private class Running(
        val endpoint: OlcEndpoint,
        val executable: String,
        val configFile: File,
        val workDir: File,
    ) {
        @Volatile
        var process: Process? = null

        @Volatile
        var closed = false

        /** Launch the process and supervise it until [closed] or the restart budget runs out. */
        fun start() {
            process = launch()
            val thread = Thread { supervise() }
            thread.isDaemon = true
            thread.start()
        }

        private fun launch(): Process {
            val builder = ProcessBuilder(executable, configFile.absolutePath)
                .directory(workDir)
                .redirectErrorStream(true)
            val p = builder.start()
            drain(p)
            return p
        }

        private fun supervise() {
            var restarts = 0
            while (!closed) {
                val p = process ?: return
                val startedAt = System.currentTimeMillis()
                // drain() already consumes stdout; waitFor() reaps the exit status.
                val code = try {
                    p.waitFor()
                } catch (_: InterruptedException) {
                    return
                }
                if (closed) return
                LogUtil.w(AppConfig.TAG, "OLC: process exited code=$code port=${endpoint.localPort}")
                if (System.currentTimeMillis() - startedAt > STABLE_UPTIME_MS) restarts = 0
                if (restarts >= MAX_RESTARTS) {
                    LogUtil.e(AppConfig.TAG, "OLC: restart budget exhausted port=${endpoint.localPort}")
                    return
                }
                restarts++
                try {
                    Thread.sleep(RESTART_DELAY_MS)
                } catch (_: InterruptedException) {
                    return
                }
                if (closed) return
                try {
                    process = launch()
                    LogUtil.w(AppConfig.TAG, "OLC: restarted attempt=$restarts port=${endpoint.localPort}")
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "OLC: failed to restart port=${endpoint.localPort}", e)
                    return
                }
            }
        }

        fun close() {
            closed = true
            try {
                process?.destroy()
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "OlcCompanion: failed to destroy process", e)
            }
            try {
                configFile.delete()
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "OlcCompanion: failed to delete config file", e)
            }
        }

        /**
         * Drain output so the process never blocks on a full pipe; forward to logcat for
         * on-device diagnostics. Warn (not info) because the app's default log level is
         * "warning" and LogUtil filters INFO at that setting. The client never prints
         * credentials or the config.
         */
        private fun drain(process: Process) {
            val thread = Thread {
                try {
                    process.inputStream.bufferedReader().forEachLine { line ->
                        LogUtil.w(AppConfig.TAG, "OLC: $line")
                    }
                } catch (_: Exception) {
                    // Stream closes when the process is destroyed.
                }
            }
            thread.isDaemon = true
            thread.start()
        }
    }

    fun close() {
        closed = true
        for (item in items) item.close()
    }

    /** Whether a local listener is up, i.e. the tunnel can carry traffic. */
    fun isReady(): Boolean = ready

    /**
     * Blocks until a local listener accepts a connection, or throws when none ever does.
     *
     * A profile may name several rooms, and each room is its own process and port (see
     * docs/olcrtc/DESIGN.md §10). One room that never joins must not fail the session while
     * another one carries traffic, so a timeout is fatal only when no listener came up at all;
     * the rooms that stay down are logged and the balancer simply does not use them.
     */
    private fun awaitReady(endpoints: List<OlcEndpoint>) {
        val deadline = System.currentTimeMillis() + READY_TIMEOUT_MS
        val listening = LinkedHashSet<Int>()
        while (true) {
            if (closed) throw IllegalStateException("olcrtc companion closed before any listener became ready")
            endpoints.mapNotNullTo(listening) { endpoint -> endpoint.localPort.takeIf { accepts(it) } }
            if (listening.isNotEmpty()) break
            if (System.currentTimeMillis() >= deadline) {
                throw IllegalStateException(
                    "olcrtc listener on port(s) ${endpoints.joinToString { it.localPort.toString() }} did not become ready"
                )
            }
            Thread.sleep(READY_POLL_MS)
        }
        ready = true
        // Warn, not info: the app's default log level filters INFO, and this marker is
        // how a support log shows that the conference join finally completed.
        LogUtil.w(AppConfig.TAG, "OLC: listener ready port(s)=${listening.joinToString()}")

        // The remaining rooms keep joining; the balancer picks each one up as soon as it
        // appears, so a room that never does only costs its own process.
        while (listening.size < endpoints.size) {
            if (closed) return
            if (System.currentTimeMillis() >= deadline) {
                LogUtil.w(
                    AppConfig.TAG,
                    "OLC: listener(s) still down after ${READY_TIMEOUT_MS / 1000}s port(s)=" +
                        endpoints.filter { it.localPort !in listening }
                            .joinToString { it.localPort.toString() }
                )
                return
            }
            Thread.sleep(READY_POLL_MS)
            endpoints.mapNotNullTo(listening) { endpoint -> endpoint.localPort.takeIf { accepts(it) } }
        }
    }

    /** True when the local SOCKS listener accepts a connection. */
    private fun accepts(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(AppConfig.LOOPBACK, port), 500) }
        true
    } catch (_: Exception) {
        false
    }

    /** Wait for readiness off the caller's thread; report a timeout once unless already closed. */
    private fun awaitReadyInBackground(endpoints: List<OlcEndpoint>, onTimeout: (Exception) -> Unit) {
        val thread = Thread {
            try {
                awaitReady(endpoints)
            } catch (e: Exception) {
                // A companion stopped by the service (stop, reload, another profile) must not
                // report a failure for a session the user has already abandoned.
                if (closed) return@Thread
                onTimeout(e)
            }
        }
        thread.isDaemon = true
        thread.start()
    }

    companion object {
        // A WebRTC conference join and the first media frames can take tens of seconds on a slow
        // carrier, and the SFU may take a while before it forwards the peer's track; olcbox allows
        // the same step 60 s.
        internal const val READY_TIMEOUT_MS = 60_000L
        private const val READY_POLL_MS = 200L
        private const val MAX_RESTARTS = 3
        private const val RESTART_DELAY_MS = 2_000L
        private const val STABLE_UPTIME_MS = 60_000L

        /**
         * Start one process per endpoint and wait until a listener accepts connections.
         * Blocks for up to [READY_TIMEOUT_MS]; call it only on a background dispatcher.
         * On any failure the partial set is torn down and the error rethrown.
         */
        fun start(context: Context, endpoints: List<OlcEndpoint>): OlcCompanion {
            if (endpoints.isEmpty()) return OlcCompanion(emptyList())
            val companion = launch(context, endpoints)
            try {
                companion.awaitReady(endpoints)
                LogUtil.i(AppConfig.TAG, "OlcCompanion: started ${endpoints.size} process(es)")
                return companion
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "OlcCompanion: failed to start", e)
                companion.close()
                throw e
            }
        }

        /**
         * Start one process per endpoint and report readiness from a background thread, so the
         * caller (the service start path) never blocks on a conference join. Process launch
         * failures still throw synchronously; no listener up within [READY_TIMEOUT_MS] is
         * reported to [onTimeout] instead.
         */
        fun startAsync(
            context: Context,
            endpoints: List<OlcEndpoint>,
            onTimeout: (Exception) -> Unit,
        ): OlcCompanion {
            if (endpoints.isEmpty()) return OlcCompanion(emptyList())
            val companion = launch(context, endpoints)
            companion.awaitReadyInBackground(endpoints, onTimeout)
            return companion
        }

        /** Launch one process per endpoint; on a launch failure tear down the partial set and rethrow. */
        private fun launch(context: Context, endpoints: List<OlcEndpoint>): OlcCompanion {
            val executable = OlcPlugin.findExecutable(context)
                ?: throw IllegalStateException("OlcRTC plugin is not installed")

            // The CLI requires a runtime data directory; embedded name dictionaries are used
            // unless override files exist there, so an empty private directory suffices.
            val dataDir = File(context.filesDir, "olcrtc-data")
            dataDir.mkdirs()

            val running = mutableListOf<Running>()
            try {
                for (endpoint in endpoints) {
                    val configFile = File(context.filesDir, "olcrtc-${endpoint.localPort}.yaml")
                    configFile.writeText(OlcConfig.render(endpoint, dataDir.absolutePath))
                    val item = Running(endpoint, executable, configFile, context.filesDir)
                    item.start()
                    running.add(item)
                }
                return OlcCompanion(running)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "OlcCompanion: failed to start", e)
                for (item in running) item.close()
                throw e
            }
        }
    }
}

/**
 * The runtime companion tied to the core lifecycle (CoreServiceManager launch/stop).
 * Test measurements use isolated [OlcCompanion] instances instead, so they never disturb
 * a live connection.
 */
object OlcProcess {
    private var current: OlcCompanion? = null

    /**
     * Bring the olcrtc client(s) for the selected profile up and return without waiting for their
     * listeners: the start path runs on the service's main thread, where a conference join must
     * not block. [onTimeout] runs on the companion's own thread when no listener came up within
     * [OlcCompanion.READY_TIMEOUT_MS].
     */
    @Synchronized
    fun start(context: Context, onTimeout: (Exception) -> Unit) {
        stop()
        val endpoints = OlcRuntime.snapshot()
        if (endpoints.isEmpty()) return
        current = OlcCompanion.startAsync(context, endpoints, onTimeout)
    }

    @Synchronized
    fun stop() {
        current?.close()
        current = null
    }

    /**
     * True when no olcrtc client is staged or a staged listener is already up. The failover
     * monitor uses it to stop judging a tunnel that is still connecting: a conference join takes
     * tens of seconds, and probing meanwhile would rotate away from a profile that is about to
     * come up. With several rooms it reports ready as soon as one room carries traffic.
     */
    @Synchronized
    fun isReady(): Boolean = current?.isReady() != false
}