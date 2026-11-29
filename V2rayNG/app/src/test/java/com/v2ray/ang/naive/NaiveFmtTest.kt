package com.v2ray.ang.naive

import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.LogUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

class NaiveFmtTest {

    @Test
    fun parsesHttpsLink() {
        val profile = requireNotNull(NaiveFmt.parse("naive+https://user:pass@example.com:443#remark"))

        assertEquals(EConfigType.NAIVE, profile.configType)
        assertEquals("example.com", profile.server)
        assertEquals("443", profile.serverPort)
        assertEquals("user", profile.username)
        assertEquals("pass", profile.password)
        assertEquals("remark", profile.remarks)
        assertEquals(NaiveOptions.TRANSPORT_HTTPS, profile.network)
    }

    @Test
    fun parsesQuicLink() {
        val profile = requireNotNull(NaiveFmt.parse("naive+quic://user:pass@example.com:8443"))

        assertEquals(NaiveOptions.TRANSPORT_QUIC, profile.network)
        assertEquals("8443", profile.serverPort)
    }

    @Test
    fun missingPortDefaultsTo443() {
        val profile = requireNotNull(NaiveFmt.parse("naive+https://user:pass@example.com"))

        assertEquals("443", profile.serverPort)
    }

    @Test
    fun linkWithoutCredentialsHasNoUsername() {
        val profile = requireNotNull(NaiveFmt.parse("naive+https://example.com:443"))

        assertNull(profile.username)
    }

    @Test
    fun emptyHostIsRejected() {
        assertNull(NaiveFmt.parse("naive+https://:443"))
    }

    @Test
    fun httpsRoundTripPreservesFields() {
        val profile = requireNotNull(NaiveFmt.parse("naive+https://user:pass@example.com:443#remark"))
        val reparsed = requireNotNull(NaiveFmt.parse(NaiveFmt.toUri(profile)))

        assertEquals(profile.server, reparsed.server)
        assertEquals(profile.serverPort, reparsed.serverPort)
        assertEquals(profile.username, reparsed.username)
        assertEquals(profile.password, reparsed.password)
        assertEquals(profile.network, reparsed.network)
        assertEquals(profile.remarks, reparsed.remarks)
    }

    @Test
    fun quicRoundTripPreservesTransport() {
        val profile = requireNotNull(NaiveFmt.parse("naive+quic://u:p@example.com:443"))
        val reparsed = requireNotNull(NaiveFmt.parse(NaiveFmt.toUri(profile)))

        assertEquals(NaiveOptions.TRANSPORT_QUIC, reparsed.network)
    }

    @Test
    fun specialCharactersInCredentialsRoundTrip() {
        val profile = requireNotNull(NaiveFmt.parse("naive+https://example.com:443")).apply {
            username = "u@a"
            password = "p:w"
        }
        val reparsed = requireNotNull(NaiveFmt.parse(NaiveFmt.toUri(profile)))

        assertEquals("u@a", reparsed.username)
        assertEquals("p:w", reparsed.password)
    }

    @Test
    fun toUriSelectsSchemeFromTransport() {
        val profile = requireNotNull(NaiveFmt.parse("naive+quic://u:p@example.com:443"))

        assertTrue(NaiveFmt.toUri(profile).startsWith("naive+quic://"))
    }

    companion object {
        /** Decode/encode error branches log through LogUtil; silence so no Android call runs. */
        @BeforeAll
        @JvmStatic
        fun silenceLogs() {
            LogUtil::class.java.getDeclaredField("cachedMinPriority").apply { isAccessible = true }.set(null, Int.MAX_VALUE)
        }
    }
}