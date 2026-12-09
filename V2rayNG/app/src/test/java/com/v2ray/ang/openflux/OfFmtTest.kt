package com.v2ray.ang.openflux

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OfFmtTest {

    private fun profile() = ProfileItem.create(EConfigType.OPENFLUX).apply {
        ofTransport = "telemost"
        ofUrl = "https://telemost.yandex.ru/j/67532473968840"
        ofKey = "0au6J23vBHWtAlmGZgVoR1wpN8OYK5XrxSnIfdhMEDkLqUcQ"
        remarks = "Flux node"
    }

    @Test
    fun toUriEmitsSchemeTailOnly() {
        val uri = OfFmt.toUri(profile())
        assertTrue(uri.startsWith("telemost?url="), uri)
        assertTrue(uri.contains("key="), uri)
        assertTrue(uri.endsWith("#Flux%20node"), uri)
        // The scheme itself is prepended by AngConfigManager.shareConfig.
        assertFalse(uri.startsWith("openflux://"))
    }

    @Test
    fun roundTripKeepsTransportUrlKeyAndRemarks() {
        val uri = AppConfig.OPENFLUX + OfFmt.toUri(profile())
        val parsed = requireNotNull(OfFmt.parse(uri))

        assertEquals(EConfigType.OPENFLUX, parsed.configType)
        assertEquals("telemost", parsed.ofTransport)
        assertEquals("https://telemost.yandex.ru/j/67532473968840", parsed.ofUrl)
        assertEquals("0au6J23vBHWtAlmGZgVoR1wpN8OYK5XrxSnIfdhMEDkLqUcQ", parsed.ofKey)
        assertEquals("Flux node", parsed.remarks)
        // The list caption mirrors the carrier host.
        assertEquals("telemost.yandex.ru", parsed.server)
    }

    @Test
    fun keyIsOptional() {
        val uri = AppConfig.OPENFLUX + OfFmt.toUri(profile().apply { ofKey = null })
        val parsed = requireNotNull(OfFmt.parse(uri))
        assertNull(parsed.ofKey)
        assertEquals("telemost", parsed.ofTransport)
    }

    @Test
    fun unknownQueryParametersAreIgnored() {
        val parsed = requireNotNull(
            OfFmt.parse("openflux://mailru?url=https%3A%2F%2Fcloud.mail.ru%2Fpublic%2FAbCd%2FEfGh&future=x")
        )
        assertEquals("mailru", parsed.ofTransport)
        assertEquals("https://cloud.mail.ru/public/AbCd/EfGh", parsed.ofUrl)
    }

    @Test
    fun rejectsUnknownTransportMissingUrlAndForeignScheme() {
        assertNull(OfFmt.parse("openflux://notacarrier?url=https%3A%2F%2Fexample.com"))
        assertNull(OfFmt.parse("openflux://telemost?key=abc"))
        assertNull(OfFmt.parse("openflux://telemost"))
        assertNull(OfFmt.parse("tt://?payload"))
        assertNull(OfFmt.parse(""))
    }

    @Test
    fun directCarrierKeepsHostPortAndNeedsTheSecretElsewhere() {
        val uri = AppConfig.OPENFLUX + OfFmt.toUri(
            profile().apply {
                ofTransport = "direct"
                ofUrl = "78.24.222.146:8443"
                ofKey = null
                remarks = "node"
            }
        )
        val parsed = requireNotNull(OfFmt.parse(uri))
        assertEquals("direct", parsed.ofTransport)
        assertEquals("78.24.222.146:8443", parsed.ofUrl)
        // The direct carrier is session-only: without the shared secret it cannot reach an
        // outbound, which the shared gate reports.
        assertFalse(
            com.v2ray.ang.core.CoreConfigContextBuilder.profileReachesOutbound(parsed)
        )
        assertTrue(
            com.v2ray.ang.core.CoreConfigContextBuilder.profileReachesOutbound(
                parsed.apply { ofKey = "secret" }
            )
        )
    }

    @Test
    fun percentCodecRoundTripsDelimiters() {
        val value = "a b?c&d=e#f%20+g/я"
        assertEquals(value, OfFmt.decodeField(OfFmt.encodeField(value)))
        // A literal '+' must survive (URLEncoder would turn it into a space).
        assertEquals("a+b", OfFmt.decodeField(OfFmt.encodeField("a+b")))
        // Malformed escapes are kept verbatim instead of being dropped.
        assertEquals("100%", OfFmt.decodeField("100%"))
    }

    @Test
    fun remarksFallBackToTheCarrierHost() {
        val parsed = requireNotNull(OfFmt.parse("openflux://boards?url=https%3A%2F%2Fboards.yandex.ru%2Fb%2F1"))
        assertNotNull(parsed.remarks)
        assertEquals("boards.yandex.ru", parsed.remarks)
    }
}
