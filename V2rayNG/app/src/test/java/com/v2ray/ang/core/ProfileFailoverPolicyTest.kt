package com.v2ray.ang.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
}
