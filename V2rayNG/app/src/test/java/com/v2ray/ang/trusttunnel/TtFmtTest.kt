package com.v2ray.ang.trusttunnel

import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Fixed vectors generated from TrustTunnel DEEP_LINK.md (v2) with a small Python script
 * (TLS varint TLV + base64url no-pad). See make-tt-vectors.py in the session workspace.
 */
class TtFmtTest {

    private fun link(payload: String) = "tt://?$payload"

    @Test
    fun parsesDefaultsVector() {
        val p = requireNotNull(TtFmt.parse(link("AQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzBQdwcmVtaXVtBgpzM2NyZXRQYXNz")))
        assertEquals(EConfigType.TRUSTTUNNEL, p.configType)
        assertEquals("vpn.example.com", p.ttHostname)
        assertEquals("1.2.3.4:443", p.ttAddresses)
        assertEquals("premium", p.username)
        assertEquals("s3cretPass", p.password)
        assertEquals("1.2.3.4", p.server)
        assertEquals("443", p.serverPort)
        assertEquals("none", p.remarks)
        // absent optional fields stay null (defaults applied at TOML render time)
        assertNull(p.ttHasIpv6)
        assertNull(p.ttSkipVerification)
        assertNull(p.ttUpstreamProtocol)
        assertNull(p.ttTlsProfile)
        assertNull(p.ttAntiDpi)
    }

    @Test
    fun parsesFullVectorWithRepeatedAddresses() {
        val p = requireNotNull(
            TtFmt.parse(link("AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzAhJbMjAwMTpkYjg6OjFdOjg0NDMDC2V4YW1wbGUub3JnBAEABQdwcmVtaXVtBgpzM2NyZXRQYXNzBwEBCQECCgEBCwlhYmNkL2ZmMDAMCU15IFNlcnZlcg0eBzEuMS4xLjEVdGxzOi8vZG5zLmV4YW1wbGUuY29tDwgwMDExMjIzMxABAw"))
        )
        assertEquals("1.2.3.4:443,[2001:db8::1]:8443", p.ttAddresses)
        assertEquals("example.org", p.ttCustomSni)
        assertEquals(false, p.ttHasIpv6)
        assertEquals(true, p.ttSkipVerification)
        assertEquals("http3", p.ttUpstreamProtocol)
        assertEquals(true, p.ttAntiDpi)
        assertEquals("abcd/ff00", p.ttClientRandom)
        assertEquals("My Server", p.remarks)
        assertEquals("1.1.1.1,tls://dns.example.com", p.ttDnsUpstreams)
        assertEquals("00112233", p.ttClientRandomAuthKey)
        assertEquals("firefox", p.ttTlsProfile)
    }

    @Test
    fun unknownTagIgnoredAndDuplicateLastWins() {
        val p = requireNotNull(TtFmt.parse(link("AQ9vbGQuZXhhbXBsZS5jb21AfwMBAgMBD25ldy5leGFtcGxlLmNvbQILNS42LjcuODo0NDMFAXUGAXA")))
        assertEquals("new.example.com", p.ttHostname)
        assertEquals("5.6.7.8:443", p.ttAddresses)
    }

    @Test
    fun rejectsVersionAboveMax() {
        assertNull(TtFmt.parse(link("AAEDAQFoAgsxLjEuMS4xOjQ0MwUBdQYBcA")))
    }

    @Test
    fun rejectsUnknownTlsProfile() {
        assertNull(TtFmt.parse(link("AQFoAgsxLjEuMS4xOjQ0MwUBdQYBcBABCQ")))
    }

    @Test
    fun rejectsNonHttpsSubscription() {
        assertNull(TtFmt.parse(link("DhtodHRwOi8vc3ViLmV4YW1wbGUuY29tL2ZlZWQ")))
    }

    @Test
    fun subscriptionOnlyPayloadIsAccepted() {
        val p = requireNotNull(TtFmt.parse(link("AAECDhxodHRwczovL3N1Yi5leGFtcGxlLmNvbS9mZWVk")))
        assertEquals("https://sub.example.com/feed", p.ttSubscriptionUrl)
        assertNull(p.ttHostname)
        assertNull(p.username)
    }

    @Test
    fun rejectsMissingRequiredWithoutSubscription() {
        assertNull(TtFmt.parse(link("AgsxLjEuMS4xOjQ0MwUBdQYBcA")))
    }

    @Test
    fun concatenatedDerIsSplitIntoPemBlocks() {
        val p = requireNotNull(TtFmt.parse(link("AQFoAgsxLjEuMS4xOjQ0MwUBdQYBcAgKMAMBAf8wAwEBAA")))
        val pem = requireNotNull(p.ttCertificate)
        assertEquals(2, Regex("-----BEGIN CERTIFICATE-----").findAll(pem).count())
        assertTrue(pem.contains("MAMBAf8="))
        assertTrue(pem.contains("MAMBAQA="))
    }

    @Test
    fun roundTripPreservesFields() {
        val p = requireNotNull(
            TtFmt.parse(link("AAECAQ92cG4uZXhhbXBsZS5jb20CCzEuMi4zLjQ6NDQzAhJbMjAwMTpkYjg6OjFdOjg0NDMDC2V4YW1wbGUub3JnBAEABQdwcmVtaXVtBgpzM2NyZXRQYXNzBwEBCQECCgEBCwlhYmNkL2ZmMDAMCU15IFNlcnZlcg0eBzEuMS4xLjEVdGxzOi8vZG5zLmV4YW1wbGUuY29tDwgwMDExMjIzMxABAw"))
        )
        val uri = TtFmt.toUri(p)
        assertTrue(uri.startsWith("?"))
        val q = requireNotNull(TtFmt.parse("tt://" + uri))
        assertEquals(p.ttHostname, q.ttHostname)
        assertEquals(p.ttAddresses, q.ttAddresses)
        assertEquals(p.username, q.username)
        assertEquals(p.password, q.password)
        assertEquals(p.ttCustomSni, q.ttCustomSni)
        assertEquals(p.ttHasIpv6, q.ttHasIpv6)
        assertEquals(p.ttSkipVerification, q.ttSkipVerification)
        assertEquals(p.ttUpstreamProtocol, q.ttUpstreamProtocol)
        assertEquals(p.ttAntiDpi, q.ttAntiDpi)
        assertEquals(p.ttClientRandom, q.ttClientRandom)
        assertEquals(p.ttClientRandomAuthKey, q.ttClientRandomAuthKey)
        assertEquals(p.ttTlsProfile, q.ttTlsProfile)
        assertEquals(p.ttDnsUpstreams, q.ttDnsUpstreams)
        assertEquals(p.remarks, q.remarks)
    }

    @Test
    fun certificateRoundTripsThroughDer() {
        val p = requireNotNull(TtFmt.parse(link("AQFoAgsxLjEuMS4xOjQ0MwUBdQYBcAgKMAMBAf8wAwEBAA")))
        val q = requireNotNull(TtFmt.parse("tt://" + TtFmt.toUri(p)))
        assertEquals(p.ttCertificate, q.ttCertificate)
    }

    @Test
    fun emptyPayloadIsRejected() {
        assertNull(TtFmt.parse("tt://?"))
        assertFalse(TtFmt.parse("tt://?!!!") != null)
    }
}