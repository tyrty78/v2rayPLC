package com.v2ray.ang.csqtt

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The VK session a profile carries is either a ready token or cookies that the app exchanges
 * for one. Parsing is pure, so it is tested here; the exchange itself needs VK and is not
 * exercised by a unit test. See docs/csqtt/DESIGN.md (Credentials).
 */
class CsqttVkSessionTest {

    private val token =
        "vk1.a.tGM6r2zd6iMVdL7b2v9TfVF95_kH9WSWe25pgLz4MmecBv7tp0SjmGUAYULfljFjcRrs"

    @Test
    fun aTokenIsRecognizedAndNotParsedAsCookies() {
        assertTrue(CsqttVkSession.isToken(token))
        assertFalse(CsqttVkSession.isToken("p=$token; remixsid=abc"))
        assertFalse(CsqttVkSession.isToken(""))
        assertEquals(token, CsqttVkSession.resolve(token))
    }

    @Test
    fun anEmptySessionResolvesToNothing() {
        assertEquals(null, CsqttVkSession.resolve(null))
        assertEquals(null, CsqttVkSession.resolve("   "))
    }

    @Test
    fun browserJsonExportYieldsEveryCookie() {
        // Shape of an Edge/Chrome "Export cookies" file (the one this project was given).
        val json = """
            [
              {"domain": ".vk.com", "name": "remixsid", "value": "R1", "path": "/", "secure": true},
              {"domain": ".login.vk.com", "name": "p", "value": "P1", "path": "/", "secure": true}
            ]
        """.trimIndent()

        val cookies = CsqttVkSession.parseCookies(json)

        assertEquals(mapOf("remixsid" to "R1", "p" to "P1"), cookies)
    }

    @Test
    fun netscapeCookieFileYieldsEveryCookie() {
        val file = listOf(
            "# Netscape HTTP Cookie File",
            ".vk.com\tTRUE\t/\tFALSE\t1814345056\tremixsid\tR1",
            ".login.vk.com\tTRUE\t/\tTRUE\t1814345056\tp\tP1",
        ).joinToString("\n")

        val cookies = CsqttVkSession.parseCookies(file)

        assertEquals("R1", cookies["remixsid"])
        assertEquals("P1", cookies["p"])
    }

    @Test
    fun aCookiePairStringIsAccepted() {
        val cookies = CsqttVkSession.parseCookies("p=P1; remixsid=R1")

        assertEquals(mapOf("p" to "P1", "remixsid" to "R1"), cookies)
    }

    @Test
    fun malformedInputYieldsNoCookies() {
        assertTrue(CsqttVkSession.parseCookies("[not json]").isEmpty())
        assertTrue(CsqttVkSession.parseCookies("# only a comment").isEmpty())
        assertTrue(CsqttVkSession.parseCookies("garbage").isEmpty())
    }

    @Test
    fun theWebViewHeadersMergeIntoOneSetTheProfileCanStore() {
        // CookieManager.getCookie returns one header per origin; the same cookie can appear in
        // more than one jar, so the later origin wins and no name is duplicated.
        val session = CsqttVkSession.mergeBrowserCookies(
            listOf(
                "remixsid=R1; remixlang=0",
                "remixsid=R2; p=P1",
                null,
                ""
            )
        )

        assertEquals("remixsid=R2; remixlang=0; p=P1", session)
        assertEquals(
            mapOf("remixsid" to "R2", "remixlang" to "0", "p" to "P1"),
            CsqttVkSession.parseCookies(session!!)
        )
    }

    @Test
    fun aLoginWithoutRemixsidIsNotASession() {
        // A half-finished login leaves at most anonymous cookies; storing them would replace a
        // working profile with a session VK refuses to exchange.
        assertEquals(null, CsqttVkSession.mergeBrowserCookies(listOf("remixlang=0; p=P1")))
        assertEquals(null, CsqttVkSession.mergeBrowserCookies(listOf("remixsid=")))
        assertEquals(null, CsqttVkSession.mergeBrowserCookies(emptyList()))
        assertEquals(null, CsqttVkSession.mergeBrowserCookies(listOf(null, "", "  ")))
    }

    @Test
    fun theTokenExchangeCoversBothVkMirrors() {
        // A session lives on one mirror only: the mobile login lands on vk.ru (where `p` and
        // `remixsid` are set), a desktop cookie file belongs to vk.com. Each endpoint must
        // carry the origin its mirror trusts, or VK answers `wrong origin`.
        val endpoints = CsqttVkSession.tokenEndpoints()

        assertEquals(listOf("https://vk.ru", "https://vk.com"), endpoints.map { it.origin })
        assertEquals(
            listOf(
                "https://login.vk.ru/?act=web_token&app_id=6287487&version=1",
                "https://login.vk.com/?act=web_token&app_id=6287487&version=1"
            ),
            endpoints.map { it.url }
        )
    }

    @Test
    fun theBootstrapLineIsBase64JsonTheClientReads() {
        // main.rs strips the prefix, base64-decodes it and parses {"token": …}; a plain JSON
        // payload fails with "повреждены данные Auto JS: Invalid symbol 123".
        val line = CsqttVkSession.bootstrapLine(token)
        val prefix = "VK_JS_BOOTSTRAP:"

        assertTrue(line.startsWith(prefix))
        val decoded = String(java.util.Base64.getDecoder().decode(line.removePrefix(prefix)))
        assertEquals("{\"token\":\"$token\"}", decoded)
    }

    @Test
    fun theBootstrapPayloadKeepsJsonEscaping() {
        val line = CsqttVkSession.bootstrapLine("a\\b\"c")

        val decoded = String(java.util.Base64.getDecoder().decode(line.removePrefix("VK_JS_BOOTSTRAP:")))
        assertEquals("{\"token\":\"a\\\\b\\\"c\"}", decoded)
    }
}
