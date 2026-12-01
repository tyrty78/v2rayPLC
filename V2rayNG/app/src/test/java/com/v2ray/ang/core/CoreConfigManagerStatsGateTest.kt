package com.v2ray.ang.core

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Traffic counters feed both the speed notification and the VPN profile-failover monitor,
 * so the runtime config must keep its stats sections when either feature is enabled.
 */
class CoreConfigManagerStatsGateTest {

    @Test
    fun statsKeptWhenSpeedDisplayEnabled() {
        assertTrue(CoreConfigManager.statsRequiredFor(speedEnabled = true, autoSwitchEnabled = false))
    }

    @Test
    fun statsKeptWhenAutoSwitchEnabled() {
        assertTrue(CoreConfigManager.statsRequiredFor(speedEnabled = false, autoSwitchEnabled = true))
    }

    @Test
    fun statsKeptWhenBothEnabled() {
        assertTrue(CoreConfigManager.statsRequiredFor(speedEnabled = true, autoSwitchEnabled = true))
    }

    @Test
    fun statsRemovedWhenBothDisabled() {
        assertFalse(CoreConfigManager.statsRequiredFor(speedEnabled = false, autoSwitchEnabled = false))
    }
}
