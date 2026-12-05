package com.v2ray.ang.csqtt

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CsqttCaptchaJsTest {

    @Test
    fun readsResultProducedByEvaluateJavascript() {
        val raw = "\"{\\\"k\\\":\\\"success\\\",\\\"v\\\":\\\"tok-123\\\"}\""
        val result = requireNotNull(CsqttCaptchaJs.parse(raw))
        assertEquals(CsqttCaptchaJs.SUCCESS, result.kind)
        assertEquals("tok-123", result.value)
    }

    @Test
    fun keepsEscapedCharactersInValue() {
        val raw = "\"{\\\"k\\\":\\\"error\\\",\\\"v\\\":\\\"bad \\\\\\\"quote\\\\\\\"\\\"}\""
        val result = requireNotNull(CsqttCaptchaJs.parse(raw))
        assertEquals(CsqttCaptchaJs.ERROR, result.kind)
        assertEquals("bad \"quote\"", result.value)
    }

    @Test
    fun returnsNullForEmptyOrMalformedPayloads() {
        assertNull(CsqttCaptchaJs.parse(null))
        assertNull(CsqttCaptchaJs.parse(""))
        assertNull(CsqttCaptchaJs.parse("not json"))
        assertNull(CsqttCaptchaJs.parse("\"\""))
        assertNull(CsqttCaptchaJs.parse("\"{\\\"k\\\":\\\"unknown\\\",\\\"v\\\":\\\"x\\\"}\""))
        assertNull(CsqttCaptchaJs.parse("\"{}\""))
    }

    @Test
    fun rejectsUnquotedObjectBecauseEvaluateJavascriptAlwaysQuotes() {
        assertNull(CsqttCaptchaJs.parse("{\"k\":\"success\",\"v\":\"x\"}"))
    }
}
