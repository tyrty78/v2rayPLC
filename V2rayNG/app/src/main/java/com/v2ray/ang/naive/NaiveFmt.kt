package com.v2ray.ang.naive

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.idnHost
import com.v2ray.ang.extension.isNotNullEmpty
import com.v2ray.ang.fmt.FmtBase
import com.v2ray.ang.util.Utils
import java.net.URI

/**
 * Parses and builds NaiveProxy share links: naive+https:// and naive+quic://.
 *
 * The transport is encoded in the scheme and stored in ProfileItem.network. toUri returns the
 * FULL URI (including scheme) because EConfigType.NAIVE.protocolScheme is empty (the scheme is
 * transport-dependent); AngConfigManager.shareConfig therefore prepends nothing for NAIVE.
 */
object NaiveFmt : FmtBase() {

    fun parse(str: String): ProfileItem? {
        val config = ProfileItem.create(EConfigType.NAIVE)

        val uri = URI(Utils.fixIllegalUrl(str))
        if (uri.idnHost.isEmpty()) return null

        config.remarks = Utils.decodeURIComponent(uri.fragment.orEmpty()).ifEmpty { "none" }
        config.server = uri.idnHost
        config.serverPort = (if (uri.port > 0) uri.port else 443).toString()
        config.network = if (str.startsWith(AppConfig.NAIVE_QUIC, ignoreCase = true)) {
            NaiveOptions.TRANSPORT_QUIC
        } else {
            NaiveOptions.TRANSPORT_HTTPS
        }

        val userInfo = uri.userInfo
        if (!userInfo.isNullOrEmpty()) {
            val parts = userInfo.split(":", limit = 2)
            config.username = parts[0]
            if (parts.size == 2) config.password = parts[1]
        }

        return config
    }

    fun toUri(config: ProfileItem): String {
        val scheme = if (NaiveOptions.isQuic(config)) AppConfig.NAIVE_QUIC else AppConfig.NAIVE
        val host = Utils.getIpv6Address(config.server.orEmpty())
        val port = config.serverPort.orEmpty()
        val auth = if (config.username.isNotNullEmpty()) {
            Utils.encodeURIComponent(config.username.orEmpty()) + ":" +
                Utils.encodeURIComponent(config.password.orEmpty()) + "@"
        } else {
            ""
        }
        return "$scheme$auth$host:$port#${Utils.encodeURIComponent(config.remarks)}"
    }
}