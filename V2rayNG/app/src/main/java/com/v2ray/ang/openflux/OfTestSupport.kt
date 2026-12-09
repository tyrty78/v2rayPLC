package com.v2ray.ang.openflux

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.CoreConfigManager
import com.v2ray.ang.core.CoreNativeManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.util.LogUtil

/**
 * Latency measurement for an OPENFLUX profile.
 *
 * The speed-test config routes Xray through a local SOCKS hop, so an OpenFlux client must be
 * listening before the native probe runs. This builds the config in an isolated capture scope
 * (parallel per-node tests never share staging), starts a short-lived companion, measures, and
 * tears it down — without touching the runtime companion or the global staging.
 *
 * An OpenFlux exit serves one client at a time, so a second client could never handshake while
 * the tunnel is up. Both reuse paths are therefore tried first: the runtime companion's own
 * listeners when the test runs in the same process, and the port the VPN service (`:daemon`)
 * published through [OfLivePort] when it does not.
 */
object OfTestSupport {

    fun measureDelay(context: Context, guid: String): Long {
        val published = HashMap<String, Int?>()
        OfRuntime.livePortResolver = { endpoint ->
            OfLivePort.find(context, endpoint.transport, endpoint.url).also {
                published[carrierKey(endpoint)] = it
            }
        }
        val (result, endpoints) = try {
            OfRuntime.capture {
                CoreConfigManager.getV2rayConfig4Speedtest(context, guid)
            }
        } finally {
            OfRuntime.livePortResolver = null
        }
        if (!result.status) return -1L

        val testUrl = SettingsManager.getDelayTestUrl()
        if (endpoints.isEmpty()) {
            return CoreNativeManager.measureOutboundDelay(result.content, testUrl)
        }

        val live = endpoints.all { endpoint ->
            endpoint.localPort in OfProcess.ports() ||
                published[carrierKey(endpoint)] == endpoint.localPort
        }
        if (live) {
            LogUtil.w(AppConfig.TAG, "OF: real-ping through the live listener")
            return CoreNativeManager.measureOutboundDelay(result.content, testUrl)
        }

        val companion = try {
            OfCompanion.start(context, endpoints)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "OfTestSupport: failed to start companion", e)
            return -1L
        }

        return try {
            CoreNativeManager.measureOutboundDelay(result.content, testUrl)
        } finally {
            companion.close()
        }
    }

    private fun carrierKey(endpoint: OfEndpoint): String = endpoint.transport + "\n" + endpoint.url
}
