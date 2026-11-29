package com.v2ray.ang.naive

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.LogUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

class NaiveOptionsTest {

    private fun profile(
        server: String? = "example.com",
        port: String? = "443",
        user: String? = "u",
        pass: String? = "p",
        transport: String? = NaiveOptions.TRANSPORT_HTTPS,
    ) = ProfileItem.create(EConfigType.NAIVE).apply {
        this.server = server
        this.serverPort = port
        this.username = user
        this.password = pass
        this.network = transport
    }

    @Test
    fun buildsHttpsProxyUrl() {
        assertEquals("https://u:p@example.com:443", NaiveOptions.proxyUrl(profile()))
    }

    @Test
    fun buildsQuicProxyUrl() {
        assertEquals(
            "quic://u:p@example.com:443",
            NaiveOptions.proxyUrl(profile(transport = NaiveOptions.TRANSPORT_QUIC))
        )
    }

    @Test
    fun omitsAuthWhenNoUsername() {
        assertEquals("https://example.com:443", NaiveOptions.proxyUrl(profile(user = null, pass = null)))
    }

    @Test
    fun defaultsPortTo443() {
        assertEquals("https://u:p@example.com:443", NaiveOptions.proxyUrl(profile(port = null)))
    }

    @Test
    fun percentEncodesCredentials() {
        assertEquals(
            "https://u%40a:p%3Aw@example.com:443",
            NaiveOptions.proxyUrl(profile(user = "u@a", pass = "p:w"))
        )
    }

    @Test
    fun endpointMapsReusedFields() {
        val profile = profile().apply {
            headers = "X-Token: abc"
            host = "MAP example.com 1.2.3.4"
            mode = "2"
        }
        val endpoint = NaiveOptions.endpoint(profile, 1080)

        assertEquals(1080, endpoint.localPort)
        assertEquals("https://u:p@example.com:443", endpoint.proxyUrl)
        assertEquals("X-Token: abc", endpoint.extraHeaders)
        assertEquals("MAP example.com 1.2.3.4", endpoint.hostResolverRules)
        assertEquals(2, endpoint.insecureConcurrency)
    }

    @Test
    fun endpointIgnoresInvalidConcurrency() {
        val endpoint = NaiveOptions.endpoint(profile().apply { mode = "abc" }, 1080)

        assertEquals(null, endpoint.insecureConcurrency)
    }

    companion object {
        @BeforeAll
        @JvmStatic
        fun silenceLogs() {
            LogUtil::class.java.getDeclaredField("cachedMinPriority").apply { isAccessible = true }.set(null, Int.MAX_VALUE)
        }
    }
}