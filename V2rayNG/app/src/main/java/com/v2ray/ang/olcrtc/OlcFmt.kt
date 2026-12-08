package com.v2ray.ang.olcrtc

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.fmt.FmtBase

/**
 * Parses and builds olcrtc deep links (olcrtc/docs/uri.md):
 *
 *   olcrtc://<Auth>?<Transport><key=value&...>@<RoomID>#<EncryptionKey>$<MIMO>
 *
 * The transport payload block is optional. Fields are separated by the first occurrence of
 * each delimiter (? @ # $) in order; the payload sits between < and >. Unknown payload keys
 * are ignored (forward compatibility); known keys with non-integer values, an unknown or
 * unsupported transport (videochannel needs ffmpeg, absent on Android), a missing
 * auth/room/key or a non-64-hex key are rejected. Auth provider names are accepted verbatim
 * so future carriers import cleanly; the CLI validates them at runtime.
 *
 * olcbox emits raw fields; this codec additionally percent-encodes the delimiter set and '%'
 * itself so fields containing them round-trip symmetrically. Decoding accepts both forms.
 *
 * toUri returns everything AFTER the scheme; EConfigType.OLCRTC.protocolScheme ("olcrtc://")
 * is prepended by AngConfigManager.shareConfig (standard non-naive pattern).
 *
 * The percent codec is a private pure-Kotlin helper so the format is JVM-testable and
 * independent of android.net.Uri / URLEncoder plus-sign quirks.
 */
object OlcFmt : FmtBase() {

    private const val KEY_REGEX = "[0-9a-fA-F]{64}"

    fun parse(str: String): ProfileItem? {
        if (!str.startsWith(AppConfig.OLCRTC, ignoreCase = true)) return null
        val rest = str.substring(AppConfig.OLCRTC.length).trim()

        val q = rest.indexOf('?')
        if (q <= 0) return null
        val auth = decodeField(rest.substring(0, q))
        if (auth.isBlank()) return null

        val afterQ = rest.substring(q + 1)
        val at = afterQ.indexOf('@')
        if (at <= 0) return null
        val transportPart = afterQ.substring(0, at)
        val afterAt = afterQ.substring(at + 1)

        val hash = afterAt.indexOf('#')
        if (hash <= 0) return null
        val room = decodeField(afterAt.substring(0, hash))
        val afterHash = afterAt.substring(hash + 1)

        val dollar = afterHash.indexOf('$')
        val key = decodeField(if (dollar >= 0) afterHash.substring(0, dollar) else afterHash)
        val remarks = if (dollar >= 0) decodeField(afterHash.substring(dollar + 1)) else null

        val lt = transportPart.indexOf('<')
        val transport = (if (lt >= 0) transportPart.substring(0, lt) else transportPart).trim()
        if (transport !in OlcOptions.TRANSPORTS) return null
        val params = mutableMapOf<String, String>()
        if (lt >= 0) {
            val gt = transportPart.indexOf('>', lt + 1)
            if (gt != transportPart.length - 1) return null
            val payload = transportPart.substring(lt + 1, gt)
            if (payload.isNotEmpty()) {
                for (kv in payload.split('&')) {
                    val eq = kv.indexOf('=')
                    if (eq <= 0) return null
                    params[kv.substring(0, eq)] = kv.substring(eq + 1)
                }
            }
        }

        if (room.isBlank() || !key.matches(Regex(KEY_REGEX))) return null

        fun intParam(name: String): Int? {
            val raw = params[name] ?: return null
            return raw.toIntOrNull() ?: throw NumberFormatException(name)
        }

        val config = ProfileItem.create(EConfigType.OLCRTC)
        try {
            config.olcVp8Fps = intParam("vp8-fps")
            config.olcVp8Batch = intParam("vp8-batch")
            config.olcSeiFps = intParam("fps")
            config.olcSeiBatch = intParam("batch")
            config.olcSeiFrag = intParam("frag")
            config.olcSeiAckMs = intParam("ack-ms")
        } catch (_: NumberFormatException) {
            return null
        }
        config.remarks = remarks?.takeIf { it.isNotBlank() } ?: room
        config.olcAuth = auth
        config.olcTransport = transport
        config.olcRoom = room
        config.olcKey = key
        config.server = displayServer(room)
        config.serverPort = "443"
        return config
    }

    fun toUri(config: ProfileItem): String {
        val auth = config.olcAuth?.takeIf { it.isNotBlank() } ?: return ""
        val room = config.olcRoom?.takeIf { it.isNotBlank() } ?: return ""
        val key = config.olcKey?.takeIf { it.isNotBlank() } ?: return ""
        val transport = OlcOptions.transport(config)

        return buildString {
            append(encodeField(auth))
            append('?')
            append(transport)
            val params = OlcOptions.payloadParams(config)
            if (params.isNotEmpty()) {
                append('<').append(params.joinToString("&")).append('>')
            }
            append('@').append(encodeField(room))
            append('#').append(encodeField(key))
            config.remarks.takeIf { it.isNotBlank() && it != room }?.let {
                append('$').append(encodeField(it))
            }
        }
    }

    /**
     * Display identity of a room list for `server` (the profile list shows it): the first
     * room's URL host when parseable, else its raw room id.
     *
     * Only identity — the endpoint is [ProfileItem.olcRoom], which may list several rooms.
     */
    fun displayServer(room: String?): String? {
        val firstRoom = OlcOptions.rooms(room).firstOrNull() ?: return null
        return roomHost(firstRoom) ?: firstRoom
    }

    /** Host of an http(s) room URL, or null when the room id is not a URL. */
    private fun roomHost(room: String): String? {
        if (!room.startsWith("http://", true) && !room.startsWith("https://", true)) return null
        val rest = room.substringAfter("://")
        val host = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        return host.takeIf { it.isNotBlank() }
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

    private val RESERVED = "%?< >@#$".map { it.code }.toSet()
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
            // Literal chars (incl. surrogate pairs) stay intact; only %XX runs are decoded.
            flush()
            out.append(c)
            i++
        }
        flush()
        return out.toString()
    }

    //endregion
}