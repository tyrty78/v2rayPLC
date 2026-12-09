package com.v2ray.ang.openflux

import android.content.Context
import com.google.gson.Gson
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.AppConfig
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Shares the running OpenFlux listener with the other app processes.
 *
 * The VPN service lives in `:daemon` while the latency-test worker runs in `:tasks`, so the
 * worker cannot see the runtime companion's staging. An OpenFlux exit serves one client at a
 * time, so a second client started by the test would never handshake; instead the daemon
 * publishes its live listeners here and the test measures through the existing one.
 *
 * The record names the carrier (transport + URL) and the local port — never the session secret.
 * Writes go through a temporary file and a rename, so a reader never sees a partial record.
 */
object OfLivePort {

    private const val FILE_NAME = "openflux-live.json"
    private val gson = Gson()

    /** One published listener: the carrier it belongs to and the port it listens on. */
    internal data class Entry(val t: String, val u: String, val p: Int)

    /** Serialize the staged endpoints for [FILE_NAME]. */
    internal fun encode(endpoints: List<OfEndpoint>): String =
        gson.toJson(endpoints.map { Entry(it.transport, it.url, it.localPort) })

    /** The port published for this carrier, or null when the record has none. */
    internal fun decode(json: String, transport: String, url: String): Int? {
        val entries = runCatching {
            gson.fromJson(json, Array<Entry>::class.java)
        }.getOrNull() ?: return null
        return entries.firstOrNull { it.t == transport && it.u == url }?.p
    }

    /** Publish the live listeners, replacing any earlier record. */
    fun publish(context: Context, endpoints: List<OfEndpoint>) {
        if (endpoints.isEmpty()) {
            clear(context)
            return
        }
        try {
            val target = File(context.filesDir, FILE_NAME)
            val tmp = File(context.filesDir, "$FILE_NAME.tmp")
            tmp.writeText(encode(endpoints))
            if (!tmp.renameTo(target)) {
                tmp.delete()
                target.writeText(encode(endpoints))
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "OfLivePort: failed to publish the live listener", e)
        }
    }

    fun clear(context: Context) {
        try {
            File(context.filesDir, FILE_NAME).delete()
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "OfLivePort: failed to clear the live listener record", e)
        }
    }

    /**
     * The live port for this carrier, when one is published and still accepts connections.
     * A stale record (the daemon died without clearing it) is ignored.
     */
    fun find(context: Context, transport: String, url: String): Int? {
        val port = try {
            val file = File(context.filesDir, FILE_NAME)
            if (!file.isFile) return null
            decode(file.readText(), transport, url)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "OfLivePort: failed to read the live listener record", e)
            return null
        } ?: return null
        return port.takeIf { accepts(it) }
    }

    private fun accepts(port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(AppConfig.LOOPBACK, port), 300) }
        true
    } catch (_: Exception) {
        false
    }
}
