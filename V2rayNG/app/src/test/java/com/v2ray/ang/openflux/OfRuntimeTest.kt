package com.v2ray.ang.openflux

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class OfRuntimeTest {

    private fun template() = OfEndpoint(
        localPort = 0,
        transport = "telemost",
        url = "https://telemost.yandex.ru/j/67532473968840",
    )

    @BeforeEach
    fun clear() {
        OfRuntime.reset()
    }

    @Test
    fun registerAssignsFreshPortPerEndpoint() {
        val p1 = OfRuntime.register(template())
        val p2 = OfRuntime.register(template())

        assertNotEquals(p1, p2)
        assertEquals(2, OfRuntime.snapshot().size)
    }

    @Test
    fun registerStagesEndpointWithAssignedPort() {
        val port = OfRuntime.register(template())
        assertTrue(port in 1..65535)
        val staged = OfRuntime.snapshot()
        assertEquals(1, staged.size)
        assertEquals(port, staged[0].localPort)
        assertEquals("telemost", staged[0].transport)
        assertEquals("https://telemost.yandex.ru/j/67532473968840", staged[0].url)
    }

    @Test
    fun resetClearsTheStage() {
        OfRuntime.register(template())
        OfRuntime.reset()
        assertTrue(OfRuntime.snapshot().isEmpty())
    }

    @Test
    fun captureIsolatesItsOwnStage() {
        OfRuntime.register(template())
        val globalPort = OfRuntime.snapshot().single().localPort

        val (result, captured) = OfRuntime.capture {
            OfRuntime.register(template().copy(url = "https://telemost.yandex.ru/j/other"))
            "built"
        }

        assertEquals("built", result)
        assertEquals(1, captured.size)
        assertNotEquals(globalPort, captured.single().localPort)
        // The global staging still holds exactly the one endpoint registered outside capture.
        assertEquals(globalPort, OfRuntime.snapshot().single().localPort)
    }

    @Test
    fun captureReusesTheLiveListenerForTheSameCarrier() {
        // An OpenFlux exit serves one client at a time, so the latency-test build must point at
        // the running listener instead of asking for a second process behind a fresh port.
        val livePort = OfRuntime.register(template())

        val (_, captured) = OfRuntime.capture {
            OfRuntime.register(template())
        }

        assertEquals(livePort, captured.single().localPort)
    }

    @Test
    fun captureAllocatesItsOwnPortForADifferentCarrier() {
        val livePort = OfRuntime.register(template())

        val (_, captured) = OfRuntime.capture {
            OfRuntime.register(template().copy(url = "https://telemost.yandex.ru/j/other"))
        }

        assertNotEquals(livePort, captured.single().localPort)
    }

    @Test
    fun captureFallsBackToTheCrossProcessResolver() {
        // The VPN service runs in another process; its published listener is the only way the
        // latency-test build can point at a listener that is already up.
        val published = 45123
        OfRuntime.livePortResolver = { endpoint ->
            published.takeIf { endpoint.transport == "telemost" }
        }
        try {
            val (_, captured) = OfRuntime.capture {
                OfRuntime.register(template())
            }
            assertEquals(published, captured.single().localPort)
        } finally {
            OfRuntime.livePortResolver = null
        }
    }

    @Test
    fun theResolverIsIgnoredForTheRuntimeStaging() {
        OfRuntime.livePortResolver = { 45123 }
        try {
            val port = OfRuntime.register(template())
            assertNotEquals(45123, port)
        } finally {
            OfRuntime.livePortResolver = null
        }
    }
}
