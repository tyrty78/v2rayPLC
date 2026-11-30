package com.v2ray.ang.trusttunnel

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.V2rayConfig.OutboundBean
import com.v2ray.ang.dto.entities.ProfileItem

/**
 * Builds the local SOCKS hop that Xray uses to reach the TrustTunnel client process.
 *
 * The real endpoint and credentials go to the TrustTunnel process (TtOptions/TtConfig), not to
 * Xray. The outbound protocol is "socks", so CoreOutboundBuilder.updateOutboundWithGlobalSettings
 * already disables mux for it. TtRuntime assigns a fresh local port per endpoint (one process per
 * endpoint, no consolidation). A subscription-only profile (no hostname/addresses) cannot connect
 * until a subscription fetch completes, so it stages nothing.
 */
object TtOutbound {

    fun build(profile: ProfileItem): OutboundBean? {
        if (profile.ttHostname.isNullOrBlank() && TtOptions.addresses(profile).isEmpty()) return null

        val localPort = TtRuntime.register(TtOptions.endpoint(profile, localPort = 0))

        return OutboundBean(
            protocol = "socks",
            settings = OutboundBean.OutSettingsBean(
                address = AppConfig.LOOPBACK,
                port = localPort,
            ),
        )
    }
}