package com.v2ray.ang.olcrtc

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem

/**
 * Maps an OLCRTC profile to olcrtc client options and the CLI YAML config.
 *
 * olcrtc tunnels traffic through a WebRTC conference (carrier room); there is no direct
 * endpoint address. server/serverPort hold the first room URL host (or the raw room id) for
 * display only — real-ping goes through OlcTestSupport, never tcping. See docs/olcrtc/DESIGN.md.
 *
 * A profile may name several rooms as a comma-separated list: one olcrtc client process per
 * room, and the core balances traffic across their local SOCKS hops (CoreConfigManager).
 * videochannel is deliberately unsupported: it requires an external ffmpeg binary, which
 * the Android plugin does not ship.
 */
object OlcOptions {
    const val DEFAULT_AUTH = "jitsi"
    const val DEFAULT_TRANSPORT = "vp8channel"
    const val DEFAULT_DNS = "8.8.8.8:53"

    /**
     * How many rooms one profile may carry. Each room is a separate client process on its own
     * local SOCKS port, so the list is bounded; rooms past the limit are ignored.
     */
    const val MAX_ROOMS = 8

    val AUTH_PROVIDERS = listOf("jitsi", "telemost", "wbstream")
    val TRANSPORTS = listOf("datachannel", "vp8channel", "seichannel")

    // CLI defaults (session.applyVP8Defaults / applySEIDefaults); unset fields are omitted
    // from the YAML so the client applies its own defaults.
    const val DEFAULT_VP8_FPS = 30
    const val DEFAULT_VP8_BATCH = 64
    const val DEFAULT_SEI_FPS = 30
    const val DEFAULT_SEI_BATCH = 64
    const val DEFAULT_SEI_FRAG = 900
    const val DEFAULT_SEI_ACK_MS = 2000

    fun auth(profile: ProfileItem): String =
        profile.olcAuth?.takeIf { it.isNotBlank() } ?: DEFAULT_AUTH

    fun transport(profile: ProfileItem): String =
        profile.olcTransport?.takeIf { it in TRANSPORTS } ?: DEFAULT_TRANSPORT

    fun dns(profile: ProfileItem): String =
        profile.olcDns?.takeIf { it.isNotBlank() } ?: DEFAULT_DNS

    /**
     * Room list of a profile: comma- or newline-separated, trimmed, blanks dropped and
     * duplicates removed (two clients in one room fight over the same track).
     */
    fun rooms(raw: String?): List<String> =
        raw.orEmpty()
            .split(',', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    fun rooms(profile: ProfileItem): List<String> = rooms(profile.olcRoom)

    /** First room of a profile: the single endpoint a chain hop or group member uses. */
    fun room(profile: ProfileItem): String = rooms(profile).firstOrNull().orEmpty()

    /**
     * One profile copy per room, capped at [MAX_ROOMS].
     *
     * Copies differ only in `olcRoom`, so each converts to its own endpoint and outbound while
     * every other setting (key, transport, tuning) stays shared. A single-room profile is
     * returned unchanged, keeping the one-outbound path for it.
     */
    fun roomProfiles(profile: ProfileItem): List<ProfileItem> {
        val rooms = rooms(profile)
        if (rooms.size <= 1) return listOf(profile)
        return rooms.take(MAX_ROOMS).map { profile.copy(olcRoom = it) }
    }

    /** Transport payload params (docs/uri.md keys) for the fields the profile actually sets. */
    fun payloadParams(profile: ProfileItem): List<String> = when (transport(profile)) {
        "vp8channel" -> listOfNotNull(
            profile.olcVp8Fps?.let { "vp8-fps=$it" },
            profile.olcVp8Batch?.let { "vp8-batch=$it" },
        )
        "seichannel" -> listOfNotNull(
            profile.olcSeiFps?.let { "fps=$it" },
            profile.olcSeiBatch?.let { "batch=$it" },
            profile.olcSeiFrag?.let { "frag=$it" },
            profile.olcSeiAckMs?.let { "ack-ms=$it" },
        )
        else -> emptyList()
    }

    fun endpoint(profile: ProfileItem, localPort: Int): OlcEndpoint = OlcEndpoint(
        localPort = localPort,
        auth = auth(profile),
        transport = transport(profile),
        room = room(profile),
        key = profile.olcKey.orEmpty(),
        token = profile.olcToken?.takeIf { it.isNotBlank() },
        dns = dns(profile),
        vp8Fps = profile.olcVp8Fps,
        vp8Batch = profile.olcVp8Batch,
        seiFps = profile.olcSeiFps,
        seiBatch = profile.olcSeiBatch,
        seiFrag = profile.olcSeiFrag,
        seiAckMs = profile.olcSeiAckMs,
    )
}

/**
 * Renders the olcrtc CLI YAML config for one endpoint (mode cnc).
 *
 * Only [socks] on loopback is emitted; v2rayNG owns the tun device and reaches the client
 * through the local SOCKS hop. [dataDir] is required by the CLI (runtime data directory);
 * the embedded name dictionaries are used unless override files exist there. Credentials
 * stay in an app-private file and are never logged.
 */
internal object OlcConfig {

    fun render(e: OlcEndpoint, dataDir: String): String = buildString {
        appendLine("mode: cnc")
        appendLine("auth:")
        appendLine("  provider: ${yamlString(e.auth)}")
        e.token?.let { appendLine("  token: ${yamlString(it)}") }
        appendLine("room:")
        appendLine("  id: ${yamlString(e.room)}")
        appendLine("crypto:")
        appendLine("  key: ${yamlString(e.key)}")
        appendLine("net:")
        appendLine("  transport: ${yamlString(e.transport)}")
        appendLine("  dns: ${yamlString(e.dns)}")
        appendLine("socks:")
        appendLine("  host: ${yamlString(AppConfig.LOOPBACK)}")
        appendLine("  port: ${e.localPort}")
        when (e.transport) {
            "vp8channel" -> {
                if (e.vp8Fps != null || e.vp8Batch != null) {
                    appendLine("vp8:")
                    e.vp8Fps?.let { appendLine("  fps: $it") }
                    e.vp8Batch?.let { appendLine("  batch_size: $it") }
                }
            }
            "seichannel" -> {
                if (e.seiFps != null || e.seiBatch != null || e.seiFrag != null || e.seiAckMs != null) {
                    appendLine("sei:")
                    e.seiFps?.let { appendLine("  fps: $it") }
                    e.seiBatch?.let { appendLine("  batch_size: $it") }
                    e.seiFrag?.let { appendLine("  fragment_size: $it") }
                    e.seiAckMs?.let { appendLine("  ack_timeout_ms: $it") }
                }
            }
        }
        appendLine("data: ${yamlString(dataDir)}")
        appendLine("debug: false")
    }

    /** YAML double-quoted string: escape backslash, quote and control characters. */
    private fun yamlString(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when {
                c == '\\' -> sb.append("\\\\")
                c == '"' -> sb.append("\\\"")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u").append(String.format("%04X", c.code))
                else -> sb.append(c)
            }
        }
        return sb.append('"').toString()
    }
}