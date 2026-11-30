package com.v2ray.ang.csqtt

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CsqttCaptchaUriPolicyTest {

    @Test
    fun allowsVkAndOkHttps() {
        assertTrue(CsqttCaptchaUriPolicy.isAllowed("https://id.vk.ru/captcha?session_token=a"))
        assertTrue(CsqttCaptchaUriPolicy.isAllowed("https://vk.com/captcha"))
        assertTrue(CsqttCaptchaUriPolicy.isAllowed("https://ok.ru/captcha"))
        assertTrue(CsqttCaptchaUriPolicy.isAllowed("https://id.vk.ru:443/captcha"))
    }

    @Test
    fun rejectsNonHttpsForeignHostAndNonDefaultPort() {
        assertFalse(CsqttCaptchaUriPolicy.isAllowed("http://id.vk.ru/captcha"))
        assertFalse(CsqttCaptchaUriPolicy.isAllowed("https://evilvk.ru/captcha"))
        assertFalse(CsqttCaptchaUriPolicy.isAllowed("https://vk.ru.evil.example/captcha"))
        assertFalse(CsqttCaptchaUriPolicy.isAllowed("https://id.vk.ru:8443/captcha"))
        assertFalse(CsqttCaptchaUriPolicy.isAllowed("not a url"))
        assertFalse(CsqttCaptchaUriPolicy.isAllowed(""))
    }
}