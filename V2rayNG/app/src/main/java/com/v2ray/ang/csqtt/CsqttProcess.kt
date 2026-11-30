package com.v2ray.ang.csqtt

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.ParcelFileDescriptor
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The csqtt client process — a packet-level TURN/RTP tunnel that owns the VPN TUN device.
 *
 * Launched as `libcsqtt.so <args>` with CSQTT_PASSWORD in the environment. Because v2rayNG
 * excludes its own package from the VPN, the child process (same UID) bypasses the tun
 * automatically. The TUN fd is handed to the client over an abstract Unix domain socket
 * (SCM_RIGHTS), exactly like the native csqtt app; Xray/hev do not read the TUN for this
 * profile (Xray runs only as a lifecycle anchor, see CsqttAnchorConfig).
 *
 * stdout carries diagnostics, structured __CSQTT_EVENT__ events and CAPTCHA_SOLVE requests;
 * the latter are solved by CsqttCaptchaSolver (headless auto WebView, manual fallback) and
 * the token is written back as CAPTCHA_RESULT on stdin. The client has no internal recovery
 * loop, so a bounded supervisor restarts an unexpectedly exited process.
 */
class CsqttCompanion private constructor(private val running: Running) {

    private class Running(
        val endpoint: CsqttEndpoint,
        val executable: String,
        val workDir: File,
        @Volatile var vpnInterface: ParcelFileDescriptor,
        val nativeLibraryDir: String,
        val appContext: Context,
        val onTunConfig: (CsqttTunConfig) -> Unit,
    ) {
        @Volatile
        var process: Process? = null

        @Volatile
        var closed = false

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val stdinLock = Any()
        private val firstFdSent = CountDownLatch(1)

        @Volatile
        var fdDelivered = false

        @Volatile
        var latestActive: Int = 0

        @Volatile
        var latestBytesUp: Long = 0

        @Volatile
        var latestBytesDown: Long = 0

        fun start() {
            process = launch()
            val thread = Thread { supervise() }
            thread.isDaemon = true
            thread.start()
            // Block until the TUN fd is delivered so the core launch knows the tunnel is up.
            if (!firstFdSent.await(FD_HANDOFF_TIMEOUT_MS, TimeUnit.MILLISECONDS) || !fdDelivered) {
                close()
                throw IllegalStateException("csqtt did not accept the TUN fd")
            }
        }

        private fun launch(): Process {
            val args = CsqttOptions.buildArgs(endpoint)
            val builder = ProcessBuilder(listOf(executable) + args)
                .directory(workDir)
                .redirectErrorStream(true)
            builder.environment().putAll(CsqttOptions.environment(endpoint, nativeLibraryDir))
            val p = builder.start()
            drain(p)
            sendTunFd(p)
            return p
        }

        private fun supervise() {
            var restarts = 0
            while (!closed) {
                val p = process ?: return
                val startedAt = System.currentTimeMillis()
                val code = try {
                    p.waitFor()
                } catch (_: InterruptedException) {
                    return
                }
                if (closed) return
                LogUtil.w(AppConfig.TAG, "CSQTT: process exited code=$code")
                if (System.currentTimeMillis() - startedAt > STABLE_UPTIME_MS) restarts = 0
                if (restarts >= MAX_RESTARTS) {
                    LogUtil.e(AppConfig.TAG, "CSQTT: restart budget exhausted")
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
                    LogUtil.w(AppConfig.TAG, "CSQTT: restarted attempt=$restarts")
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "CSQTT: failed to restart", e)
                    return
                }
            }
        }

        /** Hand the TUN fd to the client over the abstract UDS, retrying until it binds. */
        private fun sendTunFd(p: Process) {
            val thread = Thread {
                val success = deliverFd(p, vpnInterface)
                if (success) {
                    fdDelivered = true
                } else {
                    LogUtil.e(AppConfig.TAG, "CSQTT: could not deliver TUN fd after $FD_RETRIES retries")
                }
                firstFdSent.countDown()
            }
            thread.isDaemon = true
            thread.start()
        }

        /**
         * Replace the TUN fd of the running client (the server assigned a new tunnel config).
         * The client's UDS receiver keeps listening after the first fd, so a second SCM_RIGHTS
         * handoff swaps the interface in place, exactly like the native csqtt app's rebuild.
         * The stored interface is updated only after the client acknowledged the new fd, so a
         * supervisor restart never hands out a closed descriptor.
         */
        fun redeliverTunFd(pfd: ParcelFileDescriptor): Boolean {
            val p = process ?: return false
            if (closed || !p.isAlive) return false
            val success = deliverFd(p, pfd)
            if (success) {
                vpnInterface = pfd
                LogUtil.i(AppConfig.TAG, "CSQTT: replacement TUN fd delivered")
            }
            return success
        }

        /** One fd handoff attempt series over the abstract UDS; true when the client acked. */
        private fun deliverFd(p: Process, pfd: ParcelFileDescriptor): Boolean {
            for (i in 1..FD_RETRIES) {
                if (closed || !p.isAlive) return false
                val socket = LocalSocket()
                try {
                    socket.connect(LocalSocketAddress(CsqttOptions.TUN_UDS_NAME, LocalSocketAddress.Namespace.ABSTRACT))
                    socket.setFileDescriptorsForSend(arrayOf(pfd.fileDescriptor))
                    socket.outputStream.write(1)
                    socket.outputStream.flush()
                    socket.soTimeout = 3_000
                    if (socket.inputStream.read() != 1) {
                        throw IllegalStateException("csqtt did not acknowledge the TUN fd")
                    }
                    LogUtil.i(AppConfig.TAG, "CSQTT: TUN fd delivered")
                    return true
                } catch (e: Exception) {
                    try { socket.close() } catch (_: Exception) {}
                    try { Thread.sleep(FD_RETRY_DELAY_MS) } catch (_: InterruptedException) { return false }
                }
            }
            return false
        }

        private fun writeStdin(line: String) {
            val p = process ?: return
            synchronized(stdinLock) {
                try {
                    p.outputStream.write((line + "\n").toByteArray(Charsets.UTF_8))
                    p.outputStream.flush()
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "CSQTT: stdin write failed", e)
                }
            }
        }

        /** Drain stdout: forward diagnostics, parse events and captcha requests. */
        private fun drain(process: Process) {
            val thread = Thread {
                try {
                    process.inputStream.bufferedReader().forEachLine { line ->
                        handleLine(line)
                    }
                } catch (_: Exception) {
                    // Stream closes when the process is destroyed.
                }
            }
            thread.isDaemon = true
            thread.start()
        }

        private fun handleLine(line: String) {
            val trimmed = line.trim()
            when {
                trimmed.startsWith(CAPTCHA_SOLVE_PREFIX) -> handleCaptchaSolve(trimmed)
                trimmed.startsWith(EVENT_PREFIX) -> handleEvent(trimmed)
                else -> LogUtil.w(AppConfig.TAG, "CSQTT: $line")
            }
        }

        private fun handleCaptchaSolve(line: String) {
            val payload = line.substring(CAPTCHA_SOLVE_PREFIX.length)
            val parts = payload.split('|')
            val mode: String
            val redirectUri: String
            val sessionToken: String
            when {
                parts.size >= 3 -> {
                    mode = parts[0]; redirectUri = parts[1]; sessionToken = parts[2]
                }
                parts.size == 2 -> {
                    mode = "selected"; redirectUri = parts[0]; sessionToken = parts[1]
                }
                else -> {
                    writeStdin("CAPTCHA_RESULT|error:invalid CAPTCHA_SOLVE format")
                    return
                }
            }
            if (redirectUri.isBlank() || sessionToken.isBlank()) {
                writeStdin("CAPTCHA_RESULT|error:incomplete captcha data")
                return
            }
            scope.launch {
                val result = try {
                    CsqttCaptchaSolver.solve(appContext, mode, redirectUri, sessionToken)
                } catch (e: Exception) {
                    "error:${e.message ?: e.javaClass.simpleName}"
                }
                writeStdin("CAPTCHA_RESULT|$result")
            }
        }

        private fun handleEvent(line: String) {
            val withoutPrefix = line.substring(EVENT_PREFIX.length)
            val typeEnd = withoutPrefix.indexOf('|')
            if (typeEnd == -1) return
            val type = withoutPrefix.substring(0, typeEnd)
            val payload = withoutPrefix.substring(typeEnd + 1)
            when (type) {
                "STATS" -> {
                    latestActive = jsonInt(payload, "active")
                    latestBytesUp = jsonLong(payload, "bytes_up")
                    latestBytesDown = jsonLong(payload, "bytes_down")
                }
                "CONFIG" -> {
                    // Server-assigned tunnel IP/DNS: the VPN interface must be rebuilt with
                    // them (CoreVpnService owns the interface) and the new fd handed over.
                    val cfg = CsqttTunConfig.fromEventPayload(payload)
                    if (cfg != null) {
                        LogUtil.i(AppConfig.TAG, "CSQTT: tunnel config ip=${cfg.clientIp} dns=${cfg.dnsServers}")
                        onTunConfig(cfg)
                    } else {
                        LogUtil.w(AppConfig.TAG, "CSQTT: unusable CONFIG payload")
                    }
                }
                "ERROR" -> LogUtil.e(AppConfig.TAG, "CSQTT: event ERROR $payload")
                "TUN_LOST" -> LogUtil.w(AppConfig.TAG, "CSQTT: TUN lost")
                "READY", "STOPPED", "PROCESS", "WORKERS", "ACTIVE_ZERO" ->
                    LogUtil.w(AppConfig.TAG, "CSQTT: event $type $payload")
                else -> LogUtil.w(AppConfig.TAG, "CSQTT: event $type")
            }
        }

        fun close() {
            closed = true
            scope.cancel()
            CsqttAutoCaptcha.onTunnelStop()
            CsqttManualCaptcha.cancelCaptcha()
            writeStdin("STOP")
            try {
                process?.destroy()
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "CsqttCompanion: failed to destroy process", e)
            }
        }
    }

    fun close() = running.close()

    /** Hand a rebuilt VPN interface fd to the running client; true when it acknowledged. */
    fun redeliverTunFd(pfd: ParcelFileDescriptor): Boolean = running.redeliverTunFd(pfd)

    companion object {
        private const val EVENT_PREFIX = "__CSQTT_EVENT__|"
        private const val CAPTCHA_SOLVE_PREFIX = "CAPTCHA_SOLVE|"
        private const val MAX_RESTARTS = 3
        private const val RESTART_DELAY_MS = 2_000L
        private const val STABLE_UPTIME_MS = 60_000L
        private const val FD_RETRIES = 60
        private const val FD_RETRY_DELAY_MS = 500L
        private const val FD_HANDOFF_TIMEOUT_MS = 32_000L

        fun start(
            context: Context,
            profile: ProfileItem,
            vpnInterface: ParcelFileDescriptor,
            onTunConfig: (CsqttTunConfig) -> Unit,
        ): CsqttCompanion {
            if (!CsqttOptions.canConnect(profile)) {
                throw IllegalStateException("CSQTT profile needs peer, VK hashes and password")
            }
            val executable = CsqttPlugin.findExecutable(context)
                ?: throw IllegalStateException("CSQTT plugin is not installed")

            CsqttAutoCaptcha.onTunnelStart(context)
            CsqttManualCaptcha.onCancelAndStop = { CsqttProcess.stop() }

            val endpoint = CsqttOptions.endpoint(profile)
            val running = Running(
                endpoint = endpoint,
                executable = executable,
                workDir = context.filesDir,
                vpnInterface = vpnInterface,
                nativeLibraryDir = context.applicationInfo.nativeLibraryDir,
                appContext = context.applicationContext,
                onTunConfig = onTunConfig,
            )
            try {
                running.start()
                LogUtil.i(AppConfig.TAG, "CsqttCompanion: started")
                return CsqttCompanion(running)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "CsqttCompanion: failed to start", e)
                running.close()
                throw e
            }
        }

        private fun jsonInt(json: String, key: String): Int =
            Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull() ?: 0

        private fun jsonLong(json: String, key: String): Long =
            Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(json)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    }
}

/**
 * The runtime companion tied to the core lifecycle (CoreServiceManager launch/stop).
 */
object CsqttProcess {
    private var current: CsqttCompanion? = null

    @Synchronized
    fun start(
        context: Context,
        profile: ProfileItem,
        vpnInterface: ParcelFileDescriptor,
        onTunConfig: (CsqttTunConfig) -> Unit,
    ) {
        stop()
        current = CsqttCompanion.start(context, profile, vpnInterface, onTunConfig)
    }

    @Synchronized
    fun stop() {
        current?.close()
        current = null
    }

    /**
     * Deliver a rebuilt VPN interface to the running client (server-assigned tunnel config).
     * False when no client is running or it did not acknowledge the new fd.
     */
    @Synchronized
    fun redeliverTunFd(pfd: ParcelFileDescriptor): Boolean = current?.redeliverTunFd(pfd) ?: false
}