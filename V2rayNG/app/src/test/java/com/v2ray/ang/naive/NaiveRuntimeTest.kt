package com.v2ray.ang.naive

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class NaiveRuntimeTest {

    @BeforeEach
    fun clear() {
        NaiveRuntime.reset()
    }

    @Test
    fun resetClearsStagedEndpoints() {
        NaiveRuntime.add(NaiveEndpoint(1080, "https://example.com:443"))
        assertEquals(1, NaiveRuntime.snapshot().size)

        NaiveRuntime.reset()
        assertEquals(0, NaiveRuntime.snapshot().size)
    }

    @Test
    fun snapshotIsAnIndependentCopy() {
        NaiveRuntime.add(NaiveEndpoint(1080, "https://example.com:443"))
        val snapshot = NaiveRuntime.snapshot()

        NaiveRuntime.add(NaiveEndpoint(1081, "https://other.com:443"))

        assertEquals(1, snapshot.size)
        assertEquals(2, NaiveRuntime.snapshot().size)
    }
}