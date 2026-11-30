package com.v2ray.ang.trusttunnel

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.fmt.FmtBase
import java.io.ByteArrayOutputStream

/**
 * Parses and builds TrustTunnel deep links: tt://?<base64url-no-pad TLV>.
 *
 * Wire format follows TrustTunnel DEEP_LINK.md (status version 2): Tag and Length are TLS
 * varints (RFC 9000 §16); tags 0x00..0x10 as specified. Unknown tags are ignored, duplicates
 * (except 0x02 addresses) are last-wins, version > 2 / unknown tls_profile / non-https
 * subscription_url are rejected. Required hostname/addresses/username/password are enforced
 * unless subscription_url is present.
 *
 * toUri returns the QUERY part ("?<payload>") only; EConfigType.TRUSTTUNNEL.protocolScheme
 * ("tt://") is prepended by AngConfigManager.shareConfig (standard non-naive pattern).
 *
 * The base64url / standard-base64 and TLS-varint codecs are private pure-Kotlin helpers so the
 * format is JVM-testable and independent of android.util.Base64 / desugaring (minSdk 24).
 */
object TtFmt : FmtBase() {

    private const val MAX_VERSION = 2L

    private const val B64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private const val B64STD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    val TLS_PROFILES = listOf("chrome", "chrome_canary", "safari", "firefox", "okhttp", "openssl", "boringssl")

    fun parse(str: String): ProfileItem? {
        if (!str.startsWith(AppConfig.TRUSTTUNNEL, ignoreCase = true)) return null
        val rest = str.substring(AppConfig.TRUSTTUNNEL.length).removePrefix("?").substringBefore('#').trim()
        val payload = b64Decode(rest, B64URL) ?: return null
        return parsePayload(payload)
    }

    private fun parsePayload(payload: ByteArray): ProfileItem? {
        val r = Reader(payload)
        var version = 0L
        var hostname: String? = null
        val addresses = mutableListOf<String>()
        var customSni: String? = null
        var hasIpv6: Boolean? = null
        var username: String? = null
        var password: String? = null
        var skipVerification: Boolean? = null
        var certificatePem: String? = null
        var upstreamProtocol: String? = null
        var antiDpi: Boolean? = null
        var clientRandom: String? = null
        var name: String? = null
        var dnsUpstreams: List<String>? = null
        var subscriptionUrl: String? = null
        var clientRandomAuthKey: String? = null
        var tlsProfile: String? = null

        while (r.pos < payload.size) {
            val tag = r.varint() ?: return null
            val len = r.varint() ?: return null
            if (len < 0 || len > (payload.size - r.pos).toLong()) return null
            val value = payload.copyOfRange(r.pos, r.pos + len.toInt())
            r.pos += len.toInt()
            when (tag) {
                0x00L -> { version = readVarInt(value) ?: return null; if (version > MAX_VERSION) return null }
                0x01L -> hostname = value.toString(Charsets.UTF_8)
                0x02L -> addresses.add(value.toString(Charsets.UTF_8))
                0x03L -> customSni = value.toString(Charsets.UTF_8)
                0x04L -> hasIpv6 = readBool(value) ?: return null
                0x05L -> username = value.toString(Charsets.UTF_8)
                0x06L -> password = value.toString(Charsets.UTF_8)
                0x07L -> skipVerification = readBool(value) ?: return null
                0x08L -> certificatePem = derToPem(value) ?: return null
                0x09L -> upstreamProtocol = when (readByte(value)) { 1 -> "http2"; 2 -> "http3"; else -> return null }
                0x0AL -> antiDpi = readBool(value) ?: return null
                0x0BL -> clientRandom = value.toString(Charsets.UTF_8)
                0x0CL -> name = value.toString(Charsets.UTF_8)
                0x0DL -> dnsUpstreams = readStringArray(value) ?: return null
                0x0EL -> {
                    val url = value.toString(Charsets.UTF_8)
                    if (!url.startsWith("https://")) return null
                    subscriptionUrl = url
                }
                0x0FL -> clientRandomAuthKey = value.toString(Charsets.UTF_8)
                0x10L -> {
                    val idx = readByte(value) ?: return null
                    if (idx < 0 || idx >= TLS_PROFILES.size) return null
                    tlsProfile = TLS_PROFILES[idx]
                }
                else -> { /* unknown tag: ignore for forward compatibility */ }
            }
        }

        if (subscriptionUrl == null) {
            if (hostname == null || addresses.isEmpty() || username == null || password == null) return null
        }

        val config = ProfileItem.create(EConfigType.TRUSTTUNNEL)
        config.remarks = name ?: "none"
        config.ttHostname = hostname
        config.ttAddresses = addresses.joinToString(",")
        config.ttCustomSni = customSni
        config.ttHasIpv6 = hasIpv6
        config.username = username
        config.password = password
        config.ttSkipVerification = skipVerification
        config.ttCertificate = certificatePem
        config.ttUpstreamProtocol = upstreamProtocol
        config.ttAntiDpi = antiDpi
        config.ttClientRandom = clientRandom
        config.ttDnsUpstreams = dnsUpstreams?.joinToString(",")
        config.ttSubscriptionUrl = subscriptionUrl
        config.ttClientRandomAuthKey = clientRandomAuthKey
        config.ttTlsProfile = tlsProfile
        addresses.firstOrNull()?.let { addr ->
            val (host, port) = splitAddress(addr)
            config.server = host
            config.serverPort = port
        }
        return config
    }

    fun toUri(config: ProfileItem): String {
        val out = ByteArrayOutputStream()
        fun put(tag: Int, value: ByteArray) {
            out.write(varint(tag.toLong()))
            out.write(varint(value.size.toLong()))
            out.write(value)
        }
        fun putStr(tag: Int, s: String) = put(tag, s.toByteArray(Charsets.UTF_8))
        fun putBool(tag: Int, b: Boolean) = put(tag, byteArrayOf(if (b) 1 else 0))

        put(0x00, varint(2)) // encoders MUST emit version = 2
        config.ttHostname?.takeIf { it.isNotBlank() }?.let { putStr(0x01, it) }
        TtOptions.addresses(config).forEach { putStr(0x02, it) }
        config.ttCustomSni?.takeIf { it.isNotBlank() }?.let { putStr(0x03, it) }
        config.ttHasIpv6?.let { putBool(0x04, it) }
        config.username?.let { putStr(0x05, it) }
        config.password?.let { putStr(0x06, it) }
        config.ttSkipVerification?.let { putBool(0x07, it) }
        config.ttCertificate?.takeIf { it.isNotBlank() }?.let { pem -> pemToDer(pem)?.let { put(0x08, it) } }
        config.ttUpstreamProtocol?.let { p -> if (p == "http3") put(0x09, byteArrayOf(2)) else if (p == "http2") put(0x09, byteArrayOf(1)) }
        config.ttAntiDpi?.let { putBool(0x0A, it) }
        config.ttClientRandom?.takeIf { it.isNotBlank() }?.let { putStr(0x0B, it) }
        config.remarks.takeIf { it.isNotBlank() }?.let { putStr(0x0C, it) }
        TtOptions.dnsUpstreams(config).takeIf { it.isNotEmpty() }?.let { put(0x0D, stringArray(it)) }
        config.ttSubscriptionUrl?.takeIf { it.isNotBlank() }?.let { putStr(0x0E, it) }
        config.ttClientRandomAuthKey?.takeIf { it.isNotBlank() }?.let { putStr(0x0F, it) }
        config.ttTlsProfile?.let { n -> TLS_PROFILES.indexOf(n).takeIf { it >= 0 }?.let { put(0x10, byteArrayOf(it.toByte())) } }

        return "?" + b64Encode(out.toByteArray(), B64URL, pad = false)
    }

    //region wire helpers

    private class Reader(val data: ByteArray) {
        var pos = 0
        fun varint(): Long? {
            if (pos >= data.size) return null
            val first = data[pos].toInt() and 0xFF
            val len = 1 shl (first shr 6)
            if (pos + len > data.size) return null
            var v = (first and 0x3F).toLong()
            for (k in 1 until len) v = (v shl 8) or (data[pos + k].toInt() and 0xFF).toLong()
            pos += len
            return v
        }
    }

    private fun varint(n: Long): ByteArray {
        require(n >= 0)
        return when {
            n < 64 -> byteArrayOf(n.toByte())
            n < 16384 -> byteArrayOf((0x40L or (n shr 8)).toByte(), (n and 0xFF).toByte())
            n < 1073741824 -> byteArrayOf(
                (0x80L or (n shr 24)).toByte(), ((n shr 16) and 0xFF).toByte(),
                ((n shr 8) and 0xFF).toByte(), (n and 0xFF).toByte()
            )
            else -> ByteArray(8) { k ->
                val shift = 56 - 8 * k
                val b = ((n shr shift) and 0xFF).toByte()
                if (k == 0) (0xC0 or (b.toInt() and 0x3F)).toByte() else b
            }
        }
    }

    private fun readVarInt(value: ByteArray): Long? = Reader(value).varint()

    private fun readByte(value: ByteArray): Int? = if (value.size == 1) value[0].toInt() and 0xFF else null

    private fun readBool(value: ByteArray): Boolean? = when {
        value.size != 1 -> null
        value[0].toInt() == 0 -> false
        value[0].toInt() == 1 -> true
        else -> null
    }

    private fun readStringArray(value: ByteArray): List<String>? {
        val r = Reader(value)
        val items = mutableListOf<String>()
        while (r.pos < value.size) {
            val len = r.varint() ?: return null
            if (len < 0 || len > (value.size - r.pos).toLong()) return null
            items.add(value.copyOfRange(r.pos, r.pos + len.toInt()).toString(Charsets.UTF_8))
            r.pos += len.toInt()
        }
        return items
    }

    private fun stringArray(items: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        for (item in items) {
            val bytes = item.toByteArray(Charsets.UTF_8)
            out.write(varint(bytes.size.toLong()))
            out.write(bytes)
        }
        return out.toByteArray()
    }

    private fun splitAddress(addr: String): Pair<String, String> {
        val a = addr.trim()
        if (a.startsWith("[")) {
            val close = a.indexOf(']')
            if (close > 0) {
                val host = a.substring(0, close + 1)
                val port = if (close + 1 < a.length && a[close + 1] == ':') a.substring(close + 2) else ""
                return host to port.ifEmpty { "443" }
            }
        }
        val idx = a.lastIndexOf(':')
        return if (idx > 0) a.substring(0, idx) to a.substring(idx + 1).ifEmpty { "443" } else a to "443"
    }

    //endregion

    //region DER <-> PEM

    internal fun derToPem(der: ByteArray): String? {
        if (der.isEmpty()) return null
        val sb = StringBuilder()
        var i = 0
        while (i < der.size) {
            if (der[i] != 0x30.toByte() || i + 1 >= der.size) return null
            val l0 = der[i + 1].toInt() and 0xFF
            val headerLen: Int
            val contentLen: Int
            if (l0 < 0x80) {
                headerLen = 2
                contentLen = l0
            } else {
                val n = l0 and 0x7F
                if (n == 0 || n > 4 || i + 2 + n > der.size) return null
                var len = 0
                for (k in 0 until n) len = (len shl 8) or (der[i + 2 + k].toInt() and 0xFF)
                headerLen = 2 + n
                contentLen = len
            }
            val total = headerLen + contentLen
            if (total <= 0 || i + total > der.size) return null
            sb.append("-----BEGIN CERTIFICATE-----\n")
            sb.append(b64Encode(der.copyOfRange(i, i + total), B64STD, pad = true).chunked(64).joinToString("\n"))
            sb.append("\n-----END CERTIFICATE-----\n")
            i += total
        }
        return sb.toString()
    }

    private fun pemToDer(pem: String): ByteArray? {
        val out = ByteArrayOutputStream()
        val regex = Regex("-----BEGIN CERTIFICATE-----([\\s\\S]*?)-----END CERTIFICATE-----")
        var found = false
        for (match in regex.findAll(pem)) {
            val body = match.groupValues[1].replace(Regex("\\s"), "")
            val der = b64Decode(body, B64STD) ?: return null
            out.write(der)
            found = true
        }
        return if (found) out.toByteArray() else null
    }

    //endregion

    //region base64 (pure Kotlin, JVM-testable, no android.util / desugar dependency)

    private fun b64Encode(data: ByteArray, alphabet: String, pad: Boolean): String {
        val sb = StringBuilder()
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val b1 = if (i + 1 < data.size) data[i + 1].toInt() and 0xFF else -1
            val b2 = if (i + 2 < data.size) data[i + 2].toInt() and 0xFF else -1
            sb.append(alphabet[b0 shr 2])
            sb.append(alphabet[((b0 and 0x03) shl 4) or (if (b1 >= 0) b1 shr 4 else 0)])
            if (b1 >= 0) sb.append(alphabet[((b1 and 0x0F) shl 2) or (if (b2 >= 0) b2 shr 6 else 0)]) else if (pad) sb.append('=')
            if (b2 >= 0) sb.append(alphabet[b2 and 0x3F]) else if (pad) sb.append('=')
            i += 3
        }
        return sb.toString()
    }

    private fun b64Decode(text: String, alphabet: String): ByteArray? {
        val out = ByteArrayOutputStream()
        var buf = 0
        var bits = 0
        for (c in text) {
            if (c == '=' || c.isWhitespace()) continue
            val v = alphabet.indexOf(c)
            if (v < 0) return null
            buf = (buf shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buf shr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    //endregion
}