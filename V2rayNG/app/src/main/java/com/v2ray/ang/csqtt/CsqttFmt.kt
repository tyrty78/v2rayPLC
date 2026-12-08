package com.v2ray.ang.csqtt

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.fmt.FmtBase

/**
 * Parses and builds csqtt deep links:
 *
 *   csqtt://<peer>?vk=<hashes>&session=<cookies|token>&pw=<password>&turn=<host>&port=<port>
 *           &n=<workers>&obfs=<mode>&tt=<transport>&srtp=<mode>&fp=<fingerprint>&cids=<ids>
 *           &captcha=<mode>&auth=<mode>&gen=<id>&salt=<salt>&ctips=<ips>#<remarks>
 *
 * peer is the csqtt server address:port. vk (VK call hashes) and pw (tunnel password) are
 * required secrets carried in the link (like olcKey); session carries VK cookies or an
 * access token instead of guest hashes — VK disabled anonymous joins, so a link may provide
 * that instead of vk. Unknown query keys are ignored for forward compatibility; a missing
 * peer/pw, and a link with neither vk nor session, is rejected. Fields are percent-encoded so
 * delimiters round-trip symmetrically; decoding accepts both encoded and raw forms.
 *
 * toUri returns everything AFTER the scheme; EConfigType.CSQTT.protocolScheme ("csqtt://")
 * is prepended by AngConfigManager.shareConfig (standard non-naive pattern).
 *
 * The percent codec is a private pure-Kotlin helper so the format is JVM-testable and
 * independent of android.net.Uri / URLEncoder plus-sign quirks.
 */
object CsqttFmt : FmtBase() {

    fun parse(str: String): ProfileItem? {
        if (!str.startsWith(AppConfig.CSQTT, ignoreCase = true)) return null
        val rest = str.substring(AppConfig.CSQTT.length).trim()
        if (rest.isEmpty()) return null

        val hash = rest.indexOf('#')
        val remarks = if (hash >= 0) decodeField(rest.substring(hash + 1)).takeIf { it.isNotBlank() } else null
        val beforeHash = if (hash >= 0) rest.substring(0, hash) else rest

        val q = beforeHash.indexOf('?')
        val peer = decodeField(if (q >= 0) beforeHash.substring(0, q) else beforeHash).trim()
        if (peer.isEmpty()) return null
        val queryStr = if (q >= 0) beforeHash.substring(q + 1) else ""

        val params = mutableMapOf<String, String>()
        if (queryStr.isNotEmpty()) {
            for (kv in queryStr.split('&')) {
                if (kv.isEmpty()) continue
                val eq = kv.indexOf('=')
                if (eq <= 0) continue
                params[kv.substring(0, eq)] = decodeField(kv.substring(eq + 1))
            }
        }

        val vk = params["vk"]?.trim().orEmpty()
        val session = params["session"]?.trim().orEmpty()
        val pw = params["pw"].orEmpty()
        if ((vk.isEmpty() && session.isEmpty()) || pw.isEmpty()) return null

        val config = ProfileItem.create(EConfigType.CSQTT)
        config.remarks = remarks ?: peer
        config.csqttPeer = peer
        config.csqttVkHashes = vk.takeIf { it.isNotEmpty() }
        config.csqttVkSession = session.takeIf { it.isNotEmpty() }
        config.csqttPassword = pw
        config.csqttTurn = params["turn"]?.takeIf { it.isNotBlank() }
        config.csqttTurnPort = params["port"]?.takeIf { it.isNotBlank() }
        config.csqttCustomTurnIps = params["ctips"]?.takeIf { it.isNotBlank() }
        // A deep link is untrusted input: drop non-positive counts and cap the value.
        config.csqttWorkers = params["n"]?.toIntOrNull()?.takeIf { it > 0 }?.coerceAtMost(CsqttOptions.MAX_WORKERS)
        config.csqttObfs = params["obfs"]?.takeIf { it.isNotBlank() }
        config.csqttTurnTransport = params["tt"]?.takeIf { it.isNotBlank() }
        config.csqttSrtpMode = params["srtp"]?.takeIf { it.isNotBlank() }
        config.csqttFingerprint = params["fp"]?.takeIf { it.isNotBlank() }
        config.csqttClientIds = params["cids"]?.takeIf { it.isNotBlank() }
        config.csqttCaptchaMode = params["captcha"]?.takeIf { it.isNotBlank() }
        config.csqttVkAuthMode = params["auth"]?.takeIf { it.isNotBlank() }
        config.csqttGeneration = params["gen"]?.toLongOrNull()
        config.csqttSalt = params["salt"]?.takeIf { it.isNotBlank() }

        // Display / list identity only: the peer host and port.
        config.server = peer.substringBeforeLast(':', peer)
        config.serverPort = peer.substringAfterLast(':', "46000")
        return config
    }

    fun toUri(config: ProfileItem): String {
        val peer = CsqttOptions.peer(config).takeIf { it.isNotEmpty() } ?: return ""
        val vk = CsqttOptions.vkHashes(config)
        val session = CsqttOptions.vkSession(config)
        // Either guest hashes or an account session makes the endpoint addressable.
        if (vk.isEmpty() && session.isEmpty()) return ""
        val pw = CsqttOptions.password(config).takeIf { it.isNotEmpty() } ?: return ""

        val params = buildList {
            if (vk.isNotEmpty()) add("vk=" + encodeField(vk))
            if (session.isNotEmpty()) add("session=" + encodeField(session))
            add("pw=" + encodeField(pw))
            config.csqttTurn?.takeIf { it.isNotBlank() }?.let { add("turn=" + encodeField(it)) }
            config.csqttTurnPort?.takeIf { it.isNotBlank() }?.let { add("port=" + encodeField(it)) }
            config.csqttCustomTurnIps?.takeIf { it.isNotBlank() }?.let { add("ctips=" + encodeField(it)) }
            config.csqttWorkers?.let { add("n=$it") }
            config.csqttObfs?.takeIf { it.isNotBlank() }?.let { add("obfs=" + encodeField(it)) }
            config.csqttTurnTransport?.takeIf { it.isNotBlank() }?.let { add("tt=" + encodeField(it)) }
            config.csqttSrtpMode?.takeIf { it.isNotBlank() }?.let { add("srtp=" + encodeField(it)) }
            config.csqttFingerprint?.takeIf { it.isNotBlank() }?.let { add("fp=" + encodeField(it)) }
            config.csqttClientIds?.takeIf { it.isNotBlank() }?.let { add("cids=" + encodeField(it)) }
            config.csqttCaptchaMode?.takeIf { it.isNotBlank() }?.let { add("captcha=" + encodeField(it)) }
            config.csqttVkAuthMode?.takeIf { it.isNotBlank() }?.let { add("auth=" + encodeField(it)) }
            config.csqttGeneration?.let { add("gen=$it") }
            config.csqttSalt?.takeIf { it.isNotBlank() }?.let { add("salt=" + encodeField(it)) }
        }

        return buildString {
            append(encodeField(peer))
            append('?').append(params.joinToString("&"))
            config.remarks.takeIf { it.isNotBlank() && it != peer }?.let {
                append('#').append(encodeField(it))
            }
        }
    }

    //region percent codec (pure Kotlin, JVM-testable)

    /** Encode only characters that would break the URI grammar (plus '%' and controls). */
    private fun encodeField(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            if (c in RESERVED || c < 0x20) {
                sb.append('%').append(HEX[c shr 4]).append(HEX[c and 0x0F])
            } else {
                sb.append(c.toChar())
            }
        }
        return sb.toString()
    }

    private val RESERVED = "%?< >@#$&=".map { it.code }.toSet()
    private const val HEX = "0123456789ABCDEF"

    /** Decode %XX sequences (UTF-8); malformed sequences are kept verbatim. */
    private fun decodeField(s: String): String {
        if ('%' !in s) return s
        val out = StringBuilder()
        val bytes = java.io.ByteArrayOutputStream()
        fun flush() {
            if (bytes.size() > 0) {
                out.append(bytes.toString(Charsets.UTF_8))
                bytes.reset()
            }
        }
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val hi = HEX.indexOf(s[i + 1])
                val lo = HEX.indexOf(s[i + 2])
                if (hi >= 0 && lo >= 0) {
                    bytes.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            flush()
            out.append(c)
            i++
        }
        flush()
        return out.toString()
    }

    //endregion
}