package com.v2ray.ang.trusttunnel

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class TtRuntimeTest {

    private fun template() = TtEndpoint(
        localPort = 0,
        hostname = "vpn.example.com",
        addresses = listOf("1.2.3.4:443"),
        username = "u",
        password = "p",
    )

    @BeforeEach
    fun clear() {
        TtRuntime.reset()
    }

    @Test
    fun registerAssignsFreshPortPerEndpointNoConsolidation() {
        val p1 = TtRuntime.register(template())
        val p2 = TtRuntime.register(template())

        // Unlike naive, identical upstreams are NOT consolidated: one process per endpoint.
        assertNotEquals(p1, p2)
        assertEquals(2, TtRuntime.snapshot().size)
    }

    @Test
    fun registerStagesEndpointWithAssignedPort() {
        val port = TtRuntime.register(template())
        assertTrue(port in 1..65535)
        val staged = TtRuntime.snapshot()
        assertEquals(1, staged.size)
        assertEquals(port, staged[0].localPort)
        assertEquals("vpn.example.com", staged[0].hostname)
    }

    @Test
    fun captureIsolatesFromGlobalScope() {
        TtRuntime.add(template().copy(localPort = 1080))

        val (result, captured) = TtRuntime.capture {
            TtRuntime.register(template())
            "ok"
        }

        assertEquals("ok", result)
        assertEquals(1, captured.size)
        assertNotEquals(1080, captured[0].localPort)

        val global = TtRuntime.snapshot()
        assertEquals(1, global.size)
        assertEquals(1080, global[0].localPort)
    }

    @Test
    fun resetClearsGlobalScope() {
        TtRuntime.register(template())
        TtRuntime.reset()
        assertTrue(TtRuntime.snapshot().isEmpty())
    }
}