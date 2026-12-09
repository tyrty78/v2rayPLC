package com.v2ray.ang.openflux

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.fmt.FmtBase

/**
 * Parses and builds OpenFlux deep links:
 *
 *   openflux://<transport>?url=<percent-encoded carrier URL>[&key=<percent-encoded secret>]#<remarks>
 *
 * `<transport>` is one of [OfOptions.TRANSPORTS] (OpenFlux's own `--transport` values); an
 * unknown carrier is rejected so a typo fails at import instead of at connect. `url` is
 * required and carries the carrier resource (a Telemost link, a document URL, a Mail.ru
 * weblink, a Cups room list, or `host:port` for the direct carrier); `key` is the optional
 * session secret shared with the exit node. Unknown query parameters are ignored (forward
 * compatibility), and both peers must share the same secret.
 *
 * toUri returns everything AFTER the scheme; EConfigType.OPENFLUX.protocolScheme
 * ("openflux://") is prepended by AngConfigManager.shareConfig (the standard non-naive
 * pattern, as for olcrtc/trusttunnel).
 *
 * The percent codec is a private pure-Kotlin helper so the format is JVM-testable and free of
 * android.net.Uri / URLEncoder plus-sign quirks.
 */
object OfFmt : FmtBase() {

    fun parse(str: String): ProfileItem? {
        if (!str.startsWith(AppConfig.OPENFLUX, ignoreCase = true)) return null
        val rest = str.substring(AppConfig.OPENFLUX.length).trim()
        if (rest.isEmpty()) return null

        val q = rest.indexOf('?')
        val transport = decodeField(if (q >= 0) rest.substring(0, q) else rest).trim()
        if (transport !in OfOptions.TRANSPORTS) return null

        var query = if (q >= 0) rest.substring(q + 1) else ""
        var remarks: String? = null
        val hash = query.indexOf('#')
        if (hash >= 0) {
            remarks = decodeField(query.substring(hash + 1))
            query = query.substring(0, hash)
        }

        val params = mutableMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            params[decodeField(pair.substring(0, eq))] = decodeField(pair.substring(eq + 1))
        }

        val url = params["url"]?.trim().orEmpty()
        if (url.isEmpty()) return null
        val key = params["key"]?.takeIf { it.isNotBlank() }

        val config = ProfileItem.create(EConfigType.OPENFLUX)
        config.remarks = remarks?.takeIf { it.isNotBlank() }
            ?: OfOptions.displayServer(transport, url)
        config.ofTransport = transport
        config.ofUrl = url
        config.ofKey = key
        config.server = OfOptions.displayServer(transport, url)
        config.serverPort = "443"
        return config
    }

    fun toUri(config: ProfileItem): String {
        val transport = OfOptions.transport(config)
        val url = OfOptions.url(config)
        val sb = StringBuilder()
        sb.append(encodeField(transport))
        sb.append("?url=").append(encodeField(url))
        OfOptions.key(config)?.let { sb.append("&key=").append(encodeField(it)) }
        val remarks = config.remarks.orEmpty()
        if (remarks.isNotBlank()) sb.append('#').append(encodeField(remarks))
        return sb.toString()
    }

    /** Percent-encode everything outside RFC 3986's unreserved set. */
    internal fun encodeField(value: String): String {
        val sb = StringBuilder()
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt() and 0xFF
            val ch = c.toChar()
            if (ch.isLetterOrDigit() && c < 0x80 || ch == '-' || ch == '.' || ch == '_' || ch == '~') {
                sb.append(ch)
            } else {
                sb.append('%').append(HEX[c shr 4]).append(HEX[c and 0x0F])
            }
        }
        return sb.toString()
    }

    /** Decode %XX escapes; a literal '+' stays '+', a malformed escape is kept verbatim. */
    internal fun decodeField(value: String): String {
        if (value.indexOf('%') < 0) return value
        val out = java.io.ByteArrayOutputStream()
        val bytes = value.toByteArray(Charsets.UTF_8)
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            if (b == '%'.code && i + 2 < bytes.size) {
                val hi = hexValue(bytes[i + 1].toInt() and 0xFF)
                val lo = hexValue(bytes[i + 2].toInt() and 0xFF)
                if (hi >= 0 && lo >= 0) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            out.write(b)
            i++
        }
        return out.toByteArray().toString(Charsets.UTF_8)
    }

    private fun hexValue(c: Int): Int = when {
        c >= '0'.code && c <= '9'.code -> c - '0'.code
        c >= 'a'.code && c <= 'f'.code -> c - 'a'.code + 10
        c >= 'A'.code && c <= 'F'.code -> c - 'A'.code + 10
        else -> -1
    }

    private val HEX = "0123456789ABCDEF".toCharArray()
}
