package com.v2ray.ang.trusttunnel

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.LogUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class TtOutboundTest {

    private fun profile() = ProfileItem.create(EConfigType.TRUSTTUNNEL).apply {
        ttHostname = "vpn.example.com"
        ttAddresses = "1.2.3.4:443"
        username = "u"
        password = "p"
    }

    @BeforeEach
    fun clearStaging() {
        TtRuntime.reset()
    }

    @Test
    fun buildsLoopbackSocksOutboundAndStagesEndpoint() {
        val outbound = requireNotNull(TtOutbound.build(profile()))

        assertEquals("socks", outbound.protocol)
        assertEquals("127.0.0.1", outbound.settings?.address)
        val port = outbound.settings?.port as Int
        assertTrue(port in 1..65535)

        val staged = TtRuntime.snapshot()
        assertEquals(1, staged.size)
        assertEquals(port, staged[0].localPort)
        assertEquals("vpn.example.com", staged[0].hostname)
        assertEquals(listOf("1.2.3.4:443"), staged[0].addresses)
        assertEquals("u", staged[0].username)
    }

    @Test
    fun blankEndpointReturnsNullAndStagesNothing() {
        val outbound = TtOutbound.build(profile().apply {
            ttHostname = ""
            ttAddresses = ""
            server = ""
        })

        assertNull(outbound)
        assertTrue(TtRuntime.snapshot().isEmpty())
    }

    @Test
    fun fallsBackToServerAddressWhenListEmpty() {
        val outbound = requireNotNull(TtOutbound.build(profile().apply {
            ttAddresses = ""
            server = "5.6.7.8"
            serverPort = "8443"
        }))
        val port = outbound.settings?.port as Int
        assertEquals(listOf("5.6.7.8:8443"), TtRuntime.snapshot().first { it.localPort == port }.addresses)
    }

    companion object {
        @BeforeAll
        @JvmStatic
        fun silenceLogs() {
            LogUtil::class.java.getDeclaredField("cachedMinPriority").apply { isAccessible = true }.set(null, Int.MAX_VALUE)
        }
    }
}