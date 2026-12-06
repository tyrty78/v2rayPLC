package com.v2ray.ang.handler

import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UrlFetchProxyPortTest {

    @Test
    fun csqttProfileFetchesDirectly() {
        // A csqtt profile owns the TUN device and exposes no local proxy hop: its anchor core
        // only has a freedom outbound. Sending the fetch to the local proxy port made it fail
        // with ECONNREFUSED (observed on a device), so the request must go direct.
        assertEquals(0, SettingsManager.urlFetchProxyPort(EConfigType.CSQTT, 10808))
    }

    @Test
    fun otherProfileTypesKeepTheLocalProxyPort() {
        assertEquals(10808, SettingsManager.urlFetchProxyPort(EConfigType.VMESS, 10808))
        assertEquals(10809, SettingsManager.urlFetchProxyPort(EConfigType.VLESS, 10809))
        assertEquals(10808, SettingsManager.urlFetchProxyPort(EConfigType.CUSTOM, 10808))
    }

    @Test
    fun noSelectedProfileKeepsTheLocalProxyPort() {
        // Nothing is selected: the attempt fails fast and the caller falls back to a direct
        // fetch, which is the pre-existing behaviour for this case.
        assertEquals(10808, SettingsManager.urlFetchProxyPort(null, 10808))
    }
}
