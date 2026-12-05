package com.v2ray.ang.csqtt

import com.google.gson.JsonParser

/**
 * Result channel shared by the captcha WebViews.
 *
 * The success token has to travel from page JavaScript to Kotlin. Instead of a
 * `addJavascriptInterface` bridge — which every frame of the page can call, including an
 * untrusted iframe embedded in an allowed VK/OK page — the injected script only writes the
 * first reported result into a page global, and Kotlin polls that global with
 * `evaluateJavascript`. JavaScript interfaces are not involved at all, so a frame cannot call
 * into the app.
 */
object CsqttCaptchaJs {
    const val SUCCESS = "success"
    const val ERROR = "error"
    const val SLIDER = "slider"
    const val CANCEL = "cancel"

    /**
     * Defines the first-report-wins sink. Prepended to every injected interceptor so the sink
     * exists even when the interceptor itself was already installed.
     */
    const val SINK_JS = """
            if (window.__csqtt_result === undefined) window.__csqtt_result = null;
            if (!window.__csqttSetResult) {
                window.__csqttSetResult = function(k, v) {
                    if (window.__csqtt_result) return;
                    window.__csqtt_result = { k: String(k), v: String(v) };
                };
            }
    """

    /** Returns the reported result as JSON, or an empty string when nothing was reported. */
    const val READ_JS =
        "(function(){var r=window.__csqtt_result;if(!r)return '';window.__csqtt_result=null;return JSON.stringify(r);})()"

    data class Result(val kind: String, val value: String)

    /**
     * Parses the value [READ_JS] produced through the `evaluateJavascript` callback: a JSON
     * string literal that contains the JSON object `{k, v}`. Returns null for an empty,
     * malformed, or unknown payload.
     */
    fun parse(raw: String?): Result? {
        if (raw.isNullOrEmpty()) return null
        val quoted = try {
            JsonParser.parseString(raw)
        } catch (e: Exception) {
            return null
        }
        if (!quoted.isJsonPrimitive || !quoted.asJsonPrimitive.isString) return null
        val payload = quoted.asString
        if (payload.isEmpty()) return null
        return try {
            val json = JsonParser.parseString(payload)
            if (!json.isJsonObject) return null
            val obj = json.asJsonObject
            val kind = obj.get("k")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            if (kind == null || kind !in KNOWN_KINDS) return null
            val value = obj.get("v")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            Result(kind, value.orEmpty())
        } catch (e: Exception) {
            null
        }
    }

    private val KNOWN_KINDS = setOf(SUCCESS, ERROR, SLIDER, CANCEL)
}
