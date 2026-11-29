package com.v2ray.ang.naive

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * An isolated set of naive companion processes.
 *
 * Endpoints that share the same process-global options (extra-headers, host-resolver-rules,
 * insecure-concurrency) are consolidated into ONE process: naive accepts an array of `listen`
 * URIs and a position-matched array of `proxy` URIs (see naiveproxy USAGE.txt). Endpoints with
 * different global options run in separate processes. Because v2rayNG excludes its own package
 * from the VPN, these child processes (same UID) bypass the tun automatically — no socket
 * protection is required.
 *
 * A companion owns its processes and config files; [close] tears them down. The runtime path
 * (NaiveProcess) keeps one global companion; the latency-test path creates short-lived ones.
 */
class NaiveCompanion private constructor(private val items: List<Running>) {

    private data class Running(
        val endpoints: List<NaiveEndpoint>,
        val process: Process,
        val configFile: File,
    )

    fun close() {
        for (item in items) {
            try {
                item.process.destroy()
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "NaiveCompanion: failed to destroy process", e)
            }
            try {
                item.configFile.delete()
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "NaiveCompanion: failed to delete config file", e)
            }
        }
    }

    companion object {
        private const val READY_TIMEOUT_MS = 5000L
        private const val READY_POLL_MS = 100L

        /** Start processes for [endpoints]; on any failure tear down the partial set and rethrow. */
        fun start(context: Context, endpoints: List<NaiveEndpoint>): NaiveCompanion {
            if (endpoints.isEmpty()) return NaiveCompanion(emptyList())

            val executable = NaivePlugin.findExecutable(context)
                ?: throw IllegalStateException("NaiveProxy plugin is not installed")

            val groups = endpoints.groupBy { globalOptionsKey(it) }.values
            val running = mutableListOf<Running>()
            try {
                for (group in groups) {
                    val configFile = writeConfig(context, group)
                    val process = ProcessBuilder(executable, configFile.absolutePath)
                        .directory(context.filesDir)
                        .redirectErrorStream(true)
                        .start()
                    drain(process)
                    running.add(Running(group, process, configFile))
                }
                for (group in groups) {
                    for (endpoint in group) awaitReady(endpoint.localPort)
                }
                LogUtil.i(
                    AppConfig.TAG,
                    "NaiveCompanion: started ${endpoints.size} listener(s) in ${groups.size} process(es)"
                )
                return NaiveCompanion(running)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "NaiveCompanion: failed to start", e)
                for (item in running) {
                    runCatching { item.process.destroy() }
                    runCatching { item.configFile.delete() }
                }
                throw e
            }
        }

        /**
         * Writes a naive config.json for one option-group. Credentials stay in an app-private
         * file and are never logged. Single-endpoint groups use scalar listen/proxy; larger
         * groups use position-matched arrays.
         */
        private fun writeConfig(context: Context, group: List<NaiveEndpoint>): File {
            val json = JsonObject()
            if (group.size == 1) {
                json.addProperty("listen", listenUri(group[0]))
                json.addProperty("proxy", group[0].proxyUrl)
            } else {
                json.add("listen", JsonArray().apply { group.forEach { add(listenUri(it)) } })
                json.add("proxy", JsonArray().apply { group.forEach { add(it.proxyUrl) } })
            }
            // Process-global options are identical across the group by construction.
            val head = group[0]
            head.extraHeaders?.let { json.addProperty("extra-headers", it) }
            head.hostResolverRules?.let { json.addProperty("host-resolver-rules", it) }
            head.insecureConcurrency?.let { json.addProperty("insecure-concurrency", it) }

            val file = File(context.filesDir, "naive-${head.localPort}.json")
            file.writeText(json.toString())
            return file
        }

        private fun listenUri(e: NaiveEndpoint): String =
            "socks://${AppConfig.LOOPBACK}:${e.localPort}"

        private fun globalOptionsKey(e: NaiveEndpoint): String = listOf(
            e.extraHeaders.orEmpty(),
            e.hostResolverRules.orEmpty(),
            e.insecureConcurrency?.toString().orEmpty(),
        ).joinToString("\u0000")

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
            throw IllegalStateException("NaiveProxy listener on port $port did not become ready")
        }

        /** Naive is quiet by default; drain output so the process never blocks on a full pipe. */
        private fun drain(process: Process) {
            val thread = Thread {
                try {
                    process.inputStream.bufferedReader().forEachLine { /* discard */ }
                } catch (_: Exception) {
                    // Stream closes when the process is destroyed.
                }
            }
            thread.isDaemon = true
            thread.start()
        }
    }
}

/**
 * The runtime companion tied to the core lifecycle (CoreServiceManager launch/stop).
 * Test measurements use isolated [NaiveCompanion] instances instead, so they never disturb
 * a live connection.
 */
object NaiveProcess {
    private var current: NaiveCompanion? = null

    @Synchronized
    fun start(context: Context) {
        stop()
        val endpoints = NaiveRuntime.snapshot()
        if (endpoints.isEmpty()) return
        current = NaiveCompanion.start(context, endpoints)
    }

    @Synchronized
    fun stop() {
        current?.close()
        current = null
    }
}