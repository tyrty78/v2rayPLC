package com.v2ray.ang.trusttunnel

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TtConfigTest {

    private fun endpoint() = TtEndpoint(
        localPort = 1080,
        hostname = "vpn.example.com",
        addresses = listOf("1.2.3.4:443"),
        username = "u",
        password = "p",
    )

    @Test
    fun emitsFixedTopLevelAndSocksListenerWithoutTun() {
        val toml = TtConfig.render(endpoint())
        assertTrue(toml.contains("loglevel = \"info\""))
        assertTrue(toml.contains("vpn_mode = \"general\""))
        assertTrue(toml.contains("killswitch_enabled = false"))
        assertTrue(toml.contains("post_quantum_group_enabled = true"))
        assertTrue(toml.contains("exclusions = []"))
        assertTrue(toml.contains("[endpoint]"))
        assertTrue(toml.contains("[listener.socks]"))
        assertTrue(toml.contains("address = \"127.0.0.1:1080\""))
        assertFalse(toml.contains("[listener.tun]"))
    }

    @Test
    fun appliesCliDefaultsForAbsentOptions() {
        val toml = TtConfig.render(endpoint())
        assertTrue(toml.contains("has_ipv6 = true"))
        assertTrue(toml.contains("skip_verification = false"))
        assertTrue(toml.contains("anti_dpi = false"))
        assertTrue(toml.contains("upstream_protocol = \"http2\""))
        assertTrue(toml.contains("tls_profile = \"chrome\""))
        // optional fields absent -> not emitted
        assertFalse(toml.contains("client_random ="))
        assertFalse(toml.contains("certificate ="))
        assertFalse(toml.contains("custom_sni ="))
        assertFalse(toml.contains("dns_upstreams ="))
        // anchor to line start: "hostname = " also contains "name ="
        assertFalse(toml.contains("\nname ="))
    }

    @Test
    fun rendersAddressAndDnsArrays() {
        val toml = TtConfig.render(
            endpoint().copy(
                addresses = listOf("1.2.3.4:443", "[2001:db8::1]:8443"),
                dnsUpstreams = listOf("1.1.1.1", "tls://dns.example.com"),
            )
        )
        assertTrue(toml.contains("addresses = [\"1.2.3.4:443\", \"[2001:db8::1]:8443\"]"))
        assertTrue(toml.contains("dns_upstreams = [\"1.1.1.1\", \"tls://dns.example.com\"]"))
    }

    @Test
    fun escapesBasicStringSpecialCharacters() {
        val toml = TtConfig.render(endpoint().copy(password = "p\"q\\r\ns\tt"))
        // quote, backslash, newline and tab are escaped in the basic string
        assertTrue(toml.contains("password = \"p\\\"q\\\\r\\ns\\tt\""))
    }

    @Test
    fun rendersPemAsMultilineBasicString() {
        val pem = "-----BEGIN CERTIFICATE-----\nMAMBAf8=\n-----END CERTIFICATE-----"
        val toml = TtConfig.render(endpoint().copy(certificatePem = pem))
        assertTrue(toml.contains("certificate = \"\"\"\n"))
        assertTrue(toml.contains("-----BEGIN CERTIFICATE-----\nMAMBAf8=\n-----END CERTIFICATE-----"))
        assertTrue(toml.contains("\n\"\"\""))
    }

    @Test
    fun emitsOptionalFieldsWhenSet() {
        val toml = TtConfig.render(
            endpoint().copy(
                hasIpv6 = false,
                skipVerification = true,
                antiDpi = true,
                upstreamProtocol = "http3",
                tlsProfile = "firefox",
                customSni = "example.org",
                clientRandom = "abcd/ff00",
                clientRandomAuthKey = "00112233",
                name = "My Server",
            )
        )
        assertTrue(toml.contains("has_ipv6 = false"))
        assertTrue(toml.contains("skip_verification = true"))
        assertTrue(toml.contains("anti_dpi = true"))
        assertTrue(toml.contains("upstream_protocol = \"http3\""))
        assertTrue(toml.contains("tls_profile = \"firefox\""))
        assertTrue(toml.contains("custom_sni = \"example.org\""))
        assertTrue(toml.contains("client_random = \"abcd/ff00\""))
        assertTrue(toml.contains("client_random_auth_key = \"00112233\""))
        assertTrue(toml.contains("name = \"My Server\""))
    }

    @Test
    fun socksAddressTracksAssignedPort() {
        assertEquals(true, TtConfig.render(endpoint().copy(localPort = 2080)).contains("address = \"127.0.0.1:2080\""))
    }
}