package com.v2ray.ang.trusttunnel

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.CoreConfigManager
import com.v2ray.ang.core.CoreNativeManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.util.LogUtil

/**
 * Latency measurement for a TRUSTTUNNEL profile.
 *
 * The speed-test config routes Xray through a local SOCKS hop, so a TrustTunnel client must be
 * listening before the native probe runs. This builds the config in an isolated capture scope
 * (parallel per-node tests never share staging), starts a short-lived companion, measures, and
 * tears it down — without touching the runtime companion or the global staging.
 */
object TtTestSupport {

    fun measureDelay(context: Context, guid: String): Long {
        val (result, endpoints) = TtRuntime.capture {
            CoreConfigManager.getV2rayConfig4Speedtest(context, guid)
        }
        if (!result.status) return -1L

        val testUrl = SettingsManager.getDelayTestUrl()
        if (endpoints.isEmpty()) {
            return CoreNativeManager.measureOutboundDelay(result.content, testUrl)
        }

        val companion = try {
            TtCompanion.start(context, endpoints)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "TtTestSupport: failed to start companion", e)
            return -1L
        }

        return try {
            CoreNativeManager.measureOutboundDelay(result.content, testUrl)
        } finally {
            companion.close()
        }
    }
}