package com.v2ray.ang.openflux

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OfLivePortTest {

    @Test
    fun encodeDecodeRoundTripsThePort() {
        val json = OfLivePort.encode(
            listOf(
                OfEndpoint(localPort = 41234, transport = "telemost", url = "https://telemost.yandex.ru/j/1"),
                OfEndpoint(localPort = 43210, transport = "direct", url = "78.24.222.146:8443"),
            )
        )
        assertEquals(41234, OfLivePort.decode(json, "telemost", "https://telemost.yandex.ru/j/1"))
        assertEquals(43210, OfLivePort.decode(json, "direct", "78.24.222.146:8443"))
    }

    @Test
    fun decodeIgnoresAnotherCarrier() {
        val json = OfLivePort.encode(
            listOf(OfEndpoint(localPort = 41234, transport = "telemost", url = "https://telemost.yandex.ru/j/1"))
        )
        assertNull(OfLivePort.decode(json, "direct", "78.24.222.146:8443"))
        assertNull(OfLivePort.decode(json, "telemost", "https://telemost.yandex.ru/j/2"))
    }

    @Test
    fun decodeToleratesAMissingOrBrokenRecord() {
        assertNull(OfLivePort.decode("", "telemost", "url"))
        assertNull(OfLivePort.decode("not json", "telemost", "url"))
        assertNull(OfLivePort.decode("[]", "telemost", "url"))
    }

    @Test
    fun theRecordNeverCarriesTheSessionSecret() {
        val json = OfLivePort.encode(
            listOf(
                OfEndpoint(
                    localPort = 41234,
                    transport = "direct",
                    url = "78.24.222.146:8443",
                    key = "0au6J23vBHWtAlmGZgVoR1wpN8OYK5XrxSnIfdhMEDkLqUcQ",
                )
            )
        )
        assertEquals(false, json.contains("0au6J23vBHWtAlmGZgVoR1wpN8OYK5XrxSnIfdhMEDkLqUcQ"))
    }
}
