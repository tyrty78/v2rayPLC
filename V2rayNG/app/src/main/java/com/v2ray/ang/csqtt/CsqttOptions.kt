package com.v2ray.ang.csqtt

import com.v2ray.ang.dto.entities.ProfileItem

/**
 * One csqtt tunnel endpoint (a VK-call TURN/RTP tunnel). Unlike olcrtc/trusttunnel, csqtt
 * is a packet-level tunnel: it owns the TUN device (fd handed over an abstract UDS) rather
 * than exposing a local SOCKS hop. [vkHashes] and [password] carry secrets and must never
 * be logged (AGENTS.md secret-redaction rule).
 */
data class CsqttEndpoint(
    val peer: String,
    val vkHashes: String,
    val password: String,
    /** VK cookies or an access token, as the profile carries it ([CsqttVkSession] resolves it). */
    val vkSession: String? = null,
    /** Resolved VK access token; non-null means the client runs its account (auto JS) path. */
    val vkToken: String? = null,
    val turn: String? = null,
    val turnPort: String? = null,
    val customTurnIps: String? = null,
    val workers: Int = CsqttOptions.DEFAULT_WORKERS,
    val obfs: String = CsqttOptions.DEFAULT_OBFS,
    val turnTransport: String = CsqttOptions.DEFAULT_TURN_TRANSPORT,
    val srtpMode: String = CsqttOptions.DEFAULT_SRTP_MODE,
    val fingerprint: String = CsqttOptions.DEFAULT_FINGERPRINT,
    val clientIds: String = CsqttOptions.DEFAULT_CLIENT_IDS,
    val captchaMode: String = CsqttOptions.DEFAULT_CAPTCHA_MODE,
    val vkAuthMode: String = CsqttOptions.DEFAULT_VK_AUTH_MODE,
    val generation: Long? = null,
    val salt: String? = null,
)

/**
 * Maps a CSQTT profile to csqtt client CLI arguments and environment.
 *
 * csqtt tunnels raw IP packets through a VK-call TURN/RTP conference; the peer is the
 * csqtt server address:port. The client runs in TUN mode (--tun-uds): v2rayNG hands it the
 * VPN TUN fd over an abstract Unix socket, so Xray/hev do not read the TUN for this profile.
 * The password is passed via the CSQTT_PASSWORD environment variable (never on the command
 * line, never logged). See docs/csqtt/DESIGN.md.
 */
object CsqttOptions {
    const val DEFAULT_WORKERS = 18

    /**
     * Upper bound for the client's worker count. The client spreads the tunnel over this many
     * carrier workers, so an imported deep link is capped instead of asking for an unbounded
     * number of threads and sockets.
     */
    const val MAX_WORKERS = 64

    const val DEFAULT_OBFS = "unified"
    const val DEFAULT_TURN_TRANSPORT = "udp"
    const val DEFAULT_SRTP_MODE = "auto"
    const val DEFAULT_FINGERPRINT = "firefox"
    const val DEFAULT_CLIENT_IDS = "8202606,6287487"
    const val DEFAULT_CAPTCHA_MODE = "auto"
    const val DEFAULT_VK_AUTH_MODE = "vkcalls"

    /**
     * Account path: the client creates its own call from [CsqttEndpoint.vkToken] and takes
     * TURN credentials per worker from it. Required since VK disabled anonymous joins
     * (`error_code=960 Call requires auth`), which is why it also changes the hash mode.
     */
    const val VK_AUTH_MODE_AUTO_JS = "auto_js"
    const val VK_HASH_MODE_MANUAL = "manual"
    const val VK_HASH_MODE_AUTO_JS = "auto_js"

    /** Abstract UDS name used to hand the TUN fd to the client (both sides controlled here). */
    const val TUN_UDS_NAME = "v2rayng_csqtt_tun"

    val TURN_TRANSPORTS = listOf("udp", "tcp_tls")
    val SRTP_MODES = listOf("auto", "wrap-srtp", "dtls-srtp")
    val OBFS_MODES = listOf("unified", "none")
    val FINGERPRINTS = listOf("chrome", "edge", "firefox", "opera", "safari")
    val CAPTCHA_MODES = listOf("auto", "rjs", "wv")
    val VK_AUTH_MODES = listOf("vkcalls", "legacy", VK_AUTH_MODE_AUTO_JS)

    fun peer(profile: ProfileItem): String = profile.csqttPeer.orEmpty().trim()

    /**
     * Splits a peer endpoint into host and port, or returns null when it is not host:port.
     * The editor carries this endpoint in one field, and a profile's address/port (the list
     * caption) are derived from it rather than typed a second time.
     */
    fun splitPeer(peer: String): Pair<String, String>? {
        val text = peer.trim()
        val separator = text.lastIndexOf(':')
        if (separator <= 0 || separator == text.lastIndex) return null
        val host = text.substring(0, separator).trim()
        val port = text.substring(separator + 1).trim()
        val portNumber = port.toIntOrNull() ?: return null
        if (host.isEmpty() || portNumber !in 1..65535) return null
        return host to portNumber.toString()
    }
    fun vkHashes(profile: ProfileItem): String = profile.csqttVkHashes.orEmpty().trim()
    fun vkSession(profile: ProfileItem): String = profile.csqttVkSession.orEmpty().trim()
    fun password(profile: ProfileItem): String = profile.csqttPassword.orEmpty()

    fun workers(profile: ProfileItem): Int = clampWorkers(profile.csqttWorkers)

    /**
     * Bounds a worker count that came from a deep link or the editor. Missing and non-positive
     * values fall back to [DEFAULT_WORKERS]; larger values are capped at [MAX_WORKERS].
     */
    fun clampWorkers(value: Int?): Int = when {
        value == null || value <= 0 -> DEFAULT_WORKERS
        else -> value.coerceAtMost(MAX_WORKERS)
    }

    fun obfs(profile: ProfileItem): String =
        profile.csqttObfs?.takeIf { it in OBFS_MODES } ?: DEFAULT_OBFS

    fun turnTransport(profile: ProfileItem): String =
        profile.csqttTurnTransport?.takeIf { it in TURN_TRANSPORTS } ?: DEFAULT_TURN_TRANSPORT

    fun srtpMode(profile: ProfileItem): String =
        profile.csqttSrtpMode?.takeIf { it in SRTP_MODES } ?: DEFAULT_SRTP_MODE

    fun fingerprint(profile: ProfileItem): String =
        profile.csqttFingerprint?.takeIf { it in FINGERPRINTS } ?: DEFAULT_FINGERPRINT

    fun clientIds(profile: ProfileItem): String =
        profile.csqttClientIds?.takeIf { it.isNotBlank() } ?: DEFAULT_CLIENT_IDS

    fun captchaMode(profile: ProfileItem): String =
        profile.csqttCaptchaMode?.takeIf { it in CAPTCHA_MODES } ?: DEFAULT_CAPTCHA_MODE

    fun vkAuthMode(profile: ProfileItem): String =
        profile.csqttVkAuthMode?.takeIf { it in VK_AUTH_MODES } ?: DEFAULT_VK_AUTH_MODE

    /**
     * A profile without peer/password, or without any way to reach a VK call (call hashes or
     * an account session), cannot connect.
     */
    fun canConnect(profile: ProfileItem): Boolean =
        peer(profile).isNotEmpty() && password(profile).isNotEmpty() &&
            (vkHashes(profile).isNotEmpty() || vkSession(profile).isNotEmpty())

    fun endpoint(profile: ProfileItem, vkToken: String? = null): CsqttEndpoint = CsqttEndpoint(
        peer = peer(profile),
        vkHashes = vkHashes(profile),
        password = password(profile),
        vkSession = vkSession(profile).takeIf { it.isNotEmpty() },
        vkToken = vkToken,
        turn = profile.csqttTurn?.takeIf { it.isNotBlank() },
        turnPort = profile.csqttTurnPort?.takeIf { it.isNotBlank() },
        customTurnIps = profile.csqttCustomTurnIps?.takeIf { it.isNotBlank() },
        workers = workers(profile),
        obfs = obfs(profile),
        turnTransport = turnTransport(profile),
        srtpMode = srtpMode(profile),
        fingerprint = fingerprint(profile),
        clientIds = clientIds(profile),
        captchaMode = captchaMode(profile),
        vkAuthMode = if (vkToken != null) VK_AUTH_MODE_AUTO_JS else vkAuthMode(profile),
        generation = profile.csqttGeneration?.takeIf { it > 0 },
        salt = profile.csqttSalt?.takeIf { it.isNotBlank() },
    )

    /**
     * Builds the client argv (excluding argv[0]). The password is NOT included here; it is
     * supplied through the CSQTT_PASSWORD environment variable by [environment].
     */
    fun buildArgs(e: CsqttEndpoint, tunUdsName: String = TUN_UDS_NAME): List<String> = buildList {
        add("--peer"); add(e.peer)
        add("-n"); add(e.workers.toString())
        add("--listen"); add("127.0.0.1:0")
        add("--tun-uds"); add(tunUdsName)
        // The account path creates its own call, so the client must not also be given guest
        // hashes: with auto_js it takes them from the token on stdin instead (see CsqttProcess).
        if (e.vkToken == null) {
            add("--vk"); add(e.vkHashes)
            add("--vk-hash-mode"); add(VK_HASH_MODE_MANUAL)
        } else {
            add("--vk-hash-mode"); add(VK_HASH_MODE_AUTO_JS)
        }
        add("--fingerprint"); add(e.fingerprint)
        add("--client-ids"); add(e.clientIds)
        add("--obfs"); add(e.obfs)
        add("--turn-transport"); add(e.turnTransport)
        add("--srtp-mode"); add(e.srtpMode)
        add("--vk-auth-mode"); add(e.vkAuthMode)
        add("--captcha-mode"); add(e.captchaMode)
        e.turn?.let { add("--turn"); add(it) }
        e.turnPort?.let { add("--port"); add(it) }
        e.customTurnIps?.let { add("--custom-turn-ips"); add(it) }
        e.generation?.let { add("--gen"); add(it.toString()) }
        e.salt?.let { add("--salt"); add(it) }
    }

    /** Environment for the client process. CSQTT_EVENTS=1 enables the structured event stream. */
    fun environment(e: CsqttEndpoint, nativeLibraryDir: String): Map<String, String> = mapOf(
        "CSQTT_PASSWORD" to e.password,
        "CSQTT_EVENTS" to "1",
        "LD_LIBRARY_PATH" to nativeLibraryDir,
        "RAYON_NUM_THREADS" to "2",
    )
}