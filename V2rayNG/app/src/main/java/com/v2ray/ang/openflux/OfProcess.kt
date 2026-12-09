package com.v2ray.ang.openflux

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * An isolated set of OpenFlux client processes — one process per staged endpoint.
 *
 * Each process is launched as `libopenflux.so <carrier flags>` in our process; because v2rayNG
 * excludes its own package from the VPN, these child processes (same UID) bypass the tun
 * automatically — no socket protection is required. The binary is built with cgo, so it uses
 * libc's resolver and the Android system CA store, like olcrtc; no CA bundle is exported.
 *
 * OpenFlux opens its local SOCKS5 listener only after the carrier reaches the exit node, which
 * on Telemost takes tens of seconds, so the runtime path starts asynchronously ([startAsync]) and
 * reports readiness from a background thread; [start] keeps the blocking wait for callers already
 * on a background dispatcher (the latency-test path).
 *
 * The CLI has its own reconnect logic inside each carrier. A per-process supervisor restarts an
 * unexpectedly exited process a bounded number of times, so Xray does not sit on a dead SOCKS hop
 * until a manual restart.
 *
 * A companion owns its processes, the session-secret file and the cookie jars; [close] tears
 * them down. The runtime path (OfProcess) keeps one global companion; the latency-test path
 * creates short-lived ones.
 */
class OfCompanion private constructor(private val items: List<Running>) {

    @Volatile
    private var closed = false

    /** True once the local listener accepts connections; false while the carrier is still up. */
    @Volatile
    private var ready = false

    private class Running(
        val endpoint: OfEndpoint,
        val executable: String,
        val args: List<String>,
        val workDir: File,
        val keyFile: File?,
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
            val p = ProcessBuilder(listOf(executable) + args)
                .directory(workDir)
                .redirectErrorStream(true)
                .start()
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
                LogUtil.w(AppConfig.TAG, "OF: process exited code=$code port=${endpoint.localPort}")
                if (System.currentTimeMillis() - startedAt > STABLE_UPTIME_MS) restarts = 0
                if (restarts >= MAX_RESTARTS) {
                    LogUtil.e(AppConfig.TAG, "OF: restart budget exhausted port=${endpoint.localPort}")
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
                    LogUtil.w(AppConfig.TAG, "OF: restarted attempt=$restarts port=${endpoint.localPort}")
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "OF: failed to restart port=${endpoint.localPort}", e)
                    return
                }
            }
        }

        fun close() {
            closed = true
            try {
                process?.destroy()
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "OfCompanion: failed to destroy process", e)
            }
            try {
                keyFile?.delete()
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "OfCompanion: failed to delete the session secret file", e)
            }
        }

        /**
         * Drain output so the process never blocks on a full pipe; forward to logcat for
         * on-device diagnostics. Warn (not info) because the app's default log level is
         * "warning" and LogUtil filters INFO at that setting.
         */
        private fun drain(process: Process) {
            val thread = Thread {
                try {
                    process.inputStream.bufferedReader().forEachLine { line ->
                        LogUtil.w(AppConfig.TAG, "OF: $line")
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

    /** Whether the local listener is up, i.e. the carrier reached the exit and traffic can flow. */
    fun isReady(): Boolean = ready

    /** Local ports of the endpoints behind this companion, for callers that reuse its listeners. */
    fun ports(): Set<Int> = items.mapTo(LinkedHashSet()) { it.endpoint.localPort }

    /** Blocks until the local SOCKS listener accepts a connection, or throws on timeout. */
    private fun awaitReady(endpoint: OfEndpoint) {
        val deadline = System.currentTimeMillis() + READY_TIMEOUT_MS
        while (true) {
            if (closed) throw IllegalStateException("openflux companion closed before its listener became ready")
            if (accepts(endpoint.localPort)) break
            if (System.currentTimeMillis() >= deadline) {
                throw IllegalStateException(
                    "openflux listener on port ${endpoint.localPort} did not become ready"
                )
            }
            Thread.sleep(READY_POLL_MS)
        }
        ready = true
        // Warn, not info: the app's default log level filters INFO, and this marker is how a
        // support log shows that the carrier finally came up.
        LogUtil.w(AppConfig.TAG, "OF: listener ready port=${endpoint.localPort}")
    }

    /** True when the local SOCKS listener accepts a connection. */
    private fun accepts(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(AppConfig.LOOPBACK, port), 500) }
        true
    } catch (_: Exception) {
        false
    }

    /** Wait for readiness off the caller's thread; report a timeout once unless already closed. */
    private fun awaitReadyInBackground(endpoint: OfEndpoint, onTimeout: (Exception) -> Unit) {
        val thread = Thread {
            try {
                awaitReady(endpoint)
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
        // A carrier attach (Telemost participant join, document WebSocket, Mail.ru auth) and the
        // exit's handshake can take tens of seconds on a slow link.
        internal const val READY_TIMEOUT_MS = 60_000L
        private const val READY_POLL_MS = 200L
        private const val MAX_RESTARTS = 3
        private const val RESTART_DELAY_MS = 2_000L
        private const val STABLE_UPTIME_MS = 60_000L

        /**
         * Start one process per endpoint and wait until the first listener accepts connections.
         * Blocks for up to [READY_TIMEOUT_MS]; call it only on a background dispatcher.
         * On any failure the partial set is torn down and the error rethrown.
         */
        fun start(context: Context, endpoints: List<OfEndpoint>): OfCompanion {
            if (endpoints.isEmpty()) return OfCompanion(emptyList())
            val companion = launch(context, endpoints)
            try {
                companion.awaitReady(endpoints.first())
                LogUtil.i(AppConfig.TAG, "OfCompanion: started ${endpoints.size} process(es)")
                return companion
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "OfCompanion: failed to start", e)
                companion.close()
                throw e
            }
        }

        /**
         * Start one process per endpoint and report readiness from a background thread, so the
         * caller (the service start path) never blocks on a carrier attach. Process launch
         * failures still throw synchronously; no listener up within [READY_TIMEOUT_MS] is
         * reported to [onTimeout] instead.
         */
        fun startAsync(
            context: Context,
            endpoints: List<OfEndpoint>,
            onTimeout: (Exception) -> Unit,
        ): OfCompanion {
            if (endpoints.isEmpty()) return OfCompanion(emptyList())
            val companion = launch(context, endpoints)
            companion.awaitReadyInBackground(endpoints.first(), onTimeout)
            return companion
        }

        /** Launch one process per endpoint; on a launch failure tear down the partial set and rethrow. */
        private fun launch(context: Context, endpoints: List<OfEndpoint>): OfCompanion {
            val executable = OfPlugin.findExecutable(context)
                ?: throw IllegalStateException("OpenFlux plugin is not installed")

            val running = mutableListOf<Running>()
            try {
                for (endpoint in endpoints) {
                    // The session secret lives in an app-private file that only this process
                    // reads; it is removed with the companion.
                    val keyFile = endpoint.key?.let { secret ->
                        File(context.filesDir, "openflux-${endpoint.localPort}.key").apply {
                            writeText(secret + "\n")
                        }
                    }
                    val cookieStore = File(
                        context.filesDir,
                        "openflux-cookies-${endpoint.transport}.json",
                    ).absolutePath
                    val args = OfOptions.args(endpoint, keyFile?.absolutePath, cookieStore)
                    val item = Running(endpoint, executable, args, context.filesDir, keyFile)
                    item.start()
                    running.add(item)
                }
                return OfCompanion(running)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "OfCompanion: failed to start", e)
                for (item in running) item.close()
                throw e
            }
        }
    }
}

/**
 * The runtime companion tied to the core lifecycle (CoreServiceManager launch/stop).
 * Test measurements use isolated [OfCompanion] instances instead, so they never disturb
 * a live connection.
 */
object OfProcess {
    private var current: OfCompanion? = null
    private var appContext: Context? = null

    /**
     * Bring the OpenFlux client for the selected profile up and return without waiting for its
     * listener: the start path runs on the service's main thread, where a carrier attach must not
     * block. [onTimeout] runs on the companion's own thread when no listener came up within
     * [OfCompanion.READY_TIMEOUT_MS].
     */
    @Synchronized
    fun start(context: Context, onTimeout: (Exception) -> Unit) {
        stop()
        val endpoints = OfRuntime.snapshot()
        if (endpoints.isEmpty()) return
        appContext = context.applicationContext
        current = OfCompanion.startAsync(context, endpoints, onTimeout)
        // The exit serves one client at a time, so the latency-test worker (another process)
        // must find this listener instead of starting a second client: publish its port.
        OfLivePort.publish(context, endpoints)
    }

    @Synchronized
    fun stop() {
        current?.close()
        current = null
        appContext?.let { OfLivePort.clear(it) }
        appContext = null
    }

    /**
     * True when no OpenFlux client is staged or its listener is already up. The failover monitor
     * uses it to stop judging a tunnel that is still attaching to its carrier.
     */
    @Synchronized
    fun isReady(): Boolean = current?.isReady() != false

    /**
     * Ports of the running companion's listeners; empty when nothing is staged. The latency-test
     * path uses it to tell whether its test config already points at a live listener (see
     * OfRuntime.register), since an OpenFlux exit serves one client at a time.
     */
    @Synchronized
    fun ports(): Set<Int> = current?.ports() ?: emptySet()
}
