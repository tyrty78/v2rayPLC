package com.v2ray.ang.csqtt

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.ParcelFileDescriptor
import android.os.SystemClock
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

        /** Elapsed time of the latest STATS event; 0 until the first one arrives. */
        @Volatile
        var latestStatsAt: Long = 0

        /** Elapsed time when the current client process was launched. */
        @Volatile
        var startedAt: Long = 0

        /** A TURN worker connected at least once since the current client process started. */
        @Volatile
        var everConnected = false

        /**
         * Reason the supervisor stopped relaunching the client, null while it still would. Once
         * set, nothing inside the client brings the tunnel back: the session is over.
         */
        @Volatile
        var terminalFailure: String? = null

        /**
         * The client reported a transport-timeout burst (NETWORK_SUSPECT) or lost its TUN and
         * has not connected a worker since (READY clears it). Sticky on purpose: a single
         * suspect event must not be forgotten while the tunnel still cannot connect.
         */
        @Volatile
        var degraded: Boolean = false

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
            // A fresh process restarts every counter and every health flag from scratch.
            startedAt = SystemClock.elapsedRealtime()
            latestStatsAt = 0
            latestBytesUp = 0
            latestBytesDown = 0
            latestActive = 0
            degraded = false
            everConnected = false
            terminalFailure = null
            val p = builder.start()
            // The account (auto JS) path needs the VK token on stdin before the client creates
            // its call; a guest-hash profile never receives this line.
            endpoint.vkToken?.let { writeBootstrap(p, it) }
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
                    terminalFailure = "client exited code=$code and the restart budget is spent"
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
                    terminalFailure = "client relaunch failed: ${e.message ?: e.javaClass.simpleName}"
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

        /**
         * Hand the VK access token to the client (`VK_JS_BOOTSTRAP:` on stdin). Written for
         * the freshly spawned process, before [process] is published, so it cannot race the
         * captcha replies [writeStdin] sends later. The token itself is never logged.
         */
        private fun writeBootstrap(p: Process, token: String) {
            synchronized(stdinLock) {
                try {
                    p.outputStream.write(
                        (CsqttVkSession.bootstrapLine(token) + "\n").toByteArray(Charsets.UTF_8)
                    )
                    p.outputStream.flush()
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "CSQTT: VK token handoff failed", e)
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
                    if (latestActive > 0) everConnected = true
                    latestBytesUp = jsonLong(payload, "bytes_up")
                    latestBytesDown = jsonLong(payload, "bytes_down")
                    latestStatsAt = SystemClock.elapsedRealtime()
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
                "NETWORK_SUSPECT", "TUN_LOST" -> {
                    // Failover evidence: the client's transport keeps timing out, or the TUN
                    // stopped accepting writes. Only a new worker (READY) clears it.
                    degraded = true
                    LogUtil.w(AppConfig.TAG, "CSQTT: event $type $payload")
                }
                "READY" -> {
                    degraded = false
                    everConnected = true
                    LogUtil.w(AppConfig.TAG, "CSQTT: event $type $payload")
                }
                "ERROR" -> LogUtil.e(AppConfig.TAG, "CSQTT: event ERROR $payload")
                "STOPPED", "PROCESS", "WORKERS", "ACTIVE_ZERO" ->
                    LogUtil.w(AppConfig.TAG, "CSQTT: event $type $payload")
                else -> LogUtil.w(AppConfig.TAG, "CSQTT: event $type")
            }
        }

        /**
         * One health reading for the VPN profile-failover monitor. Ages are relative to the
         * monotonic clock, so the caller never has to match timestamps across processes.
         */
        fun tunnelSample(): CsqttTunnelSample {
            val now = SystemClock.elapsedRealtime()
            val p = process
            return CsqttTunnelSample(
                clientAlive = !closed && p != null && p.isAlive,
                workers = latestActive,
                uptimeMs = if (startedAt == 0L) 0L else now - startedAt,
                statsAgeMs = if (latestStatsAt == 0L) null else now - latestStatsAt,
                degraded = degraded,
                bytesUp = latestBytesUp,
                bytesDown = latestBytesDown,
                everConnected = everConnected,
                terminalFailure = terminalFailure != null,
            )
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

    /** One health reading of the running client for the profile-failover monitor. */
    fun tunnelSample(): CsqttTunnelSample = running.tunnelSample()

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
                throw IllegalStateException("CSQTT profile needs peer, password and VK call hashes or a VK session")
            }
            val executable = CsqttPlugin.findExecutable(context)
                ?: throw IllegalStateException("CSQTT plugin is not installed")

            CsqttAutoCaptcha.onTunnelStart(context)
            CsqttManualCaptcha.onCancelAndStop = { CsqttProcess.stop() }

            // A profile that carries cookies instead of a token gets one here: the exchange is
            // a network call, so it happens on this (already background) start path and a
            // refusal fails the start with a readable message instead of a silent dead tunnel.
            val vkToken = try {
                CsqttVkSession.resolve(CsqttOptions.vkSession(profile))
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "CsqttCompanion: VK session rejected: ${e.message}")
                throw e
            }
            val endpoint = CsqttOptions.endpoint(profile, vkToken = vkToken)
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

    /**
     * One health reading of the running client, or null when no client runs. The client's
     * counters restart from zero whenever its process restarts; callers comparing readings
     * must clamp negative deltas.
     */
    @Synchronized
    fun tunnelSample(): CsqttTunnelSample? = current?.tunnelSample()
}

/**
 * Health evidence reported by the csqtt client for profile failover. v2rayNG cannot probe a
 * CSQTT tunnel with its own sockets — the app is excluded from the VPN, so a daemon socket
 * bypasses the tunnel and netd refuses to bind it to the VPN network with EPERM — so the
 * client's own event stream is the probe. See [com.v2ray.ang.core.ProfileFailoverPolicy.csqttTunnelProbe].
 *
 * [everConnected] and [terminalFailure] answer a different question than the probe: whether
 * the session can still come up at all; the connect watchdog reports a session that cannot.
 */
data class CsqttTunnelSample(
    val clientAlive: Boolean,
    val workers: Int,
    val uptimeMs: Long,
    val statsAgeMs: Long?,
    val degraded: Boolean,
    val bytesUp: Long,
    val bytesDown: Long,
    val everConnected: Boolean = false,
    val terminalFailure: Boolean = false,
)
