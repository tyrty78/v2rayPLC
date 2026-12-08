package com.v2ray.ang.olcrtc

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.LogUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class OlcOutboundTest {

    private fun profile() = ProfileItem.create(EConfigType.OLCRTC).apply {
        olcAuth = "jitsi"
        olcTransport = "datachannel"
        olcRoom = "https://meet.example.org/room"
        olcKey = "d823fa01cb3e0609b67322f7cf984c4ee2e4ce2e294936fc24ef38c9e59f4799"
    }

    @BeforeEach
    fun clearStaging() {
        OlcRuntime.reset()
    }

    @Test
    fun buildsLoopbackSocksOutboundAndStagesEndpoint() {
        val outbound = requireNotNull(OlcOutbound.build(profile()))

        assertEquals("socks", outbound.protocol)
        assertEquals("127.0.0.1", outbound.settings?.address)
        val port = outbound.settings?.port as Int
        assertTrue(port in 1..65535)

        val staged = OlcRuntime.snapshot()
        assertEquals(1, staged.size)
        assertEquals(port, staged[0].localPort)
        assertEquals("https://meet.example.org/room", staged[0].room)
        assertEquals("jitsi", staged[0].auth)
        assertEquals("datachannel", staged[0].transport)
    }

    @Test
    fun missingRoomOrKeyReturnsNullAndStagesNothing() {
        assertNull(OlcOutbound.build(profile().apply { olcRoom = "" }))
        assertNull(OlcOutbound.build(profile().apply { olcKey = null }))
        assertTrue(OlcRuntime.snapshot().isEmpty())
    }

    @Test
    fun aRoomListStagesOnlyItsFirstRoomForOneOutbound() {
        // Several rooms are expanded by CoreConfigContextBuilder into one entry per room; a
        // single builder call (group member, chain hop) takes the first room only.
        val outbound = requireNotNull(OlcOutbound.build(profile().apply { olcRoom = "111, 222" }))

        val staged = OlcRuntime.snapshot()
        assertEquals(1, staged.size)
        assertEquals("111", staged[0].room)
        assertEquals(outbound.settings?.port, staged[0].localPort)
    }

    @Test
    fun transportDefaultsApplyWhenUnset() {
        val outbound = requireNotNull(OlcOutbound.build(profile().apply { olcTransport = null }))
        val port = outbound.settings?.port as Int
        assertEquals(OlcOptions.DEFAULT_TRANSPORT, OlcRuntime.snapshot().first { it.localPort == port }.transport)
    }

    companion object {
        @BeforeAll
        @JvmStatic
        fun silenceLogs() {
            LogUtil::class.java.getDeclaredField("cachedMinPriority").apply { isAccessible = true }.set(null, Int.MAX_VALUE)
        }
    }
}