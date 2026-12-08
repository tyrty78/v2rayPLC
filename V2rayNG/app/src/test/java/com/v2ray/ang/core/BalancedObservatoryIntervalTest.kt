package com.v2ray.ang.core

import com.v2ray.ang.AppConfig
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The multi-room balancer re-probes its rooms on the room-join scale instead of the policy-group
 * interval: the core starts before the olcrtc listeners exist, so the first probe fails for every
 * room and Xray keeps a room out of the rotation until the next tick.
 * See docs/olcrtc/DESIGN.md §10.
 */
class BalancedObservatoryIntervalTest {

    private fun seconds(duration: String): Long {
        val value = duration.dropLast(1).toLong()
        return when (duration.last()) {
            's' -> value
            'm' -> value * 60
            'h' -> value * 3600
            else -> error("unsupported unit in $duration")
        }
    }

    @Test
    fun multiRoomProbeIntervalIsAValidXrayDuration() {
        // An unparseable value makes Xray reject the whole config, so the unit is part of the contract.
        assertTrue(
            AppConfig.OBSERVATORY_DURATION_PATTERN.matches(
                CoreConfigManager.BALANCED_OBSERVATORY_PROBE_INTERVAL
            )
        )
    }

    @Test
    fun multiRoomProbeIntervalIsShorterThanThePolicyGroupDefault() {
        // Regression: with the 3 minute default a room that joined seconds after the core stayed
        // out of the rotation for minutes, so one room carried all traffic.
        assertTrue(
            seconds(CoreConfigManager.BALANCED_OBSERVATORY_PROBE_INTERVAL) <
                seconds(AppConfig.OBSERVATORY_LEAST_PING_INTERVAL)
        )
    }
}
