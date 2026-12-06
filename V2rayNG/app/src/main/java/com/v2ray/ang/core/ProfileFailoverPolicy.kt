package com.v2ray.ang.core

import com.v2ray.ang.enums.EConfigType

/**
 * Pure decision logic for VPN profile failover: when the active profile stops delivering
 * downlink traffic, the daemon probes connectivity through the core and, after repeated
 * probe failures, rotates to the next profile below it in the stored list.
 *
 * Downlink silence alone is not a failure (an idle device or an upload-only stream is
 * silent too), so every switch requires failed active probes; any downlink byte proves
 * the profile alive and resets all accumulated evidence.
 *
 * A CSQTT profile is probed through the csqtt client's own health stream instead of the
 * core, because the daemon cannot route its own probes into the tunnel; see [csqttTunnelProbe].
 */
class ProfileFailoverPolicy(
    private val silentSamplesBeforeProbe: Int = DEFAULT_SILENT_SAMPLES_BEFORE_PROBE,
    private val failedProbesBeforeSwitch: Int = DEFAULT_FAILED_PROBES_BEFORE_SWITCH,
) {
    enum class Decision { NONE, PROBE, SWITCH }

    private var silentSamples = 0
    private var failedProbes = 0

    init {
        require(silentSamplesBeforeProbe >= 1) { "silentSamplesBeforeProbe must be positive" }
        require(failedProbesBeforeSwitch >= 1) { "failedProbesBeforeSwitch must be positive" }
    }

    /**
     * Feed one sampling window of proxy downlink bytes.
     * [Decision.PROBE] means the silence persisted long enough to verify the profile actively.
     */
    fun onTrafficSample(downlinkDelta: Long): Decision {
        if (downlinkDelta > 0L) {
            reset()
            return Decision.NONE
        }
        silentSamples++
        if (silentSamples < silentSamplesBeforeProbe) return Decision.NONE
        // Restart the silence window so probes stay spaced while failures accumulate.
        silentSamples = 0
        return Decision.PROBE
    }

    /** Feed the outcome of the active probe requested by [onTrafficSample]. */
    fun onProbeResult(success: Boolean): Decision {
        if (success) {
            reset()
            return Decision.NONE
        }
        failedProbes++
        return if (failedProbes >= failedProbesBeforeSwitch) Decision.SWITCH else Decision.NONE
    }

    /** Forget all accumulated evidence; call on start, stop, and after a profile switch. */
    fun reset() {
        silentSamples = 0
        failedProbes = 0
    }

    companion object {
        /** Silent sampling windows before an active probe (the daemon samples every 5 s). */
        const val DEFAULT_SILENT_SAMPLES_BEFORE_PROBE = 4

        /** Consecutive failed probes before rotating to the next profile. */
        const val DEFAULT_FAILED_PROBES_BEFORE_SWITCH = 2

        /**
         * The profile below [currentGuid] in [order], wrapping from the last entry to the
         * first. A missing or null current selection starts at the first entry. Returns null
         * when there is no different profile to switch to (empty list or a single profile).
         */
        fun nextProfileGuid(order: List<String>, currentGuid: String?): String? {
            if (order.isEmpty()) return null
            val index = if (currentGuid == null) -1 else order.indexOf(currentGuid)
            val candidate = if (index < 0) order.first() else order[(index + 1) % order.size]
            return candidate.takeIf { it != currentGuid }
        }

        /**
         * Downlink delta between two cumulative counter readings (e.g. the csqtt client's
         * STATS bytes_down). A client restart resets the counter, so a negative difference
         * means no observed traffic, not negative traffic.
         */
        fun downlinkDelta(current: Long, previous: Long): Long = (current - previous).coerceAtLeast(0L)

        /**
         * Verdict of one CSQTT tunnel probe, or null when the evidence is still inconclusive.
         *
         * v2rayNG cannot probe a CSQTT tunnel with its own sockets: the app excludes its own
         * package from the VPN, so every daemon socket bypasses the tunnel, and netd refuses
         * to bind one to the VPN network with EPERM. The csqtt client therefore is the probe.
         * Its STATS events (every 500 ms) carry the active TURN workers, NETWORK_SUSPECT marks
         * a burst of transport timeouts, and READY marks a worker connection (recovery, see
         * [degraded]). The sampling window adds the last piece: a tunnel that accepted uplink
         * but returned not one downlink byte is not forwarding, whatever the workers say — a
         * live path always returns at least TCP acknowledgements.
         *
         * @param clientAlive the csqtt process is running
         * @param workers active TURN workers in the latest STATS
         * @param statsAgeMs age of the latest STATS; null when none arrived yet
         * @param uptimeMs elapsed time since the client process started
         * @param degraded NETWORK_SUSPECT or TUN_LOST arrived and no worker connected since
         * @param downlinkDelta downlink bytes written into the TUN during the sampling window
         * @param uplinkDelta uplink bytes read from the TUN during the sampling window
         */
        fun csqttTunnelProbe(
            clientAlive: Boolean,
            workers: Int,
            statsAgeMs: Long?,
            uptimeMs: Long,
            degraded: Boolean,
            downlinkDelta: Long,
            uplinkDelta: Long,
        ): Boolean? {
            if (!clientAlive || degraded) return false
            if (downlinkDelta <= 0L && uplinkDelta >= UPLINK_WITHOUT_DOWNLINK_BYTES) return false
            val statsAge = statsAgeMs ?: return if (uptimeMs > CSQTT_STALE_STATS_MS) false else null
            if (statsAge > CSQTT_STALE_STATS_MS) return false
            if (workers > 0) return true
            return if (uptimeMs > CSQTT_CONNECT_DEADLINE_MS) false else null
        }

        /**
         * Whether a CSQTT session must be reported as failed instead of staying silently
         * "connected". Xray runs only as a lifecycle anchor for this profile, so a client that
         * never connects a worker keeps the daemon, the notification and the VPN interface up
         * while nothing passes: the app has no state of its own that could say otherwise, and
         * only the client's own evidence can.
         *
         * The session is abandoned when the supervisor will never relaunch the client, or when
         * the client lived past [CSQTT_CONNECT_DEADLINE_MS] without connecting a single worker.
         * A client that connects no worker does not count while it is in a transport-timeout
         * state ([degraded]): it is retrying a network that is not there yet and recovers by
         * itself when the network returns, so stopping the session then would lose a tunnel
         * that is merely waiting for connectivity.
         *
         * @param terminalFailure the supervisor spent its restart budget or could not relaunch
         * @param everConnected a worker connected since the current client process started
         * @param workers active TURN workers in the latest STATS
         * @param degraded NETWORK_SUSPECT or TUN_LOST arrived and no worker connected since
         * @param uptimeMs elapsed time since the current client process started
         */
        fun csqttSessionAbandoned(
            terminalFailure: Boolean,
            everConnected: Boolean,
            workers: Int,
            degraded: Boolean,
            uptimeMs: Long,
        ): Boolean {
            if (terminalFailure) return true
            if (everConnected || workers > 0) return false
            if (degraded) return false
            return uptimeMs > CSQTT_CONNECT_DEADLINE_MS
        }

        /** csqtt emits STATS every 500 ms; this many missed readings mean the client stalled. */
        const val CSQTT_STALE_STATS_MS = 5_000L

        /**
         * Uplink bytes in one sampling window that produced no downlink at all. TCP
         * acknowledgements alone exceed this on a live path, so sustained pure uplink of this
         * size means the tunnel forwards one way only (dead peer or relay).
         */
        const val UPLINK_WITHOUT_DOWNLINK_BYTES = 8L * 1024L

        /** A client that has not connected a single TURN worker by now is not going to work. */
        const val CSQTT_CONNECT_DEADLINE_MS = 120_000L

        /**
         * A switch involving a CSQTT profile on either side needs a full service restart:
         * csqtt owns the TUN with a server-assigned interface and no tun2socks, while other
         * types use the standard interface and may run hev-socks5-tunnel. An in-place core
         * reload cannot transfer interface and tunnel ownership between the two shapes.
         */
        fun requiresFullRestart(from: EConfigType?, to: EConfigType?): Boolean =
            from == EConfigType.CSQTT || to == EConfigType.CSQTT
    }
}
