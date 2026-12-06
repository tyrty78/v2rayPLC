package com.v2ray.ang.handler

import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class VpnHttpProxyTest {

    @Test
    fun xrayProfileNamesTheHttpInboundAddedNextToSocks() {
        // The Xray configuration keeps only a socks inbound unless the VPN appends an HTTP proxy.
        // With the setting on, CoreConfigManager declares the http inbound one port above it, so
        // that port is the one Android may advertise.
        assertEquals(10809, SettingsManager.vpnHttpProxyPort(EConfigType.VMESS, true, true, 10808))
    }

    @Test
    fun toggleOffAppendsNoProxy() {
        assertNull(SettingsManager.vpnHttpProxyPort(EConfigType.VMESS, false, true, 10808))
    }

    @Test
    fun csqttProfileAppendsNoProxy() {
        // A csqtt profile runs the Xray anchor on its own socks-only configuration
        // (CsqttAnchorConfig), so no HTTP inbound exists for the VPN to name.
        assertNull(SettingsManager.vpnHttpProxyPort(EConfigType.CSQTT, true, true, 10808))
    }

    @Test
    fun customProfileAppendsNoProxy() {
        // A custom profile brings its own inbounds; neither protocol nor port is ours to assume.
        assertNull(SettingsManager.vpnHttpProxyPort(EConfigType.CUSTOM, true, true, 10808))
    }

    @Test
    fun disabledLocalProxyAppendsNoProxy() {
        // CoreConfigManager drops every socks and http inbound when the local proxy is off, so the
        // port would be dead even when the setting is on.
        assertNull(SettingsManager.vpnHttpProxyPort(EConfigType.VMESS, true, false, 10808))
    }

    @Test
    fun socksPortWithoutRoomForTheHttpInboundAppendsNoProxy() {
        // socks + 1 is not a valid port above 65534; naming it would break the VPN setup.
        assertNull(SettingsManager.vpnHttpProxyPort(EConfigType.VMESS, true, true, 65535))
    }

    @Test
    fun noSelectedProfileStillNamesTheHttpInbound() {
        // Nothing is selected, so nothing listens there; the caller keeps the pre-existing shape of
        // the decision instead of special-casing a missing selection.
        assertEquals(10809, SettingsManager.vpnHttpProxyPort(null, true, true, 10808))
    }
}
