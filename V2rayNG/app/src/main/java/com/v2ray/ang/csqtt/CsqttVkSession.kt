package com.v2ray.ang.csqtt

import com.google.gson.JsonParser
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.AppConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Turns the VK session a CSQTT profile carries into the access token the client needs.
 *
 * The csqtt client can no longer join a call anonymously: VK answers a guest join with
 * `error_code=960 Call requires auth: anonymous calls are disabled`. It does have an account
 * path (`--vk-hash-mode auto_js --vk-auth-mode auto_js`): the host hands it a VK access token
 * on stdin, the client creates its own call and takes TURN credentials from it.
 *
 * A user has cookies, not a token, so the profile field accepts either:
 * - a ready token (`vk1.a.…`) — used as it is;
 * - the cookies of a logged-in vk.com session (browser JSON export, Netscape `cookies.txt` or
 *   a `p=…; remixsid=…` string) — exchanged for a token through VK's own web-token endpoint.
 *
 * Cookies and the token are secrets: nothing here writes them to the log.
 */
object CsqttVkSession {

    /** VK Calls application id, the same one [com.v2ray.ang.csqtt.CsqttOptions.DEFAULT_CLIENT_IDS] uses. */
    private const val VK_APP_ID = "6287487"

    private const val WEB_TOKEN_URL = "https://login.vk.com/?act=web_token&app_id=$VK_APP_ID&version=1"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    /** Prefix of a VK access token (`vk1.a.…`); a cookie never starts with it. */
    private const val TOKEN_PREFIX = "vk1.a."

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Token for [raw]: the value itself when it already is one, otherwise the result of the
     * cookie exchange. Returns null when the profile carries no session at all.
     *
     * @throws IllegalStateException when a session is present but VK refuses to issue a token;
     * the message is safe to show (it never contains a cookie or a token).
     */
    fun resolve(raw: String?): String? {
        val session = raw?.trim().orEmpty()
        if (session.isEmpty()) return null
        if (isToken(session)) return session

        val cookies = parseCookies(session)
        if (cookies.isEmpty()) {
            throw IllegalStateException("VK session holds neither a token nor cookies")
        }
        val token = requestToken(cookies)
            ?: throw IllegalStateException(
                "VK did not issue a token for these cookies (the session may be signed out or expired)"
            )
        LogUtil.i(AppConfig.TAG, "CSQTT: VK session resolved from cookies (${cookies.size} cookie(s))")
        return token
    }

    /** True when [raw] is a VK access token rather than a cookie set. */
    internal fun isToken(raw: String): Boolean =
        raw.startsWith(TOKEN_PREFIX) && raw.length in 32..4096 && raw.none { it.isWhitespace() }

    /**
     * Merges the per-origin cookie headers the in-app VK login WebView sees
     * (`CookieManager.getCookie`, one header per origin) into the single `name=value; …` set
     * the profile stores. Returns null while the browser is not logged in — a session without
     * `remixsid` cannot be exchanged for a token, and returning it would replace a working
     * profile with a useless one.
     */
    internal fun mergeBrowserCookies(headers: List<String?>): String? {
        val merged = linkedMapOf<String, String>()
        for (header in headers) {
            for (pair in header?.split(';').orEmpty()) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val name = pair.substring(0, eq).trim()
                val value = pair.substring(eq + 1).trim()
                if (name.isEmpty() || value.isEmpty()) continue
                merged[name] = value
            }
        }
        if (merged["remixsid"].isNullOrEmpty()) return null
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /**
     * Cookies from any of the supported shapes: browser JSON export (`[{name,value},…]`),
     * Netscape `cookies.txt` (tab-separated, `#` comments skipped) or `name=value; name=value`.
     */
    internal fun parseCookies(raw: String): Map<String, String> {
        val text = raw.trim()
        return if (text.startsWith("[")) parseJsonCookies(text) else parseTextCookies(text)
    }

    /** JSON cookie export: every object with string `name` and `value` fields. */
    private fun parseJsonCookies(text: String): Map<String, String> = try {
        val cookies = linkedMapOf<String, String>()
        JsonParser.parseString(text).asJsonArray.forEach { element ->
            if (!element.isJsonObject) return@forEach
            val obj = element.asJsonObject
            val name = obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString
            val value = obj.get("value")?.takeIf { it.isJsonPrimitive }?.asString
            if (!name.isNullOrBlank() && value != null) cookies[name] = value
        }
        cookies
    } catch (_: Exception) {
        emptyMap()
    }

    /** Text cookie set: Netscape lines (`domain\\tTRUE\\t/\\tFALSE\\texpiry\\tname\\tvalue`) or pairs. */
    private fun parseTextCookies(text: String): Map<String, String> {
        val cookies = linkedMapOf<String, String>()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            if (trimmed.contains('\t')) {
                val fields = trimmed.split('\t')
                if (fields.size >= 7) {
                    val name = fields[5].trim()
                    val value = fields[6].trim()
                    if (name.isNotEmpty() && value.isNotEmpty()) cookies[name] = value
                }
                continue
            }
            for (pair in trimmed.split(';')) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val name = pair.substring(0, eq).trim()
                val value = pair.substring(eq + 1).trim()
                if (name.isNotEmpty() && value.isNotEmpty()) cookies[name] = value
            }
        }
        return cookies
    }

    /** Exchange the session cookies for a fresh VK access token; null when VK refused. */
    private fun requestToken(cookies: Map<String, String>): String? {
        val cookieHeader = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        val request = Request.Builder()
            .url(WEB_TOKEN_URL)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "application/json, text/plain, */*")
            // VK's web-token endpoint rejects a request without the VK origin, and refuses the
            // VK ID session (type=ok_…) this request does not use.
            .header("Origin", "https://vk.com")
            .header("Referer", "https://vk.com/")
            .header("Cookie", cookieHeader)
            .get()
            .build()
        return try {
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful || body.isEmpty()) {
                    LogUtil.w(AppConfig.TAG, "CSQTT: VK web token HTTP ${response.code}")
                    return null
                }
                val json = JsonParser.parseString(body)
                if (!json.isJsonObject) return null
                val obj = json.asJsonObject
                val token = obj.getAsJsonObject("data")
                    ?.get("access_token")
                    ?.takeIf { it.isJsonPrimitive }
                    ?.asString
                if (token.isNullOrBlank()) {
                    val info = obj.get("error_info")?.takeIf { it.isJsonPrimitive }?.asString
                    LogUtil.w(AppConfig.TAG, "CSQTT: VK web token refused: ${info ?: "no access_token"}")
                    return null
                }
                token
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "CSQTT: VK web token request failed", e)
            null
        }
    }

    /**
     * The single stdin line that hands the token to the client. `main.rs` strips the
     * `VK_JS_BOOTSTRAP:` prefix, base64-decodes the rest and parses it as `{"token": …}`,
     * so the payload is base64 of that JSON (a plain JSON line is rejected with
     * "повреждены данные Auto JS"). Kept here so the format is tested without a process.
     */
    internal fun bootstrapLine(token: String): String =
        "VK_JS_BOOTSTRAP:" + base64("{\"token\":${jsonString(token)}}".toByteArray(Charsets.UTF_8))

    /** Standard base64 with padding, the alphabet the client's `STANDARD.decode` expects. */
    private fun base64(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xFF else 0
            out.append(B64[b0 shr 2])
            out.append(B64[((b0 and 0x03) shl 4) or (b1 shr 4)])
            out.append(if (i + 1 < bytes.size) B64[((b1 and 0x0F) shl 2) or (b2 shr 6)] else '=')
            out.append(if (i + 2 < bytes.size) B64[b2 and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    /** JSON string literal for [value]; tokens are base64url, but the escaping stays correct. */
    private fun jsonString(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }
}
