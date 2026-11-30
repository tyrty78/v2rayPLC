package com.v2ray.ang.trusttunnel

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore

/**
 * An isolated set of TrustTunnel client processes — ONE process per endpoint (no consolidation,
 * unlike naive). Each process is launched as `libttclient.so --config <toml>` in our process;
 * because v2rayNG excludes its own package from the VPN, these child processes (same UID) bypass
 * the tun automatically — no socket protection is required. TrustTunnel tunnels UDP itself, so no
 * UDP workaround is needed (applyNaiveUdpRouting stays gated on NAIVE). Each process gets the
 * exported Android trust store via SSL_CERT_FILE so endpoint certificate verification works
 * (the client's built-in Linux CA paths do not exist on Android).
 *
 * A companion owns its processes and config files; [close] tears them down. The runtime path
 * (TtProcess) keeps one global companion; the latency-test path creates short-lived ones.
 */
class TtCompanion private constructor(private val items: List<Running>) {

    private data class Running(
        val endpoint: TtEndpoint,
        val process: Process,
        val configFile: File,
    )

    fun close() {
        for (item in items) {
            try {
                item.process.destroy()
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "TtCompanion: failed to destroy process", e)
            }
            try {
                item.configFile.delete()
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "TtCompanion: failed to delete config file", e)
            }
        }
    }

    companion object {
        private const val READY_TIMEOUT_MS = 5000L
        private const val READY_POLL_MS = 100L

        /** Start one process per endpoint; on any failure tear down the partial set and rethrow. */
        fun start(context: Context, endpoints: List<TtEndpoint>): TtCompanion {
            if (endpoints.isEmpty()) return TtCompanion(emptyList())

            val executable = TtPlugin.findExecutable(context)
                ?: throw IllegalStateException("TrustTunnel plugin is not installed")

            // The client verifies the endpoint certificate against a CA store. On Android the
            // Linux CA paths probed by tls_create_ca_store() do not exist, so without this bundle
            // every publicly-trusted endpoint fails verification and the client exits. Export the
            // platform trust store (system + user CAs, Conscrypt APEX included) and point the
            // client at it via SSL_CERT_FILE, which tls_create_ca_store() honors first.
            val caBundle = writeCaBundle(context)

            val running = mutableListOf<Running>()
            try {
                for (endpoint in endpoints) {
                    val configFile = File(context.filesDir, "trusttunnel-${endpoint.localPort}.toml")
                    configFile.writeText(TtConfig.render(endpoint))
                    val builder = ProcessBuilder(executable, "--config", configFile.absolutePath)
                        .directory(context.filesDir)
                        .redirectErrorStream(true)
                    if (caBundle != null) {
                        builder.environment()["SSL_CERT_FILE"] = caBundle.absolutePath
                    }
                    val process = builder.start()
                    drain(process)
                    running.add(Running(endpoint, process, configFile))
                }
                for (endpoint in endpoints) awaitReady(endpoint.localPort)
                LogUtil.i(AppConfig.TAG, "TtCompanion: started ${endpoints.size} process(es)")
                return TtCompanion(running)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "TtCompanion: failed to start", e)
                for (item in running) {
                    runCatching { item.process.destroy() }
                    runCatching { item.configFile.delete() }
                }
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
            throw IllegalStateException("TrustTunnel listener on port $port did not become ready")
        }

        /**
         * Export the Android platform trust store to a PEM bundle for the client's
         * SSL_CERT_FILE. Written atomically (tmp + rename) so a failed write never leaves a
         * truncated bundle behind. Returns null when the store cannot be read; the client then
         * falls back to its (empty on Android) default probe and logs the verification failure.
         */
        private fun writeCaBundle(context: Context): File? {
            return try {
                val keyStore = KeyStore.getInstance("AndroidCAStore")
                keyStore.load(null)
                val pem = caBundlePem(keyStore)
                if (pem.isNullOrEmpty()) {
                    LogUtil.w(AppConfig.TAG, "TtCompanion: system CA store is empty")
                    return null
                }
                val target = File(context.filesDir, "trusttunnel-ca-bundle.pem")
                val tmp = File(context.filesDir, "trusttunnel-ca-bundle.pem.tmp")
                tmp.writeText(pem)
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    target.writeText(pem)
                }
                target
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "TtCompanion: failed to export system CA bundle", e)
                null
            }
        }

        /** Concatenate the PEM form of every trusted certificate in [keyStore] (JVM-testable). */
        internal fun caBundlePem(keyStore: KeyStore): String? {
            val sb = StringBuilder()
            for (alias in keyStore.aliases()) {
                if (!keyStore.isCertificateEntry(alias)) continue
                val cert = keyStore.getCertificate(alias) ?: continue
                TtFmt.derToPem(cert.encoded)?.let { sb.append(it) }
            }
            return sb.toString().ifEmpty { null }
        }

        /**
         * Drain output so the process never blocks on a full pipe; forward to logcat for
         * on-device diagnostics. Warn (not info) because the app's default log level is
         * "warning" and LogUtil filters INFO at that setting — the client's connect /
         * recovery / verification lines must be visible without changing the setting.
         * At loglevel=info the client prints lifecycle events only (per-connection lines are
         * debug); it never prints credentials or the config.
         */
        private fun drain(process: Process) {
            val thread = Thread {
                try {
                    process.inputStream.bufferedReader().forEachLine { line ->
                        LogUtil.w(AppConfig.TAG, "TT: $line")
                    }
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
 * Test measurements use isolated [TtCompanion] instances instead, so they never disturb
 * a live connection.
 */
object TtProcess {
    private var current: TtCompanion? = null

    @Synchronized
    fun start(context: Context) {
        stop()
        val endpoints = TtRuntime.snapshot()
        if (endpoints.isEmpty()) return
        current = TtCompanion.start(context, endpoints)
    }

    @Synchronized
    fun stop() {
        current?.close()
        current = null
    }
}