package com.v2ray.ang.openflux

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.LogUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class OfOutboundTest {

    private fun profile() = ProfileItem.create(EConfigType.OPENFLUX).apply {
        ofTransport = "telemost"
        ofUrl = "https://telemost.yandex.ru/j/67532473968840"
    }

    @BeforeEach
    fun clearStaging() {
        OfRuntime.reset()
    }

    @Test
    fun buildsLoopbackSocksOutboundAndStagesEndpoint() {
        val outbound = requireNotNull(OfOutbound.build(profile()))

        assertEquals("socks", outbound.protocol)
        assertEquals("127.0.0.1", outbound.settings?.address)
        val port = outbound.settings?.port as Int
        assertTrue(port in 1..65535)

        val staged = OfRuntime.snapshot()
        assertEquals(1, staged.size)
        assertEquals(port, staged[0].localPort)
        assertEquals("telemost", staged[0].transport)
        assertEquals("https://telemost.yandex.ru/j/67532473968840", staged[0].url)
    }

    @Test
    fun missingCarrierUrlReturnsNullAndStagesNothing() {
        assertNull(OfOutbound.build(profile().apply { ofUrl = null }))
        assertNull(OfOutbound.build(profile().apply { ofUrl = "   " }))
        assertTrue(OfRuntime.snapshot().isEmpty())
    }

    @Test
    fun keyIsStagedForTheProcess() {
        val outbound = requireNotNull(OfOutbound.build(profile().apply { ofKey = "secret" }))
        val port = outbound.settings?.port as Int
        assertEquals("secret", OfRuntime.snapshot().first { it.localPort == port }.key)
    }

    companion object {
        @BeforeAll
        @JvmStatic
        fun silenceLogs() {
            LogUtil::class.java.getDeclaredField("cachedMinPriority").apply { isAccessible = true }.set(null, Int.MAX_VALUE)
        }
    }
}
