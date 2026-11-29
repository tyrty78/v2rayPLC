package com.v2ray.ang.naive

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class NaiveRuntimeStageTest {

    @BeforeEach
    fun clear() {
        NaiveRuntime.reset()
    }

    @Test
    fun registerConsolidatesIdenticalUpstreams() {
        val template = NaiveEndpoint(0, "https://u:p@example.com:443")
        val p1 = NaiveRuntime.register(template)
        val p2 = NaiveRuntime.register(template.copy(localPort = 0))

        assertEquals(p1, p2)
        assertEquals(1, NaiveRuntime.snapshot().size)
    }

    @Test
    fun registerSeparatesDifferentUpstreams() {
        val p1 = NaiveRuntime.register(NaiveEndpoint(0, "https://a.example.com:443"))
        val p2 = NaiveRuntime.register(NaiveEndpoint(0, "https://b.example.com:443"))

        assertNotEquals(p1, p2)
        assertEquals(2, NaiveRuntime.snapshot().size)
    }

    @Test
    fun registerSeparatesDifferentGlobalOptions() {
        val p1 = NaiveRuntime.register(NaiveEndpoint(0, "https://a:443", insecureConcurrency = 2))
        val p2 = NaiveRuntime.register(NaiveEndpoint(0, "https://a:443", insecureConcurrency = 3))

        assertNotEquals(p1, p2)
    }

    @Test
    fun captureIsolatesFromGlobalScope() {
        NaiveRuntime.add(NaiveEndpoint(1080, "https://runtime:443"))

        val (result, captured) = NaiveRuntime.capture {
            NaiveRuntime.register(NaiveEndpoint(0, "https://test:443"))
            "ok"
        }

        assertEquals("ok", result)
        assertEquals(1, captured.size)
        assertEquals("https://test:443", captured[0].proxyUrl)

        val global = NaiveRuntime.snapshot()
        assertEquals(1, global.size)
        assertEquals("https://runtime:443", global[0].proxyUrl)
    }
}