package com.v2ray.ang.openflux

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OfOptionsTest {

    private fun profile() = ProfileItem.create(EConfigType.OPENFLUX).apply {
        ofTransport = "telemost"
        ofUrl = "https://telemost.yandex.ru/j/67532473968840"
    }

    @Test
    fun carrierTransportDefaultsWhenUnsetOrUnknown() {
        assertEquals(OfOptions.DEFAULT_TRANSPORT, OfOptions.transport(profile().apply { ofTransport = null }))
        assertEquals(OfOptions.DEFAULT_TRANSPORT, OfOptions.transport(profile().apply { ofTransport = "nope" }))
        assertEquals("mailru", OfOptions.transport(profile().apply { ofTransport = "mailru" }))
    }

    @Test
    fun argsForACarrierPassUrlAndTheLocalListener() {
        val endpoint = OfOptions.endpoint(profile(), localPort = 23456)
        val args = OfOptions.args(endpoint, keyFile = null, cookieStore = "/data/cookies.json")

        assertTrue(args.contains("--role=client"))
        assertTrue(args.contains("--inbound=socks5"))
        assertTrue(args.contains("--socks5=127.0.0.1:23456"))
        assertTrue(args.contains("--transport=telemost"))
        assertTrue(args.contains("--url=https://telemost.yandex.ru/j/67532473968840"))
        assertTrue(args.contains("--cookie-store=/data/cookies.json"))
        // No secret file means no encryption flag: the exit decides, and both peers must match.
        assertTrue(args.none { it.startsWith("--encryption-key-file") })
        assertTrue(args.none { it.startsWith("--transports") })
    }

    @Test
    fun argsForTheDirectCarrierUseASessionAndTheDialAddress() {
        val direct = profile().apply {
            ofTransport = "direct"
            ofUrl = "78.24.222.146:8443"
            ofKey = "secret-key"
        }
        val endpoint = OfOptions.endpoint(direct, localPort = 23457)
        val args = OfOptions.args(endpoint, keyFile = "/data/of.key", cookieStore = "/data/c.json")

        assertTrue(args.contains("--transports=direct:100"))
        assertTrue(args.contains("--direct-dial=78.24.222.146:8443"))
        assertTrue(args.contains("--encryption-key-file=/data/of.key"))
        assertTrue(args.none { it == "--transport=direct" })
        assertTrue(args.none { it.startsWith("--url=") })
    }

    @Test
    fun keyIsOmittedWhenBlank() {
        assertNull(OfOptions.key(profile().apply { ofKey = "   " }))
        assertEquals("k", OfOptions.key(profile().apply { ofKey = "k" }))
    }

    @Test
    fun displayServerReadsTheCarrierHost() {
        assertEquals("telemost.yandex.ru", OfOptions.displayServer("telemost", "https://telemost.yandex.ru/j/1"))
        assertEquals("78.24.222.146", OfOptions.displayServer("direct", "78.24.222.146:8443"))
        assertEquals("cups.online", OfOptions.displayServer("cupsonline", "WyJhIl0"))
        // No URL: the carrier name is the caption.
        assertEquals("boards", OfOptions.displayServer("boards", ""))
    }
}
