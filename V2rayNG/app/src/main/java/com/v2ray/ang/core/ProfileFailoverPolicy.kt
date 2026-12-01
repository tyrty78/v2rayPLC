package com.v2ray.ang.core

/**
 * Pure decision logic for VPN profile failover: when the active profile stops delivering
 * downlink traffic, the daemon probes connectivity through the core and, after repeated
 * probe failures, rotates to the next profile below it in the stored list.
 *
 * Downlink silence alone is not a failure (an idle device or an upload-only stream is
 * silent too), so every switch requires failed active probes; any downlink byte proves
 * the profile alive and resets all accumulated evidence.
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
    }
}
