package com.v2ray.ang.olcrtc

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class OlcRuntimeTest {

    private fun template() = OlcEndpoint(
        localPort = 0,
        auth = "jitsi",
        transport = "datachannel",
        room = "https://meet.example.org/room",
        key = "d823fa01cb3e0609b67322f7cf984c4ee2e4ce2e294936fc24ef38c9e59f4799",
    )

    @BeforeEach
    fun clear() {
        OlcRuntime.reset()
    }

    @Test
    fun registerAssignsFreshPortPerEndpointNoConsolidation() {
        val p1 = OlcRuntime.register(template())
        val p2 = OlcRuntime.register(template())

        // One process per endpoint: identical rooms are NOT consolidated.
        assertNotEquals(p1, p2)
        assertEquals(2, OlcRuntime.snapshot().size)
    }

    @Test
    fun registerStagesEndpointWithAssignedPort() {
        val port = OlcRuntime.register(template())
        assertTrue(port in 1..65535)
        val staged = OlcRuntime.snapshot()
        assertEquals(1, staged.size)
        assertEquals(port, staged[0].localPort)
        assertEquals("https://meet.example.org/room", staged[0].room)
    }

    @Test
    fun captureIsolatesFromGlobalScope() {
        OlcRuntime.add(template().copy(localPort = 1080))

        val (result, captured) = OlcRuntime.capture {
            OlcRuntime.register(template())
            "ok"
        }

        assertEquals("ok", result)
        assertEquals(1, captured.size)
        assertNotEquals(1080, captured[0].localPort)

        val global = OlcRuntime.snapshot()
        assertEquals(1, global.size)
        assertEquals(1080, global[0].localPort)
    }

    @Test
    fun resetClearsGlobalScope() {
        OlcRuntime.register(template())
        OlcRuntime.reset()
        assertTrue(OlcRuntime.snapshot().isEmpty())
    }
}