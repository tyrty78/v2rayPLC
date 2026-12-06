package com.v2ray.ang.handler

import com.v2ray.ang.dto.UrlFetchProxy
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UrlFetchProxyTest {

    @Test
    fun csqttProfileFetchesDirectly() {
        // A csqtt profile owns the TUN device and exposes no local proxy hop: its anchor core
        // only has a freedom outbound. Sending the fetch to a local proxy port made it fail
        // with ECONNREFUSED (observed on a device), so the request must go direct.
        assertEquals(
            UrlFetchProxy.DIRECT,
            SettingsManager.urlFetchProxy(EConfigType.CSQTT, true, false, 10808, 10808)
        )
    }

    @Test
    fun xrayProfileSpeaksSocksToTheOnlyInboundItDeclares() {
        // The Xray configuration has no HTTP inbound at all (CoreConfigManager.configureInbounds),
        // so an HTTP proxy dial to the socks port always failed and the fetch fell back to direct.
        val proxy = SettingsManager.urlFetchProxy(EConfigType.VMESS, true, false, 10808, 10808)

        assertEquals(10808, proxy.port)
        assertEquals(UrlFetchProxy.Protocol.SOCKS, proxy.protocol)
        assertFalse(proxy.isDirect)
        assertFalse(proxy.usesHttpInbound)
    }

    @Test
    fun xrayProfileWithSocksCredentialsFetchesDirectly() {
        // SOCKS5 credentials are not available per client from java.net, so an authenticated
        // socks inbound cannot be used for an app fetch.
        assertEquals(
            UrlFetchProxy.DIRECT,
            SettingsManager.urlFetchProxy(EConfigType.VMESS, true, true, 10808, 10808)
        )
    }

    @Test
    fun customProfileKeepsTheHttpAssumption() {
        // A custom profile brings its own JSON; its inbound protocol is unknown to the app, so the
        // HTTP assumption this path always made is kept rather than silently changed.
        val proxy = SettingsManager.urlFetchProxy(EConfigType.CUSTOM, true, false, 10808, 10808)

        assertEquals(10808, proxy.port)
        assertEquals(UrlFetchProxy.Protocol.HTTP, proxy.protocol)
    }

    @Test
    fun nonXrayCoreKeepsUsingItsHttpInbound() {
        // The non-Xray core adds an HTTP inbound one port above the socks one.
        val proxy = SettingsManager.urlFetchProxy(EConfigType.VMESS, false, false, 10808, 10809)

        assertEquals(10809, proxy.port)
        assertEquals(UrlFetchProxy.Protocol.HTTP, proxy.protocol)
        assertTrue(proxy.usesHttpInbound)
    }

    @Test
    fun noSelectedProfileStillDialsTheSocksInbound() {
        // Nothing is selected: the connection is refused and the caller falls back to a direct
        // fetch, which is the pre-existing behaviour for this case.
        val proxy = SettingsManager.urlFetchProxy(null, true, false, 10808, 10808)

        assertEquals(10808, proxy.port)
        assertEquals(UrlFetchProxy.Protocol.SOCKS, proxy.protocol)
    }
}
