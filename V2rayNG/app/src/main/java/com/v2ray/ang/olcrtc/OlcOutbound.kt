package com.v2ray.ang.olcrtc

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.V2rayConfig.OutboundBean
import com.v2ray.ang.dto.entities.ProfileItem

/**
 * Builds the local SOCKS hop that Xray uses to reach the olcrtc client process.
 *
 * The real endpoint (carrier room + key) goes to the olcrtc process (OlcOptions/OlcConfig),
 * not to Xray. The outbound protocol is "socks", so CoreOutboundBuilder
 * .updateOutboundWithGlobalSettings already disables mux for it. OlcRuntime assigns a fresh
 * local port per endpoint (one process per endpoint, no consolidation). A profile without
 * room/key cannot connect, so it stages nothing.
 */
object OlcOutbound {

    fun build(profile: ProfileItem): OutboundBean? {
        if (profile.olcRoom.isNullOrBlank() || profile.olcKey.isNullOrBlank()) return null

        val localPort = OlcRuntime.register(OlcOptions.endpoint(profile, localPort = 0))

        return OutboundBean(
            protocol = "socks",
            settings = OutboundBean.OutSettingsBean(
                address = AppConfig.LOOPBACK,
                port = localPort,
            ),
        )
    }
}