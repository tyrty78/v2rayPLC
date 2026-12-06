package com.v2ray.ang.core

import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * VPN profile failover decisions: downlink silence must only trigger an active probe, never
 * a switch by itself (an idle device or an upload-only stream is silent too); a switch
 * requires repeated failed probes, and any downlink byte clears all accumulated evidence.
 * Rotation picks the profile below the current one and wraps from the last to the first.
 */
class ProfileFailoverPolicyTest {

    //region traffic sampling and probe decisions

    @Test
    fun downlinkTrafficNeverProbes() {
        val policy = ProfileFailoverPolicy(silentSamplesBeforeProbe = 2, failedProbesBeforeSwitch = 2)
        repeat(10) {
            assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onTrafficSample(1024L))
        }
    }

    @Test
    fun probeRequestedOnlyAfterConfiguredSilentSamples() {
        val policy = ProfileFailoverPolicy(silentSamplesBeforeProbe = 3, failedProbesBeforeSwitch = 2)
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.PROBE, policy.onTrafficSample(0L))
    }

    @Test
    fun downlinkResetsTheSilenceWindow() {
        val policy = ProfileFailoverPolicy(silentSamplesBeforeProbe = 3, failedProbesBeforeSwitch = 2)
        policy.onTrafficSample(0L)
        policy.onTrafficSample(0L)
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onTrafficSample(1L))
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.PROBE, policy.onTrafficSample(0L))
    }

    @Test
    fun failedProbesAccumulateAcrossSpacedProbeWindows() {
        val policy = ProfileFailoverPolicy(silentSamplesBeforeProbe = 2, failedProbesBeforeSwitch = 2)
        // First probe window.
        policy.onTrafficSample(0L)
        assertEquals(ProfileFailoverPolicy.Decision.PROBE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onProbeResult(false))
        // Silence window restarts, so the second probe stays spaced from the first.
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.PROBE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.SWITCH, policy.onProbeResult(false))
    }

    @Test
    fun successfulProbeResetsFailureCount() {
        val policy = ProfileFailoverPolicy(silentSamplesBeforeProbe = 1, failedProbesBeforeSwitch = 2)
        assertEquals(ProfileFailoverPolicy.Decision.PROBE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onProbeResult(false))
        assertEquals(ProfileFailoverPolicy.Decision.PROBE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onProbeResult(true))
        // The earlier failure was cleared: one new failure must not switch.
        assertEquals(ProfileFailoverPolicy.Decision.PROBE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onProbeResult(false))
        assertEquals(ProfileFailoverPolicy.Decision.PROBE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.SWITCH, policy.onProbeResult(false))
    }

    @Test
    fun downlinkBetweenFailedProbesResetsFailures() {
        val policy = ProfileFailoverPolicy(silentSamplesBeforeProbe = 1, failedProbesBeforeSwitch = 2)
        policy.onTrafficSample(0L)
        policy.onProbeResult(false)
        // Traffic resumed: the profile is alive, the pending failure must not count.
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onTrafficSample(512L))
        policy.onTrafficSample(0L)
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onProbeResult(false))
    }

    @Test
    fun resetClearsSilenceAndFailures() {
        val policy = ProfileFailoverPolicy(silentSamplesBeforeProbe = 2, failedProbesBeforeSwitch = 2)
        policy.onTrafficSample(0L)
        policy.onTrafficSample(0L)
        policy.onProbeResult(false)
        policy.reset()
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.PROBE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onProbeResult(false))
    }

    @Test
    fun singleFailedProbeSwitchesWhenConfigured() {
        val policy = ProfileFailoverPolicy(silentSamplesBeforeProbe = 1, failedProbesBeforeSwitch = 1)
        assertEquals(ProfileFailoverPolicy.Decision.PROBE, policy.onTrafficSample(0L))
        assertEquals(ProfileFailoverPolicy.Decision.SWITCH, policy.onProbeResult(false))
    }

    //endregion

    //region rotation to the next profile

    @Test
    fun nextProfileIsTheOneBelowCurrent() {
        val order = listOf("a", "b", "c")
        assertEquals("b", ProfileFailoverPolicy.nextProfileGuid(order, "a"))
        assertEquals("c", ProfileFailoverPolicy.nextProfileGuid(order, "b"))
    }

    @Test
    fun lastProfileWrapsToFirst() {
        val order = listOf("a", "b", "c")
        assertEquals("a", ProfileFailoverPolicy.nextProfileGuid(order, "c"))
    }

    @Test
    fun unknownCurrentStartsAtFirst() {
        val order = listOf("a", "b")
        assertEquals("a", ProfileFailoverPolicy.nextProfileGuid(order, "missing"))
    }

    @Test
    fun nullCurrentStartsAtFirst() {
        val order = listOf("a", "b")
        assertEquals("a", ProfileFailoverPolicy.nextProfileGuid(order, null))
    }

    @Test
    fun emptyListHasNoCandidate() {
        assertNull(ProfileFailoverPolicy.nextProfileGuid(emptyList(), "a"))
        assertNull(ProfileFailoverPolicy.nextProfileGuid(emptyList(), null))
    }

    @Test
    fun singleProfileHasNoDifferentCandidate() {
        assertNull(ProfileFailoverPolicy.nextProfileGuid(listOf("a"), "a"))
        assertEquals("a", ProfileFailoverPolicy.nextProfileGuid(listOf("a"), "other"))
    }

    //endregion

    //region cumulative counter deltas (csqtt STATS bytes_down)

    @Test
    fun deltaIsTheDifferenceBetweenReadings() {
        assertEquals(0L, ProfileFailoverPolicy.downlinkDelta(1000L, 1000L))
        assertEquals(500L, ProfileFailoverPolicy.downlinkDelta(1500L, 1000L))
    }

    @Test
    fun counterResetClampsToZeroInsteadOfNegativeTraffic() {
        // The csqtt client restarts its counter from zero; that is silence, not negative bytes.
        assertEquals(0L, ProfileFailoverPolicy.downlinkDelta(0L, 5000L))
        assertEquals(0L, ProfileFailoverPolicy.downlinkDelta(100L, 5000L))
    }

    @Test
    fun clampedResetFeedsThePolicyAsSilence() {
        val policy = ProfileFailoverPolicy(silentSamplesBeforeProbe = 2, failedProbesBeforeSwitch = 2)
        var previous = 5000L
        // Client restarted: reading drops, the clamped delta must count as a silent window.
        val current = 0L
        assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onTrafficSample(ProfileFailoverPolicy.downlinkDelta(current, previous)))
        previous = current
        assertEquals(ProfileFailoverPolicy.Decision.PROBE, policy.onTrafficSample(ProfileFailoverPolicy.downlinkDelta(current, previous)))
    }

    //endregion

    //region full-restart decision for CSQTT switches

    @Test
    fun switchInvolvingCsqttRequiresFullRestart() {
        assertTrue(ProfileFailoverPolicy.requiresFullRestart(EConfigType.CSQTT, EConfigType.VMESS))
        assertTrue(ProfileFailoverPolicy.requiresFullRestart(EConfigType.VMESS, EConfigType.CSQTT))
        assertTrue(ProfileFailoverPolicy.requiresFullRestart(EConfigType.CSQTT, EConfigType.CSQTT))
    }

    @Test
    fun switchBetweenRegularProfilesStaysInPlace() {
        assertFalse(ProfileFailoverPolicy.requiresFullRestart(EConfigType.VMESS, EConfigType.VLESS))
        assertFalse(ProfileFailoverPolicy.requiresFullRestart(EConfigType.TROJAN, EConfigType.SHADOWSOCKS))
    }

    @Test
    fun unknownTypesDoNotForceRestartUnlessCsqtt() {
        assertFalse(ProfileFailoverPolicy.requiresFullRestart(null, null))
        assertFalse(ProfileFailoverPolicy.requiresFullRestart(null, EConfigType.VMESS))
        assertTrue(ProfileFailoverPolicy.requiresFullRestart(null, EConfigType.CSQTT))
        assertTrue(ProfileFailoverPolicy.requiresFullRestart(EConfigType.CSQTT, null))
    }

    //endregion

    //region csqtt tunnel probe (client health stream)

    private fun csqttProbe(
        clientAlive: Boolean = true,
        workers: Int = 8,
        statsAgeMs: Long? = 500L,
        uptimeMs: Long = 30_000L,
        degraded: Boolean = false,
        downlinkDelta: Long = 0L,
        uplinkDelta: Long = 0L,
    ): Boolean? = ProfileFailoverPolicy.csqttTunnelProbe(
        clientAlive = clientAlive,
        workers = workers,
        statsAgeMs = statsAgeMs,
        uptimeMs = uptimeMs,
        degraded = degraded,
        downlinkDelta = downlinkDelta,
        uplinkDelta = uplinkDelta,
    )

    @Test
    fun tunnelWithWorkersAndFreshStatsIsHealthy() {
        assertEquals(true, csqttProbe())
    }

    @Test
    fun deadClientFailsTheProbe() {
        assertEquals(false, csqttProbe(clientAlive = false))
    }

    @Test
    fun transportTimeoutBurstFailsTheProbeUntilAWorkerConnects() {
        assertEquals(false, csqttProbe(degraded = true))
    }

    @Test
    fun stalledStatsFailTheProbe() {
        assertEquals(false, csqttProbe(statsAgeMs = ProfileFailoverPolicy.CSQTT_STALE_STATS_MS + 1))
        assertEquals(true, csqttProbe(statsAgeMs = ProfileFailoverPolicy.CSQTT_STALE_STATS_MS))
    }

    @Test
    fun missingFirstStatsIsInconclusiveOnlyDuringStartup() {
        assertNull(csqttProbe(statsAgeMs = null, uptimeMs = 1_000L))
        assertEquals(false, csqttProbe(statsAgeMs = null, uptimeMs = ProfileFailoverPolicy.CSQTT_STALE_STATS_MS + 1))
    }

    @Test
    fun clientStillConnectingIsInconclusive() {
        // No worker yet, no degradation: a captcha or handshake may still be running.
        assertNull(csqttProbe(workers = 0, uptimeMs = 10_000L))
    }

    @Test
    fun clientWithoutWorkersPastTheDeadlineFailsTheProbe() {
        assertEquals(false, csqttProbe(workers = 0, uptimeMs = ProfileFailoverPolicy.CSQTT_CONNECT_DEADLINE_MS + 1))
    }

    @Test
    fun uplinkSwallowedWithoutAnyDownlinkFailsTheProbe() {
        // The tunnel read our packets (SYN/retransmits) but returned nothing at all.
        assertEquals(
            false,
            csqttProbe(downlinkDelta = 0L, uplinkDelta = ProfileFailoverPolicy.UPLINK_WITHOUT_DOWNLINK_BYTES)
        )
        assertEquals(
            true,
            csqttProbe(downlinkDelta = 1L, uplinkDelta = ProfileFailoverPolicy.UPLINK_WITHOUT_DOWNLINK_BYTES * 4)
        )
        assertEquals(
            true,
            csqttProbe(downlinkDelta = 0L, uplinkDelta = ProfileFailoverPolicy.UPLINK_WITHOUT_DOWNLINK_BYTES - 1)
        )
    }

    @Test
    fun healthyTunnelNeverRotatesTheProfile() {
        // Mirrors the monitor loop: silence requests probes, a healthy verdict clears the
        // evidence, so a working but idle CSQTT tunnel is never switched away.
        val policy = ProfileFailoverPolicy(
            silentSamplesBeforeProbe = ProfileFailoverPolicy.DEFAULT_SILENT_SAMPLES_BEFORE_PROBE,
            failedProbesBeforeSwitch = ProfileFailoverPolicy.DEFAULT_FAILED_PROBES_BEFORE_SWITCH,
        )
        repeat(10) {
            while (policy.onTrafficSample(0L) != ProfileFailoverPolicy.Decision.PROBE) Unit
            assertEquals(ProfileFailoverPolicy.Decision.NONE, policy.onProbeResult(true))
        }
    }

    @Test
    fun degradedTunnelRotatesAfterTheConfiguredProbeFailures() {
        val policy = ProfileFailoverPolicy(
            silentSamplesBeforeProbe = ProfileFailoverPolicy.DEFAULT_SILENT_SAMPLES_BEFORE_PROBE,
            failedProbesBeforeSwitch = ProfileFailoverPolicy.DEFAULT_FAILED_PROBES_BEFORE_SWITCH,
        )
        var switches = 0
        repeat(ProfileFailoverPolicy.DEFAULT_FAILED_PROBES_BEFORE_SWITCH) {
            while (policy.onTrafficSample(0L) != ProfileFailoverPolicy.Decision.PROBE) Unit
            if (policy.onProbeResult(csqttProbe(degraded = true)!!) == ProfileFailoverPolicy.Decision.SWITCH) {
                switches++
            }
        }
        assertEquals(1, switches)
    }

    //endregion

    //region csqtt session abandonment (connect watchdog)

    private fun csqttAbandoned(
        terminalFailure: Boolean = false,
        everConnected: Boolean = false,
        workers: Int = 0,
        degraded: Boolean = false,
        uptimeMs: Long = 10_000L,
    ): Boolean = ProfileFailoverPolicy.csqttSessionAbandoned(
        terminalFailure = terminalFailure,
        everConnected = everConnected,
        workers = workers,
        degraded = degraded,
        uptimeMs = uptimeMs,
    )

    @Test
    fun clientThatWillNotBeRelaunchedAbandonsTheSessionAtOnce() {
        // A client that connected and then died for good leaves no tunnel and no retry.
        assertTrue(csqttAbandoned(terminalFailure = true))
        assertTrue(csqttAbandoned(terminalFailure = true, everConnected = true, workers = 8))
    }

    @Test
    fun clientStillConnectingIsNotAbandonedBeforeTheDeadline() {
        assertFalse(csqttAbandoned(uptimeMs = 10_000L))
        assertFalse(csqttAbandoned(uptimeMs = ProfileFailoverPolicy.CSQTT_CONNECT_DEADLINE_MS))
    }

    @Test
    fun clientWithoutWorkersPastTheDeadlineAbandonsTheSession() {
        assertTrue(csqttAbandoned(uptimeMs = ProfileFailoverPolicy.CSQTT_CONNECT_DEADLINE_MS + 1))
    }

    @Test
    fun connectedTunnelIsNeverAbandonedByAge() {
        // An established tunnel that lost every worker keeps the session: the failover probe,
        // not the connect watchdog, decides whether it still works.
        assertFalse(csqttAbandoned(everConnected = true, uptimeMs = ProfileFailoverPolicy.CSQTT_CONNECT_DEADLINE_MS * 10))
        assertFalse(csqttAbandoned(workers = 1, uptimeMs = ProfileFailoverPolicy.CSQTT_CONNECT_DEADLINE_MS * 10))
    }

    @Test
    fun transportTimeoutsPostponeTheDeadlineBecauseTheNetworkIsGone() {
        // Radios off or a dead upstream: the client retries and resumes on its own, so stopping
        // the session would lose a tunnel that is only waiting for connectivity.
        assertFalse(csqttAbandoned(degraded = true, uptimeMs = ProfileFailoverPolicy.CSQTT_CONNECT_DEADLINE_MS * 10))
    }

    //endregion
}
