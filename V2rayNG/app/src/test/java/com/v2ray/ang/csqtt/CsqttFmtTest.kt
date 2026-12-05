package com.v2ray.ang.csqtt

import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CsqttFmtTest {

    @Test
    fun parsesBasicLinkWithRemarks() {
        val config = requireNotNull(CsqttFmt.parse("csqtt://1.2.3.4:46000?vk=-Wabc,-Wdef&pw=secret#RU"))
        assertEquals(EConfigType.CSQTT, config.configType)
        assertEquals("1.2.3.4:46000", config.csqttPeer)
        assertEquals("-Wabc,-Wdef", config.csqttVkHashes)
        assertEquals("secret", config.csqttPassword)
        assertEquals("RU", config.remarks)
        assertEquals("1.2.3.4", config.server)
        assertEquals("46000", config.serverPort)
    }

    @Test
    fun parsesTuningParams() {
        val config = requireNotNull(
            CsqttFmt.parse("csqtt://host:46000?vk=h&pw=p&turn=turn.example&port=3478&n=20&obfs=none&tt=tcp_tls&srtp=wrap-srtp&fp=chrome&cids=1,2&captcha=rjs&auth=legacy&gen=5&salt=abc&ctips=1.1.1.1")
        )
        assertEquals("turn.example", config.csqttTurn)
        assertEquals("3478", config.csqttTurnPort)
        assertEquals(20, config.csqttWorkers)
        assertEquals("none", config.csqttObfs)
        assertEquals("tcp_tls", config.csqttTurnTransport)
        assertEquals("wrap-srtp", config.csqttSrtpMode)
        assertEquals("chrome", config.csqttFingerprint)
        assertEquals("1,2", config.csqttClientIds)
        assertEquals("rjs", config.csqttCaptchaMode)
        assertEquals("legacy", config.csqttVkAuthMode)
        assertEquals(5L, config.csqttGeneration)
        assertEquals("abc", config.csqttSalt)
        assertEquals("1.1.1.1", config.csqttCustomTurnIps)
    }

    @Test
    fun roundTripsThroughToUri() {
        val original = requireNotNull(CsqttFmt.parse("csqtt://1.2.3.4:46000?vk=-Wabc&pw=p%40ss%26word&turn=t.example#My%20Node"))
        val uri = "csqtt://" + CsqttFmt.toUri(original)
        val reparsed = requireNotNull(CsqttFmt.parse(uri))
        assertEquals(original.csqttPeer, reparsed.csqttPeer)
        assertEquals(original.csqttVkHashes, reparsed.csqttVkHashes)
        assertEquals(original.csqttPassword, reparsed.csqttPassword)
        assertEquals(original.csqttTurn, reparsed.csqttTurn)
        assertEquals(original.remarks, reparsed.remarks)
    }

    @Test
    fun rejectsMissingRequiredFields() {
        assertNull(CsqttFmt.parse("csqtt://1.2.3.4:46000?vk=-Wabc"))
        assertNull(CsqttFmt.parse("csqtt://1.2.3.4:46000?pw=secret"))
        assertNull(CsqttFmt.parse("csqtt://?vk=h&pw=p"))
        assertNull(CsqttFmt.parse("csqtt://"))
        assertNull(CsqttFmt.parse("olcrtc://jitsi?datachannel@room#key"))
    }

    @Test
    fun toUriEmptyWhenIncomplete() {
        val config = com.v2ray.ang.dto.entities.ProfileItem.create(EConfigType.CSQTT)
        config.csqttPeer = "1.2.3.4:46000"
        config.csqttVkHashes = "h"
        assertEquals("", CsqttFmt.toUri(config))
    }

    @Test
    fun workerCountFromLinkIsBounded() {
        val huge = requireNotNull(CsqttFmt.parse("csqtt://h:1?vk=h&pw=p&n=1000000"))
        assertEquals(CsqttOptions.MAX_WORKERS, huge.csqttWorkers)
        val zero = requireNotNull(CsqttFmt.parse("csqtt://h:1?vk=h&pw=p&n=0"))
        assertNull(zero.csqttWorkers)
        val negative = requireNotNull(CsqttFmt.parse("csqtt://h:1?vk=h&pw=p&n=-3"))
        assertNull(negative.csqttWorkers)
    }

    @Test
    fun unknownQueryKeysAreIgnored() {
        val config = requireNotNull(CsqttFmt.parse("csqtt://h:1?vk=x&pw=y&future=zzz"))
        assertEquals("x", config.csqttVkHashes)
        assertEquals("y", config.csqttPassword)
        assertTrue(config.csqttTurn == null)
    }
}