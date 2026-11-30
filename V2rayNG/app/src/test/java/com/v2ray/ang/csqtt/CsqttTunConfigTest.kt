package com.v2ray.ang.csqtt

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Regression tests for the server-assigned tunnel config parser (CONFIG event).
 * The format mirrors the native csqtt app: `TUNCONF:<clientIp>:<dns1,dns2>`.
 */
class CsqttTunConfigTest {

    @Test
    fun parse_validConfig_returnsIpAndDns() {
        val cfg = CsqttTunConfig.parse("TUNCONF:10.66.67.2:9.9.9.9,149.112.112.112")
        assertEquals("10.66.67.2", cfg?.clientIp)
        assertEquals(listOf("9.9.9.9", "149.112.112.112"), cfg?.dnsServers)
    }

    @Test
    fun parse_trimsWhitespace() {
        val cfg = CsqttTunConfig.parse("  TUNCONF: 10.0.0.1 : 1.1.1.1 , 8.8.8.8  ")
        assertEquals("10.0.0.1", cfg?.clientIp)
        assertEquals(listOf("1.1.1.1", "8.8.8.8"), cfg?.dnsServers)
    }

    @Test
    fun parse_noDns_fallsBackToNativeDefault() {
        val cfg = CsqttTunConfig.parse("TUNCONF:10.0.0.1:")
        assertEquals(listOf(CsqttTunConfig.FALLBACK_DNS), cfg?.dnsServers)
    }

    @Test
    fun parse_invalidDnsEntries_areFiltered() {
        val cfg = CsqttTunConfig.parse("TUNCONF:10.0.0.1:9.9.9.9,not-an-ip,2001:4860:4860::8888,999.1.1.1")
        assertEquals(listOf("9.9.9.9"), cfg?.dnsServers)
    }

    @Test
    fun parse_allDnsInvalid_fallsBack() {
        val cfg = CsqttTunConfig.parse("TUNCONF:10.0.0.1:garbage,::1")
        assertEquals(listOf(CsqttTunConfig.FALLBACK_DNS), cfg?.dnsServers)
    }

    @Test
    fun parse_missingPrefix_returnsNull() {
        assertNull(CsqttTunConfig.parse("10.0.0.1:9.9.9.9"))
        assertNull(CsqttTunConfig.parse(""))
    }

    @Test
    fun parse_invalidClientIp_returnsNull() {
        assertNull(CsqttTunConfig.parse("TUNCONF::9.9.9.9"))
        assertNull(CsqttTunConfig.parse("TUNCONF:300.1.1.1:9.9.9.9"))
        assertNull(CsqttTunConfig.parse("TUNCONF:hostname:9.9.9.9"))
        assertNull(CsqttTunConfig.parse("TUNCONF:2001:db8::1:9.9.9.9"))
    }

    @Test
    fun fromEventPayload_extractsConfigString() {
        val payload = """{"config":"TUNCONF:10.66.67.2:9.9.9.9,149.112.112.112"}"""
        val cfg = CsqttTunConfig.fromEventPayload(payload)
        assertEquals("10.66.67.2", cfg?.clientIp)
        assertEquals(listOf("9.9.9.9", "149.112.112.112"), cfg?.dnsServers)
    }

    @Test
    fun fromEventPayload_missingOrBadConfig_returnsNull() {
        assertNull(CsqttTunConfig.fromEventPayload("{}"))
        assertNull(CsqttTunConfig.fromEventPayload("""{"config":"OTHER:1.2.3.4"}"""))
        assertNull(CsqttTunConfig.fromEventPayload("""{"config":""}"""))
    }
}