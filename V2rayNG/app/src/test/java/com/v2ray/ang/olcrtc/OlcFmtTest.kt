package com.v2ray.ang.olcrtc

import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Vectors follow olcrtc/docs/uri.md (the olcbox / owenclave share convention).
 */
class OlcFmtTest {

    private val key = "d823fa01cb3e0609b67322f7cf984c4ee2e4ce2e294936fc24ef38c9e59f4799"

    @Test
    fun parsesWbstreamDatachannelWithRemarks() {
        val config = requireNotNull(
            OlcFmt.parse("olcrtc://wbstream?datachannel@room-01#$key\$RU / olc free sub / IPv6")
        )
        assertEquals(EConfigType.OLCRTC, config.configType)
        assertEquals("wbstream", config.olcAuth)
        assertEquals("datachannel", config.olcTransport)
        assertEquals("room-01", config.olcRoom)
        assertEquals(key, config.olcKey)
        assertEquals("RU / olc free sub / IPv6", config.remarks)
        assertEquals("room-01", config.server)
        assertEquals("443", config.serverPort)
        assertNull(config.olcVp8Fps)
    }

    @Test
    fun parsesVp8Payload() {
        val config = requireNotNull(
            OlcFmt.parse("olcrtc://wbstream?vp8channel<vp8-fps=60&vp8-batch=64>@room-01#$key\$RU")
        )
        assertEquals("vp8channel", config.olcTransport)
        assertEquals(60, config.olcVp8Fps)
        assertEquals(64, config.olcVp8Batch)
    }

    @Test
    fun parsesSeiPayload() {
        val config = requireNotNull(
            OlcFmt.parse("olcrtc://wbstream?seichannel<fps=60&batch=64&frag=900&ack-ms=2000>@room-01#$key")
        )
        assertEquals("seichannel", config.olcTransport)
        assertEquals(60, config.olcSeiFps)
        assertEquals(64, config.olcSeiBatch)
        assertEquals(900, config.olcSeiFrag)
        assertEquals(2000, config.olcSeiAckMs)
        // No remarks: falls back to the room id.
        assertEquals("room-01", config.remarks)
    }

    @Test
    fun parsesJitsiUrlRoomAndExtractsDisplayHost() {
        val config = requireNotNull(
            OlcFmt.parse("olcrtc://jitsi?datachannel@https://meet.example.org/myroom#$key\$RU")
        )
        assertEquals("jitsi", config.olcAuth)
        assertEquals("https://meet.example.org/myroom", config.olcRoom)
        assertEquals("meet.example.org", config.server)
    }

    @Test
    fun parsesRoomListAndKeepsItIntact() {
        val config = requireNotNull(OlcFmt.parse("olcrtc://telemost?vp8channel@111,222#$key"))

        // One room list, not two profiles: the list is the endpoint (docs/olcrtc/DESIGN.md §10).
        assertEquals("111,222", config.olcRoom)
        assertEquals("111", config.server)
        assertEquals("111,222", requireNotNull(OlcFmt.parse("olcrtc://" + OlcFmt.toUri(config))).olcRoom)
    }

    @Test
    fun unknownPayloadKeysAreIgnored() {
        val config = requireNotNull(
            OlcFmt.parse("olcrtc://telemost?vp8channel<future-key=1&vp8-fps=25>@r#$key")
        )
        assertEquals(25, config.olcVp8Fps)
    }

    @Test
    fun emptyPayloadBlockIsAccepted() {
        val config = requireNotNull(OlcFmt.parse("olcrtc://telemost?datachannel<>@r#$key"))
        assertEquals("datachannel", config.olcTransport)
    }

    @Test
    fun roundtripPreservesFields() {
        val original = requireNotNull(
            OlcFmt.parse("olcrtc://wbstream?vp8channel<vp8-fps=60&vp8-batch=64>@room-01#$key\$RU / node")
        )
        val uri = "olcrtc://" + OlcFmt.toUri(original)
        val reparsed = requireNotNull(OlcFmt.parse(uri))
        assertEquals(original.olcAuth, reparsed.olcAuth)
        assertEquals(original.olcTransport, reparsed.olcTransport)
        assertEquals(original.olcRoom, reparsed.olcRoom)
        assertEquals(original.olcKey, reparsed.olcKey)
        assertEquals(original.olcVp8Fps, reparsed.olcVp8Fps)
        assertEquals(original.olcVp8Batch, reparsed.olcVp8Batch)
        assertEquals(original.remarks, reparsed.remarks)
    }

    @Test
    fun percentEncodedDelimitersRoundtrip() {
        val config = requireNotNull(OlcFmt.parse("olcrtc://jitsi?datachannel@https://h/room%3Fx=1#$key"))
        assertEquals("https://h/room?x=1", config.olcRoom)
        val uri = OlcFmt.toUri(config)
        assertEquals("https://h/room%3Fx=1", uri.substringAfter('@').substringBefore('#'))
        assertEquals(config.olcRoom, requireNotNull(OlcFmt.parse("olcrtc://$uri")).olcRoom)
    }

    @Test
    fun rawUtf8RemarksSurviveDecoding() {
        val config = requireNotNull(OlcFmt.parse("olcrtc://telemost?datachannel@r#$key\$Россия / узел"))
        assertEquals("Россия / узел", config.remarks)
    }

    @Test
    fun rejectsMalformedLinks() {
        assertNull(OlcFmt.parse("https://example.com"))
        assertNull(OlcFmt.parse("olcrtc://wbstream"))
        assertNull(OlcFmt.parse("olcrtc://wbstream?datachannel"))
        assertNull(OlcFmt.parse("olcrtc://wbstream?datachannel@room-01"))
        assertNull(OlcFmt.parse("olcrtc://?datachannel@room#$key"))
        assertNull(OlcFmt.parse("olcrtc://wbstream?datachannel@#$key"))
        assertNull(OlcFmt.parse("olcrtc://wbstream?datachannel@room#nothex"))
        assertNull(OlcFmt.parse("olcrtc://wbstream?datachannel@room#${key.dropLast(1)}"))
        assertNull(OlcFmt.parse("olcrtc://wbstream?unknown@room#$key"))
        // videochannel needs ffmpeg, which the Android plugin does not ship.
        assertNull(OlcFmt.parse("olcrtc://wbstream?videochannel@room#$key"))
        assertNull(OlcFmt.parse("olcrtc://wbstream?vp8channel<vp8-fps=60@room#$key"))
        assertNull(OlcFmt.parse("olcrtc://wbstream?vp8channel<vp8-fps=60>x@room#$key"))
        assertNull(OlcFmt.parse("olcrtc://wbstream?vp8channel<vp8-fps>@room#$key"))
        assertNull(OlcFmt.parse("olcrtc://wbstream?vp8channel<vp8-fps=abc>@room#$key"))
    }

    @Test
    fun toUriOmitsSchemeAndEmptyRemarks() {
        val config = requireNotNull(OlcFmt.parse("olcrtc://telemost?datachannel@r#$key"))
        // remarks == room: no $ block emitted.
        assertEquals("telemost?datachannel@r#$key", OlcFmt.toUri(config))
    }

    @Test
    fun toUriReturnsEmptyForIncompleteProfile() {
        val config = com.v2ray.ang.dto.entities.ProfileItem.create(EConfigType.OLCRTC)
        assertEquals("", OlcFmt.toUri(config))
    }
}