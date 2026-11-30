package com.v2ray.ang.core

import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The start address gate extended by the olcrtc-proxy seam: an OLCRTC profile has no
 * connectable server address (its server field is a carrier room host or a bare room id,
 * e.g. a wbstream UUID), so it must bypass the URL/IP validation that otherwise rejects it
 * with "Invalid server configuration". Structured protocols still require a connectable
 * address; complex types never did.
 */
class LauncherManagerServerGateTest {

    @Test
    fun olcrtcBypassesTheAddressGate() {
        assertFalse(LauncherManager.requiresConnectableServer(EConfigType.OLCRTC))
    }

    @Test
    fun structuredProtocolsRequireAConnectableAddress() {
        assertTrue(LauncherManager.requiresConnectableServer(EConfigType.VLESS))
        assertTrue(LauncherManager.requiresConnectableServer(EConfigType.VMESS))
        assertTrue(LauncherManager.requiresConnectableServer(EConfigType.TROJAN))
        assertTrue(LauncherManager.requiresConnectableServer(EConfigType.SHADOWSOCKS))
        assertTrue(LauncherManager.requiresConnectableServer(EConfigType.NAIVE))
        assertTrue(LauncherManager.requiresConnectableServer(EConfigType.TRUSTTUNNEL))
    }

    @Test
    fun complexTypesNeverRequireAnAddress() {
        assertFalse(LauncherManager.requiresConnectableServer(EConfigType.CUSTOM))
        assertFalse(LauncherManager.requiresConnectableServer(EConfigType.CUSTOM_OUTBOUND))
        assertFalse(LauncherManager.requiresConnectableServer(EConfigType.POLICYGROUP))
        assertFalse(LauncherManager.requiresConnectableServer(EConfigType.PROXYCHAIN))
    }
}