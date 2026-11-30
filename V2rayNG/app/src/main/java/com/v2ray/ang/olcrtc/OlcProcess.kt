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
 */
class OlcCompanion private constructor(private val items: List<Running>) {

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
        for (item in items) item.close()
    }

    companion object {
        // WebRTC conference join can take tens of seconds on slow carriers; olcbox allows 60s.
        private const val READY_TIMEOUT_MS = 30_000L
        private const val READY_POLL_MS = 200L
        private const val MAX_RESTARTS = 3
        private const val RESTART_DELAY_MS = 2_000L
        private const val STABLE_UPTIME_MS = 60_000L

        /** Start one process per endpoint; on any failure tear down the partial set and rethrow. */
        fun start(context: Context, endpoints: List<OlcEndpoint>): OlcCompanion {
            if (endpoints.isEmpty()) return OlcCompanion(emptyList())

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
                for (endpoint in endpoints) awaitReady(endpoint.localPort)
                LogUtil.i(AppConfig.TAG, "OlcCompanion: started ${endpoints.size} process(es)")
                return OlcCompanion(running)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "OlcCompanion: failed to start", e)
                for (item in running) item.close()
                throw e
            }
        }

        /** Blocks until the local SOCKS listener accepts a connection, or throws on timeout. */
        private fun awaitReady(port: Int) {
            val deadline = System.currentTimeMillis() + READY_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                try {
                    Socket().use { it.connect(InetSocketAddress(AppConfig.LOOPBACK, port), 500) }
                    return
                } catch (e: Exception) {
                    Thread.sleep(READY_POLL_MS)
                }
            }
            throw IllegalStateException("olcrtc listener on port $port did not become ready")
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

    @Synchronized
    fun start(context: Context) {
        stop()
        val endpoints = OlcRuntime.snapshot()
        if (endpoints.isEmpty()) return
        current = OlcCompanion.start(context, endpoints)
    }

    @Synchronized
    fun stop() {
        current?.close()
        current = null
    }
}