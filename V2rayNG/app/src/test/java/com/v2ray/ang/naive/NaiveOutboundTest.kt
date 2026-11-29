package com.v2ray.ang.naive

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.LogUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class NaiveOutboundTest {

    private fun profile() = ProfileItem.create(EConfigType.NAIVE).apply {
        server = "example.com"
        serverPort = "443"
        username = "u"
        password = "p"
        network = NaiveOptions.TRANSPORT_HTTPS
    }

    @BeforeEach
    fun clearStaging() {
        NaiveRuntime.reset()
    }

    @Test
    fun buildsLoopbackSocksOutboundAndStagesEndpoint() {
        val outbound = requireNotNull(NaiveOutbound.build(profile()))

        assertEquals("socks", outbound.protocol)
        assertEquals("127.0.0.1", outbound.settings?.address)
        val port = outbound.settings?.port as Int
        assertTrue(port in 1..65535)

        val staged = NaiveRuntime.snapshot()
        assertEquals(1, staged.size)
        assertEquals(port, staged[0].localPort)
        assertEquals("https://u:p@example.com:443", staged[0].proxyUrl)
    }

    @Test
    fun blankServerReturnsNullAndStagesNothing() {
        val outbound = NaiveOutbound.build(profile().apply { server = "" })

        assertNull(outbound)
        assertTrue(NaiveRuntime.snapshot().isEmpty())
    }

    companion object {
        @BeforeAll
        @JvmStatic
        fun silenceLogs() {
            LogUtil::class.java.getDeclaredField("cachedMinPriority").apply { isAccessible = true }.set(null, Int.MAX_VALUE)
        }
    }
}