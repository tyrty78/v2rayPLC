package com.v2ray.ang.openflux

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.V2rayConfig.OutboundBean
import com.v2ray.ang.dto.entities.ProfileItem

/**
 * Builds the local SOCKS hop that Xray uses to reach the OpenFlux client process.
 *
 * The carrier resource and the session secret go to the OpenFlux process (OfOptions/OfProcess),
 * not to Xray. The outbound protocol is "socks", so
 * CoreOutboundBuilder.updateOutboundWithGlobalSettings already disables mux for it, and OpenFlux
 * answers UDP ASSOCIATE on the same listener. A profile with no carrier URL cannot connect, so
 * it stages nothing.
 */
object OfOutbound {

    fun build(profile: ProfileItem): OutboundBean? {
        if (OfOptions.url(profile).isBlank()) return null

        val localPort = OfRuntime.register(OfOptions.endpoint(profile, localPort = 0))

        return OutboundBean(
            protocol = "socks",
            settings = OutboundBean.OutSettingsBean(
                address = AppConfig.LOOPBACK,
                port = localPort,
            ),
        )
    }
}
