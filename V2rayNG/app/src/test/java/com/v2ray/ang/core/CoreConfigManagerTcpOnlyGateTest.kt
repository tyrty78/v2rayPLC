package com.v2ray.ang.core

import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The TCP-only hop gate extended by the olcrtc-proxy seam: both NAIVE and OLCRTC need the
 * naive-style UDP/DNS workaround; TrustTunnel tunnels UDP itself and must stay excluded.
 */
class CoreConfigManagerTcpOnlyGateTest {

    @Test
    fun naiveAndOlcrtcAreTcpOnlyHops() {
        assertTrue(CoreConfigManager.isTcpOnlyProxyType(EConfigType.NAIVE))
        assertTrue(CoreConfigManager.isTcpOnlyProxyType(EConfigType.OLCRTC))
    }

    @Test
    fun otherTypesAreNotTcpOnlyHops() {
        assertFalse(CoreConfigManager.isTcpOnlyProxyType(EConfigType.TRUSTTUNNEL))
        assertFalse(CoreConfigManager.isTcpOnlyProxyType(EConfigType.VLESS))
        assertFalse(CoreConfigManager.isTcpOnlyProxyType(EConfigType.VMESS))
        assertFalse(CoreConfigManager.isTcpOnlyProxyType(EConfigType.HYSTERIA2))
        assertFalse(CoreConfigManager.isTcpOnlyProxyType(EConfigType.WIREGUARD))
    }
}