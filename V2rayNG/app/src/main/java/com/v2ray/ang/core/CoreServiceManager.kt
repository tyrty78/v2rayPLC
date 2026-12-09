package com.v2ray.ang.core

import android.app.Activity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import androidx.core.content.ContextCompat
import com.v2ray.ang.AppConfig
import com.v2ray.ang.contracts.IDialerService
import com.v2ray.ang.contracts.ServiceControl
import com.v2ray.ang.dto.ConnectionTestResult
import com.v2ray.ang.dto.OutboundTrafficStat
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.BrowserDialerMode
import com.v2ray.ang.extension.delay
import com.v2ray.ang.extension.isNotNullEmpty
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.NotificationManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.handler.SpeedtestManager
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.naive.NaiveProxy
import com.v2ray.ang.trusttunnel.TtProcess
import com.v2ray.ang.olcrtc.OlcProcess
import com.v2ray.ang.openflux.OfProcess
import com.v2ray.ang.csqtt.CsqttAnchorConfig
import com.v2ray.ang.csqtt.CsqttProcess
import com.v2ray.ang.csqtt.CsqttTunnelSample
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.service.CoreVpnService
import com.v2ray.ang.service.DialerNativeService
import com.v2ray.ang.service.DialerWebviewService
import com.v2ray.ang.service.NetworkMonitor
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.ProcessFinder
import java.lang.ref.SoftReference
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicLong

object CoreServiceManager {

    /** Sampling window of the VPN profile-failover monitor. */
    private const val FAILOVER_SAMPLE_INTERVAL_MS = 5000L

    /** Sampling window of the csqtt connect watchdog. */
    private const val CSQTT_CONNECT_SAMPLE_INTERVAL_MS = 1000L

    private val coreController: CoreController = CoreNativeManager.newCoreController(CoreCallback())
    private val mMsgReceive = ReceiveMessageHandler()
    private var currentConfig: ProfileItem? = null
    private var processFinder: XrayProcessFinder? = null
    private var browserDialer: IDialerService? = null
    private var networkMonitor: NetworkMonitor? = null
    private val connectionTestScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // VPN profile failover: owned by the shared lifecycle manager so stop cancels it before
    // the core goes down. Kept apart from connectionTestScope, whose children are cancelled
    // whenever a user delay test starts or the core reloads.
    private val failoverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var failoverJob: Job? = null

    /** csqtt connect watchdog; see [startCsqttConnectWatch]. */
    @Volatile
    private var csqttConnectJob: Job? = null
    private val failoverPolicy = ProfileFailoverPolicy()

    // The native counters reset on every query, so two parallel queriers would steal bytes
    // from each other. Every stats query feeds this accumulator instead; the failover loop
    // drains it once per sampling window and only queries itself while the speed loop is off.
    private val failoverDownlinkBytes = AtomicLong(0L)

    /**
     * Whether a default upstream network is known to exist. Set by [networkMonitor]; a false
     * value suspends failover, because without connectivity no switch can succeed.
     */
    @Volatile
    private var upstreamAvailable = true

    @Volatile
    private var isReloading = false

    /** Tun descriptor the core was started with, null in the proxy only and root run modes. */
    private var currentVpnInterface: ParcelFileDescriptor? = null

    /**
     * csqtt-proxy seam: the VPN service rebuilt its interface with the server-assigned tunnel
     * config; keep the stored descriptor current so a network-handover reload hands the live
     * fd (not the closed original) to the restarted csqtt client.
     */
    fun updateVpnInterface(pfd: ParcelFileDescriptor?) {
        currentVpnInterface = pfd
    }

    var serviceControl: SoftReference<ServiceControl>? = null
        set(value) {
            field = value
            val service = value?.get()?.getService()
            CoreNativeManager.initCoreEnv(service)
            if (service != null && processFinder == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                processFinder = XrayProcessFinder(service)
                coreController.registerProcessFinder(processFinder)
            }
        }

    /**
     * Checks if the V2Ray service is running.
     * @return True if the service is running, false otherwise.
     */
    fun isRunning() = coreController.isRunning

    /**
     * Gets the name of the currently running server.
     * @return The name of the running server.
     */
    fun getRunningServerName() = currentConfig?.remarks.orEmpty()

    /**
     * Refer to the official documentation for [registerReceiver](https://developer.android.com/reference/androidx/core/content/ContextCompat#registerReceiver(android.content.Context,android.content.BroadcastReceiver,android.content.IntentFilter,int):
     * `registerReceiver(Context, BroadcastReceiver, IntentFilter, int)`.
     * Starts the V2Ray core service.
     */
    fun startCoreLoop(vpnInterface: ParcelFileDescriptor?): Boolean {
        if (isRunning()) {
            LogUtil.w(AppConfig.TAG, "StartCore-Manager: Core already running")
            return false
        }

        val service = getService()
        if (service == null) {
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Service is null")
            return false
        }

        try {
            doStartCoreLoop(service, vpnInterface)
            return true
        } catch (e: Exception) {
            val message = e.message?.takeUnless { it.isBlank() } ?: e.javaClass.simpleName
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: $message", e)
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, message)
            NotificationManager.cancelNotification()
            return false
        }
    }

    @Throws(Exception::class)
    private fun doStartCoreLoop(service: Service, vpnInterface: ParcelFileDescriptor?) {
        val mFilter = IntentFilter(AppConfig.BROADCAST_ACTION_SERVICE)
        mFilter.addAction(Intent.ACTION_SCREEN_ON)
        mFilter.addAction(Intent.ACTION_SCREEN_OFF)
        mFilter.addAction(Intent.ACTION_USER_PRESENT)
        ContextCompat.registerReceiver(service, mMsgReceive, mFilter, Utils.receiverFlags())

        currentVpnInterface = vpnInterface
        launchCore(service, vpnInterface)
        startNetworkMonitor(service)
        startFailoverMonitor(service)
    }

    @Throws(Exception::class)
    private fun launchCore(service: Service, vpnInterface: ParcelFileDescriptor?, isReload: Boolean = false) {
        val guid = MmkvManager.getSelectServer() ?: error("No server selected")
        val config = MmkvManager.decodeServerConfig(guid) ?: error("Failed to decode server config")

        LogUtil.i(AppConfig.TAG, "StartCore-Manager: Starting core loop for ${config.remarks}")
        // csqtt-proxy seam: csqtt is a packet-level TUN tunnel that owns the VPN interface;
        // Xray runs only as a lifecycle anchor (no tun inbound, tunFd=0). Branch before the
        // normal config build so the SOCKS-hop machinery is not invoked for this profile.
        if (config.configType == EConfigType.CSQTT) {
            launchCsqttCore(service, config, vpnInterface, isReload)
            return
        }
        val result = CoreConfigManager.getV2rayConfig(service, guid)
        // The generated Xray config carries UUIDs, passwords and private keys; log its size only.
        LogUtil.d(AppConfig.TAG, "StartCore-Manager: Xray config built (${result.content.length} chars)")
        if (!result.status) {
            error(result.errorMessage.ifBlank { "Failed to get V2Ray config" })
        }

        currentConfig = config
        var tunFd = vpnInterface?.fd ?: 0
        val dialerMode = BrowserDialerMode.from(config.browserDialerMode)
        val dialerAddr = if (dialerMode != null) {
            "127.0.0.1:${Utils.findRandomFreePort()}"
        } else {
            ""
        }
        if (SettingsManager.isUsingHevTun()) {
            tunFd = 0
        }

        NotificationManager.showNotification(currentConfig)
        if (dialerAddr.isNotNullEmpty()) {
            CoreNativeManager.reconcileBrowserDialer(dialerAddr)
        }
        // naive-proxy seam: bring up the naive companion before the core connects to it.
        NaiveProxy.startCompanion(service)
        // trusttunnel-proxy seam: bring up the TrustTunnel client(s) before the core connects.
        TtProcess.start(service)
        // olcrtc-proxy seam: bring up the olcrtc client(s) before the core connects. The client
        // joins a WebRTC conference (tens of seconds), so its readiness is reported from its own
        // thread instead of blocking this start path on the main thread.
        OlcProcess.start(service) { e -> reportOlcNotReady(service, guid, e) }
        // openflux-proxy seam: bring up the OpenFlux client before the core connects. It opens
        // its SOCKS listener only after the carrier reaches the exit node, so readiness is
        // reported from its own thread instead of blocking this start path.
        OfProcess.start(service) { e -> reportOlcNotReady(service, guid, e) }
        coreController.startLoop(result.content, tunFd)

        if (!isRunning()) {
            error("Core failed to start")
        }

        if (browserDialer != null) {
            browserDialer!!.stop()
            browserDialer = null
        }
        when (dialerMode) {
            BrowserDialerMode.OKHTTP -> {
                browserDialer = DialerNativeService()
                browserDialer!!.start(service, dialerAddr)
            }

            BrowserDialerMode.WEBVIEW -> {
                browserDialer = DialerWebviewService()
                browserDialer!!.start(service, dialerAddr)
            }

            else -> {}
        }

        if (!isReload) {
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_SUCCESS, "")
        }
        NotificationManager.startSpeedNotification()
        LogUtil.i(AppConfig.TAG, "StartCore-Manager: Core started successfully")
    }

    /**
     * csqtt-proxy seam: start the csqtt client (which owns the TUN fd handed over an abstract
     * UDS) and run Xray with a minimal anchor config so the daemon remains the lifecycle
     * authority for [isRunning], the foreground notification and the speed loop. The native
     * core gets tunFd=0 so it does not also read the TUN. VPN mode is required.
     */
    @Throws(Exception::class)
    private fun launchCsqttCore(
        service: Service,
        config: ProfileItem,
        vpnInterface: ParcelFileDescriptor?,
        isReload: Boolean,
    ) {
        if (vpnInterface == null) error("CSQTT requires VPN mode")
        currentConfig = config
        NotificationManager.showNotification(currentConfig)
        // csqtt-proxy seam: the server assigns the tunnel IP/DNS at session setup (CONFIG
        // event); the VPN-mode service rebuilds its interface with them and re-hands the fd.
        CsqttProcess.start(service, config, vpnInterface) { cfg ->
            (service as? CoreVpnService)?.rebuildCsqttInterface(cfg)
        }
        val anchorPort = Utils.findRandomFreePort()
        coreController.startLoop(CsqttAnchorConfig.render(anchorPort), 0)
        if (!isRunning()) {
            error("Core failed to start")
        }
        if (!isReload) {
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_SUCCESS, "")
        }
        NotificationManager.startSpeedNotification()
        startCsqttConnectWatch(service)
        LogUtil.i(AppConfig.TAG, "StartCore-Manager: CSQTT core started successfully")
    }

    /**
     * olcrtc-proxy seam: failure path for an olcrtc client whose local SOCKS listener never came up.
     *
     * The client joins a WebRTC conference, which takes tens of seconds, so [launchCore] does not
     * wait for the listener. When it never appears, Xray keeps running on an outbound that fails
     * every connection: the session is announced as a failed start and stopped through the regular
     * service command, so the UI leaves "connected" instead of showing a tunnel that passes no
     * traffic. A profile switch or stop that happened meanwhile already owns the lifecycle, so the
     * report is dropped unless this profile is still the running one.
     */
    private fun reportOlcNotReady(service: Service, guid: String, error: Exception) {
        if (!isRunning() || MmkvManager.getSelectServer() != guid) return
        LogUtil.e(
            AppConfig.TAG,
            "StartCore-Manager: olcrtc client not ready (${service.javaClass.simpleName}, " +
                "start, olcrtc listener, profile=$guid): ${error.message}",
            error
        )
        MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, error.message.orEmpty())
        MessageHelper.sendMsg2Service(service, AppConfig.MSG_STATE_STOP, "")
    }

    /**
     * csqtt-proxy seam: watch the csqtt session until its tunnel is established, so a session
     * that cannot come up is reported instead of staying "connected" forever.
     *
     * Xray runs only as a lifecycle anchor for this profile, so nothing else notices a failing
     * tunnel: while the client fails to join its VK call (it logs `CALL_UNAVAILABLE` and keeps
     * printing `Активных: 0`), or after a client that will never be relaunched, the daemon,
     * the notification and the VPN interface stay up and the UI keeps showing a live tunnel
     * that passes no traffic. This watchdog turns the client's own evidence into the regular
     * failure path: rotation when profile failover is enabled and another profile exists,
     * otherwise the stop path plus the failure message.
     */
    private fun startCsqttConnectWatch(service: Service) {
        csqttConnectJob?.cancel()
        csqttConnectJob = failoverScope.launch {
            while (isActive) {
                delay(CSQTT_CONNECT_SAMPLE_INTERVAL_MS)
                if (!isRunning() || currentConfig?.configType != EConfigType.CSQTT) return@launch
                // No upstream network: no client can connect, and the running client resumes
                // by itself when the network returns. Judge nothing until one exists.
                if (!upstreamAvailable) continue
                val sample = CsqttProcess.tunnelSample() ?: return@launch
                if (!ProfileFailoverPolicy.csqttSessionAbandoned(
                        terminalFailure = sample.terminalFailure,
                        everConnected = sample.everConnected,
                        workers = sample.workers,
                        degraded = sample.degraded,
                        uptimeMs = sample.uptimeMs,
                    )
                ) {
                    continue
                }
                reportCsqttSessionAbandoned(service, sample)
                return@launch
            }
        }
    }

    /**
     * Failure path for a csqtt session whose tunnel cannot come up.
     *
     * Rotation stays with the failover monitor whenever the user enabled it: that monitor
     * probes this same client and owns the profile selection, so rotating here too would
     * advance the selection twice. Without an alternative profile (or with failover off) the
     * session is announced as a failed start and stopped through the regular service command,
     * so the UI leaves "connected" and the VPN does not stay on a blackhole tunnel.
     */
    private fun reportCsqttSessionAbandoned(service: Service, sample: CsqttTunnelSample) {
        val guid = MmkvManager.getSelectServer()
        val reason = if (sample.terminalFailure) {
            "the client will not be relaunched"
        } else {
            "no TURN worker connected within ${ProfileFailoverPolicy.CSQTT_CONNECT_DEADLINE_MS / 1000} s"
        }
        LogUtil.e(
            AppConfig.TAG,
            "StartCore-Manager: CSQTT session abandoned (VPN, csqtt connect, profile=$guid): $reason, " +
                "workers=${sample.workers} degraded=${sample.degraded} uptime=${sample.uptimeMs} ms"
        )
        val order = MmkvManager.decodeAllServerList().filter { MmkvManager.decodeServerConfig(it) != null }
        val next = ProfileFailoverPolicy.nextProfileGuid(order, guid)
        if (next != null && MmkvManager.decodeSettingsBool(AppConfig.PREF_AUTO_SWITCH_PROFILE)) {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CSQTT profile failover rotates to $next")
            return
        }
        MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, "")
        MessageHelper.sendMsg2Service(service, AppConfig.MSG_STATE_STOP, "")
    }

    /**
     * Stops the V2Ray core service.
     * Unregisters broadcast receivers, stops notifications, and shuts down plugins.
     * @return True if the core was stopped successfully, false otherwise.
     */
    fun stopCoreLoop(): Boolean {
        connectionTestScope.coroutineContext.cancelChildren()
        // Prevent new failover work before releasing dependencies; a stop racing an in-flight
        // profile switch follows the same ordering as a stop racing a network-handover reload.
        failoverJob?.cancel()
        failoverJob = null
        csqttConnectJob?.cancel()
        csqttConnectJob = null
        failoverPolicy.reset()
        failoverDownlinkBytes.set(0L)
        val service = getService() ?: return false

        networkMonitor?.unregister()
        networkMonitor = null
        upstreamAvailable = true
        currentVpnInterface = null

        if (isRunning()) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    coreController.stopLoop()
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to stop V2Ray loop", e)
                }
            }
        }

        // naive-proxy seam: stop the naive companion alongside the core.
        NaiveProxy.stopCompanion()
        // trusttunnel-proxy seam: stop the TrustTunnel client(s) alongside the core.
        TtProcess.stop()
        // olcrtc-proxy seam: stop the olcrtc client(s) alongside the core.
        OlcProcess.stop()
        // openflux-proxy seam: stop the OpenFlux client alongside the core.
        OfProcess.stop()
        // csqtt-proxy seam: stop the csqtt client alongside the core.
        CsqttProcess.stop()

        // Close existing browser dialer
        CoreNativeManager.reconcileBrowserDialer("")
        if (browserDialer != null) {
            browserDialer!!.stop()
            browserDialer = null
        }

        MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_STOP_SUCCESS, "")
        NotificationManager.cancelNotification()

        try {
            service.unregisterReceiver(mMsgReceive)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to unregister receiver", e)
        }

        return true
    }

    /**
     * Subscribes to upstream network changes for whichever run mode is active.
     * All three services share this manager, so the tunnel recovers from a handover in proxy only
     * and root mode as well, not just behind the VPN interface.
     */
    private fun startNetworkMonitor(service: Service) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (networkMonitor != null) return

        val connectivity = service.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        networkMonitor = NetworkMonitor(
            connectivity = connectivity,
            onUnderlyingNetworksChanged = { networks ->
                // Without an upstream network no profile can carry traffic: keep the current
                // one (its client keeps retrying) instead of spending a restart on it.
                upstreamAvailable = !networks.isNullOrEmpty()
                serviceControl?.get()?.setUnderlyingNetworks(networks)
            },
            onHandover = { handleNetworkHandover() },
        ).also { it.register() }
    }

    /**
     * Rebuild the core after the upstream network changed, so outbound server domains resolve
     * on the new network instead of the one that is gone. A CSQTT profile is exempt: its
     * tunnel belongs to the csqtt client, which reconnects its own TURN workers on the new
     * default network, and the Xray anchor has no outbound domains to re-resolve. Restarting
     * the client here would drop the tunnel while the new network cannot resolve anything yet
     * and leave the core stopped.
     */
    private fun handleNetworkHandover() {
        if (currentConfig?.configType == EConfigType.CSQTT) {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: Network handover on CSQTT, client reconnects itself")
            return
        }
        reloadCore()
    }

    /**
     * Restarts the core in place after the upstream network changed: the service, the notification
     * and the VPN interface all stay up, so nothing of this is visible.
     *
     * The config is rebuilt on purpose, outbound server domains are resolved while building it and
     * an address resolved on a network that is gone can be unusable on the new one.
     *
     * @return True if the core is running again.
     */
    private fun reloadCore(): Boolean {
        if (isReloading) return false
        val service = getService() ?: return false
        if (!isRunning()) return false

        return try {
            val tunFd = currentVpnInterface

            isReloading = true
            connectionTestScope.coroutineContext.cancelChildren()
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: Core reload start...")

            coreController.stopLoop()
            launchCore(service, tunFd, isReload = true)

            LogUtil.i(AppConfig.TAG, "StartCore-Manager: Core reload finished")
            true
        } catch (e: Exception) {
            val message = e.message?.takeUnless { it.isBlank() } ?: e.javaClass.simpleName
            LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to reload core: $message", e)
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_FAILURE, message)
            false
        } finally {
            isReloading = false
        }
    }

    /**
     * VPN-mode profile failover: watch the proxy downlink while the core runs and, when the
     * active profile stops passing traffic, activate the next profile below it in the stored
     * list (wrapping from the last to the first) and restart the core in place.
     *
     * Only [CoreVpnService] starts the monitor; proxy-only and root modes keep their behavior.
     * CSQTT profiles take their traffic counters and their probe from the csqtt client, because
     * the Xray anchor carries no user traffic and the daemon's own sockets cannot enter the
     * csqtt tunnel (see [probeCsqttTunnelHealth]). An olcrtc client that is still joining its
     * conference suspends the monitor: its listener comes up tens of seconds after the core, and
     * judging that window would rotate away from a profile that is about to pass traffic.
     */
    private fun startFailoverMonitor(service: Service) {
        if (service !is CoreVpnService) return
        if (failoverJob != null) return
        failoverPolicy.reset()
        failoverDownlinkBytes.set(0L)
        failoverJob = failoverScope.launch {
            val initialCsqtt = CsqttProcess.tunnelSample()
            var csqttDownlinkBaseline = initialCsqtt?.bytesDown ?: 0L
            var csqttUplinkBaseline = initialCsqtt?.bytesUp ?: 0L
            while (isActive) {
                delay(FAILOVER_SAMPLE_INTERVAL_MS)
                if (!MmkvManager.decodeSettingsBool(AppConfig.PREF_AUTO_SWITCH_PROFILE) ||
                    !isRunning() || isReloading || !upstreamAvailable || !OlcProcess.isReady()
                ) {
                    failoverPolicy.reset()
                    failoverDownlinkBytes.set(0L)
                    val csqtt = CsqttProcess.tunnelSample()
                    csqttDownlinkBaseline = csqtt?.bytesDown ?: 0L
                    csqttUplinkBaseline = csqtt?.bytesUp ?: 0L
                    continue
                }
                val isCsqtt = currentConfig?.configType == EConfigType.CSQTT
                var uplink = 0L
                val downlink = if (isCsqtt) {
                    // csqtt owns the TUN; the client reports cumulative tunnel counters in
                    // STATS events (every 500 ms). Sample both directions, clamping resets.
                    val csqtt = CsqttProcess.tunnelSample()
                    val down = csqtt?.bytesDown ?: 0L
                    val up = csqtt?.bytesUp ?: 0L
                    uplink = ProfileFailoverPolicy.downlinkDelta(up, csqttUplinkBaseline)
                    csqttUplinkBaseline = up
                    val downDelta = ProfileFailoverPolicy.downlinkDelta(down, csqttDownlinkBaseline)
                    csqttDownlinkBaseline = down
                    downDelta
                } else {
                    // While the speed loop runs it is the sole stats querier and every query
                    // feeds the accumulator; otherwise sample here so silence is still observed.
                    if (!NotificationManager.isSpeedNotificationActive()) {
                        queryAllOutboundTrafficStats()
                    }
                    failoverDownlinkBytes.getAndSet(0L)
                }
                if (failoverPolicy.onTrafficSample(downlink) != ProfileFailoverPolicy.Decision.PROBE) continue
                val healthy: Boolean? = if (isCsqtt) {
                    probeCsqttTunnelHealth(CsqttProcess.tunnelSample(), uplink, downlink)
                } else {
                    probeFailoverHealth()
                }
                // An inconclusive CSQTT probe (client still connecting) spends no evidence.
                if (healthy == null) continue
                if (failoverPolicy.onProbeResult(healthy) == ProfileFailoverPolicy.Decision.SWITCH) {
                    switchToNextProfile()
                }
            }
        }
    }

    /**
     * Downlink bytes across proxy outbounds. Direct, blocked and DNS outbounds do not prove
     * the proxy alive, so they are excluded; custom proxy tags still count.
     */
    private fun proxyDownlinkOf(stats: List<OutboundTrafficStat>): Long =
        stats.asSequence()
            .filter { it.direction == AppConfig.DOWNLINK }
            .filter {
                it.tag != AppConfig.TAG_DIRECT && it.tag != AppConfig.TAG_BLOCKED &&
                    it.tag != AppConfig.TAG_DNS && it.tag != AppConfig.TAG_DOMESTIC_DNS
            }
            .sumOf { it.value }

    /**
     * Active health probe through the running core, mirroring the user delay test: primary
     * URL first, fallback second. A reachable test URL proves the profile passes traffic even
     * when the current workload is upload-only or idle.
     */
    private fun probeFailoverHealth(): Boolean {
        val time = try {
            coreController.measureDelay(SettingsManager.getDelayTestUrl())
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "StartCore-Manager: Failover probe failed (VPN, health probe)", e)
            -1L
        }
        if (time >= 0L) return true
        return try {
            coreController.measureDelay(SettingsManager.getDelayTestUrl(true)) >= 0L
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "StartCore-Manager: Failover fallback probe failed (VPN, health probe)", e)
            false
        }
    }

    /**
     * Health probe for a CSQTT profile. The daemon cannot dial through the tunnel itself:
     * v2rayNG excludes its own package from the VPN, so a daemon socket bypasses the tunnel
     * and binding it to the VPN network is refused with EPERM by netd. The csqtt client's own
     * evidence is therefore the probe — a live process, fresh STATS with active TURN workers,
     * no transport-timeout burst since its last worker connected, and no sustained uplink that
     * the tunnel swallowed without returning a single downlink byte.
     *
     * @return true healthy, false failed, null inconclusive while the client is still connecting
     */
    private fun probeCsqttTunnelHealth(
        sample: CsqttTunnelSample?,
        uplinkDelta: Long,
        downlinkDelta: Long,
    ): Boolean? {
        val verdict = ProfileFailoverPolicy.csqttTunnelProbe(
            clientAlive = sample?.clientAlive == true,
            workers = sample?.workers ?: 0,
            statsAgeMs = sample?.statsAgeMs,
            uptimeMs = sample?.uptimeMs ?: 0L,
            degraded = sample?.degraded ?: true,
            downlinkDelta = downlinkDelta,
            uplinkDelta = uplinkDelta,
        )
        LogUtil.d(
            AppConfig.TAG,
            "StartCore-Manager: Failover CSQTT tunnel probe verdict=$verdict " +
                "workers=${sample?.workers} statsAge=${sample?.statsAgeMs} degraded=${sample?.degraded} " +
                "up=$uplinkDelta down=$downlinkDelta"
        )
        return verdict
    }

    /**
     * Activate the next profile and bring the core back up. Between regular profiles the
     * restart is in place: the VPN interface, tun2socks and the foreground notification stay
     * up, only the core config is rebuilt, exactly like a network-handover reload. A failed
     * reload leaves the core stopped and announces the failure through the regular
     * [reloadCore] path; the monitor then waits for a new start.
     *
     * When either side is a CSQTT profile the interface and tunnel ownership differ (csqtt
     * owns the TUN with a server-assigned interface, no tun2socks), so the switch goes
     * through the regular full-restart command instead; the new start rebuilds the interface
     * and tun2socks for the new profile type and announces stop/start to the UI itself.
     */
    private fun switchToNextProfile() {
        val service = getService() ?: return
        if (!isRunning() || isReloading) return
        val order = MmkvManager.decodeAllServerList().filter { MmkvManager.decodeServerConfig(it) != null }
        val current = MmkvManager.getSelectServer()
        val next = ProfileFailoverPolicy.nextProfileGuid(order, current)
        if (next == null) {
            // No alternative profile exists; keep the current one and re-evaluate later.
            failoverPolicy.reset()
            return
        }
        val nextConfig = MmkvManager.decodeServerConfig(next)
        LogUtil.i(AppConfig.TAG, "StartCore-Manager: Failover rotating profile (VPN), from=$current to=$next")
        MmkvManager.setSelectServer(next)
        failoverPolicy.reset()
        failoverDownlinkBytes.set(0L)
        if (ProfileFailoverPolicy.requiresFullRestart(currentConfig?.configType, nextConfig?.configType)) {
            MessageHelper.sendMsg2Service(service, AppConfig.MSG_STATE_RESTART, "")
            return
        }
        if (reloadCore()) {
            // A reload does not announce success; the UI must learn the new active profile.
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_STATE_START_SUCCESS, "")
        }
    }

    /**
     * Queries and resets all outbound traffic counters in one core call.
     * Go side format: tag,direction,value;tag,direction,value;
     */
    fun queryAllOutboundTrafficStats(): List<OutboundTrafficStat> {
        // The stats manager is gone once the core stops, querying it then reaches into freed state.
        if (!isRunning()) return emptyList()

        val payload = coreController.queryAllOutboundTrafficStats()

        val result = ArrayList<OutboundTrafficStat>()

        payload.split(';').forEach { entry ->
            if (entry.isBlank()) return@forEach

            val parts = entry.split(',', limit = 3)
            if (parts.size != 3) return@forEach

            val value = parts[2].toLongOrNull() ?: return@forEach

            result.add(
                OutboundTrafficStat(
                    tag = parts[0],
                    direction = parts[1],
                    value = value,
                )
            )
        }
//        LogUtil.d(AppConfig.TAG, "Queried outbound traffic stats: $result")
        // Feed the failover monitor: counters reset on read, so every querier's sample must
        // be accumulated here or the monitor and the speed loop would steal bytes from each other.
        if (failoverJob != null) {
            failoverDownlinkBytes.addAndGet(proxyDownlinkOf(result))
        }
        return result
    }

    /**
     * Measures the connection delay for the current V2Ray configuration.
     * Tests with primary URL first, then falls back to alternative URL if needed.
     * Also fetches remote IP information if the delay test was successful.
     */
    private fun measureV2rayDelay(requestId: String) {
        val service = getService() ?: return
        if (!isRunning() || isReloading) {
            MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_CANCEL, "", requestId)
            return
        }

        connectionTestScope.coroutineContext.cancelChildren()
        connectionTestScope.launch {
            var time = -1L
            var errorStr = ""

            try {
                time = coreController.measureDelay(SettingsManager.getDelayTestUrl())
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to measure delay", e)
                errorStr = e.message?.substringAfter("\":").orEmpty()
            }
            if (time == -1L) {
                ensureActive()
                try {
                    time = coreController.measureDelay(SettingsManager.getDelayTestUrl(true))
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "StartCore-Manager: Failed to measure delay", e)
                    errorStr = e.message?.substringAfter("\":").orEmpty()
                }
            }

            ensureActive()
            val initialResult = ConnectionTestResult(
                delayMillis = time,
                errorMessage = errorStr,
                country = null,
                ipAddress = null,
            )
            withContext(Dispatchers.Main.immediate) {
                if (isRunning()) {
                    MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_RESULT, initialResult, requestId)
                } else {
                    MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_CANCEL, "", requestId)
                    return@withContext
                }
            }

            if (time >= 0) {
                val endpoint = SpeedtestManager.getRemoteIPInfo()
                if (endpoint != null && (endpoint.country != null || endpoint.ipAddress != null)) {
                    ensureActive()
                    val fullResult = ConnectionTestResult(
                        delayMillis = time,
                        errorMessage = errorStr,
                        country = endpoint.country,
                        ipAddress = endpoint.ipAddress,
                    )
                    withContext(Dispatchers.Main.immediate) {
                        if (isRunning()) {
                            MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_RESULT, fullResult, requestId)
                        }
                    }
                }
            }
        }.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                MessageHelper.sendMsg2UI(service, AppConfig.MSG_MEASURE_DELAY_CANCEL, "", requestId)
            }
        }
    }

    /**
     * Gets the current service instance.
     * @return The current service instance, or null if not available.
     */
    private fun getService(): Service? {
        return serviceControl?.get()?.getService()
    }

    /**
     * Core callback handler implementation for handling V2Ray core events.
     * Handles startup, shutdown, socket protection, and status emission.
     */
    private class CoreCallback : CoreCallbackHandler {
        /**
         * Called when V2Ray core starts up.
         * @return 0 for success, any other value for failure.
         */
        override fun startup(): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback startup")
            return 0
        }

        /**
         * Called when V2Ray core shuts down.
         * @return 0 for success, any other value for failure.
         */
        override fun shutdown(): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback shutdown")
            return 0
        }

        /**
         * Called when V2Ray core emits status information.
         * @param l Status code.
         * @param s Status message.
         * @return Always returns 0.
         */
        override fun onEmitStatus(l: Long, s: String?): Long {
            LogUtil.i(AppConfig.TAG, "StartCore-Manager: CoreCallback onEmitStatus $s")
            return 0
        }
    }

    /**
     * Process finder implementation for Xray core.
     * Uses ConnectivityManager to find the owning UID of a connection based on network parameters.
     */
    private class XrayProcessFinder(context: Context) : ProcessFinder {
        private val cm: ConnectivityManager? = context.getSystemService(ConnectivityManager::class.java)

        override fun findProcessByConnection(network: String, srcIP: String, srcPort: Long, destIP: String, destPort: Long): Long {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1L
            if (cm == null) return -1L
            val proto = when (network) {
                "tcp" -> OsConstants.IPPROTO_TCP
                "udp" -> OsConstants.IPPROTO_UDP
                else -> return -1L
            }

            if (destIP.isBlank() || destPort == 0L) {
                LogUtil.d(AppConfig.TAG, "ProcessFinder: Find $network connection from $srcIP:$srcPort to :$destPort, (no dest)")
                return -1L
            }

            return try {
                val uid = cm.getConnectionOwnerUid(
                    proto,
                    InetSocketAddress(srcIP, srcPort.toInt()),
                    InetSocketAddress(destIP, destPort.toInt())
                ).toLong()
                LogUtil.d(AppConfig.TAG, "ProcessFinder: Find $network connection from $srcIP:$srcPort to $destIP:$destPort, uid=$uid")
                //LogUtil.d(AppConfig.TAG, "ProcessFinder: Find $network connection from $srcIP:$srcPort to $destIP:$destPort, uid=$uid,${PackageUidResolver.uidToPackageName(uid.toString())}")

                uid
            } catch (_: Exception) {
                -1L
            }
        }
    }

    /**
     * Broadcast receiver for handling messages sent to the service.
     * Handles registration, service control, and screen events.
     */
    private class ReceiveMessageHandler : BroadcastReceiver() {
        /**
         * Handles received broadcast messages.
         * Processes service control messages and screen state changes.
         * @param ctx The context in which the receiver is running.
         * @param intent The intent being received.
         */
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val serviceControl = serviceControl?.get() ?: return
            when (intent?.getIntExtra("key", 0)) {
                AppConfig.MSG_REGISTER_CLIENT -> {
                    if (isRunning()) {
                        MessageHelper.sendMsg2UI(serviceControl.getService(), AppConfig.MSG_STATE_RUNNING, "")
                    } else {
                        MessageHelper.sendMsg2UI(serviceControl.getService(), AppConfig.MSG_STATE_NOT_RUNNING, "")
                    }
                }

                AppConfig.MSG_UNREGISTER_CLIENT -> {
                    // nothing to do
                }

                AppConfig.MSG_STATE_START -> {
                    // nothing to do
                }

                AppConfig.MSG_STATE_STOP -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Stop service")
                    serviceControl.stopService()
                }

                AppConfig.MSG_STATE_RESTART -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Restart service")
                    // The UI and daemon run in separate processes, so acknowledge the active
                    // daemon before stopping it instead of relying on possibly stale UI state.
                    if (isOrderedBroadcast) resultCode = Activity.RESULT_OK

                    val pendingResult = goAsync()
                    CoroutineScope(Dispatchers.Default).launch {
                        try {
                            serviceControl.stopService()
                            delay(500L)
                            LauncherManager.startService(serviceControl.getService())
                        } finally {
                            pendingResult.finish()
                        }
                    }
                }

                AppConfig.MSG_MEASURE_DELAY -> {
                    if (isOrderedBroadcast) resultCode = Activity.RESULT_OK
                    measureV2rayDelay(intent.getStringExtra("content").orEmpty())
                }
            }

            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Screen off")
                    NotificationManager.stopSpeedNotification()
                }

                Intent.ACTION_SCREEN_ON -> {
                    LogUtil.i(AppConfig.TAG, "StartCore-Manager: Screen on")
                    NotificationManager.startSpeedNotification()
                }
            }
        }
    }
}
