package com.v2ray.ang.naive

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.V2rayConfig.OutboundBean
import com.v2ray.ang.dto.entities.ProfileItem

/**
 * Builds the local SOCKS hop that Xray uses to reach the naive companion process.
 *
 * The real server and credentials go to the naive process (NaiveOptions), not to Xray. The
 * outbound protocol is "socks", so CoreOutboundBuilder.updateOutboundWithGlobalSettings already
 * disables mux for it — no upstream mux change is needed. NaiveRuntime.register assigns the local
 * port and consolidates identical upstreams onto a single listener.
 */
object NaiveOutbound {

    fun build(profile: ProfileItem): OutboundBean? {
        if (profile.server.isNullOrBlank()) return null

        val localPort = NaiveRuntime.register(NaiveOptions.endpoint(profile, localPort = 0))

        return OutboundBean(
            protocol = "socks",
            settings = OutboundBean.OutSettingsBean(
                address = AppConfig.LOOPBACK,
                port = localPort,
            ),
        )
    }
}