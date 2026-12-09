package com.v2ray.ang.dto.entities

import com.v2ray.ang.AppConfig
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.isNotNullEmpty
import com.v2ray.ang.util.Utils

data class ProfileItem(
    val configVersion: Int = 4,
    val configType: EConfigType,
    var subscriptionId: String = "",
    var addedTime: Long = System.currentTimeMillis(),

    var remarks: String = "",
    var description: String? = null,
    var server: String? = null,
    var serverPort: String? = null,

    var password: String? = null,
    var method: String? = null,
    var flow: String? = null,
    var username: String? = null,

    var network: String? = null,
    var headerType: String? = null,
    var host: String? = null,
    var path: String? = null,
    var headers: String? = null,
    var seed: String? = null,
    var kcpMtu: Int? = null,
    var kcpTti: Int? = null,

    var quicSecurity: String? = null,
    var quicKey: String? = null,
    var mode: String? = null,
    var serviceName: String? = null,
    var authority: String? = null,
    var xhttpMode: String? = null,
    var xhttpExtra: String? = null,
    var xdriveService: String? = null,
    var xdriveSecrets: String? = null,
    var xdriveExtra: String? = null,
    var finalMask: String? = null,

    var security: String? = null,
    var sni: String? = null,
    var alpn: String? = null,
    var fingerPrint: String? = null,
    var insecure: Boolean? = null,
    var echConfigList: String? = null,
    var verifyPeerCertByName: String? = null,
    var pinnedCA256: String? = null,

    var publicKey: String? = null,
    var shortId: String? = null,
    var spiderX: String? = null,
    var mldsa65Verify: String? = null,

    var secretKey: String? = null,
    var preSharedKey: String? = null,
    var localAddress: String? = null,
    var reserved: String? = null,
    var mtu: Int? = null,
    var remoteDNS: String? = null,

    var obfs: String? = null,
    var obfsPassword: String? = null,
    var minPacketSize: String? = null,
    var maxPacketSize: String? = null,
    var portHopping: String? = null,
    var portHoppingInterval: String? = null,
    @Deprecated("Use pinnedCA256")
    var pinSHA256: String? = null,
    var bandwidthDown: String? = null,
    var bandwidthUp: String? = null,

    var policyGroupType: String? = null,
    var policyGroupSubscriptionId: String? = null,
    var policyGroupFilter: String? = null,
    var policyGroupTestOutbounds: Boolean? = null,
    var policyGroupFallbackTag: String? = null,
    @Deprecated("Use proxyChainProfileList")
    var proxyChainProfiles: String? = null,
    var proxyChainProfileList: List<String>? = null,

    var browserDialerMode: String? = null,

    // trusttunnel-proxy seam: TrustTunnel endpoint fields (nullable, backward-compatible gson).
    // username/password/server/serverPort are reused; ttAddresses is the canonical comma-separated
    // address:port list (newline also accepted on input). See docs/trusttunnel/DESIGN.md.
    var ttAddresses: String? = null,
    var ttHostname: String? = null,
    var ttCustomSni: String? = null,
    var ttClientRandom: String? = null,
    var ttClientRandomAuthKey: String? = null,
    var ttTlsProfile: String? = null,
    var ttUpstreamProtocol: String? = null,
    var ttAntiDpi: Boolean? = null,
    var ttSkipVerification: Boolean? = null,
    var ttHasIpv6: Boolean? = null,
    var ttCertificate: String? = null,
    var ttDnsUpstreams: String? = null,
    var ttSubscriptionUrl: String? = null,

    // olcrtc-proxy seam: olcrtc endpoint fields (nullable, backward-compatible gson).
    // server/serverPort hold the room URL host (display only); olcRoom is the canonical
    // room id/URL, olcKey the 64-hex shared key. See docs/olcrtc/DESIGN.md.
    var olcAuth: String? = null,
    var olcTransport: String? = null,
    var olcRoom: String? = null,
    var olcKey: String? = null,
    var olcToken: String? = null,
    var olcDns: String? = null,
    var olcVp8Fps: Int? = null,
    var olcVp8Batch: Int? = null,
    var olcSeiFps: Int? = null,
    var olcSeiBatch: Int? = null,
    var olcSeiFrag: Int? = null,
    var olcSeiAckMs: Int? = null,

    // csqtt-proxy seam: csqtt endpoint fields (nullable, backward-compatible gson).
    // server/serverPort hold the peer host/port (display only); csqttPeer is the canonical
    // server address:port, csqttVkHashes the VK call hashes, csqttPassword the tunnel secret.
    // csqtt is a packet-level TUN tunnel. See docs/csqtt/DESIGN.md.
    var csqttPeer: String? = null,
    var csqttVkHashes: String? = null,
    var csqttPassword: String? = null,
    // csqtt-proxy seam: VK cookies (browser export) or a ready vk1.a. access token. A secret,
    // never logged; CsqttVkSession turns it into the token the client's auto-JS path needs.
    var csqttVkSession: String? = null,
    var csqttTurn: String? = null,
    var csqttTurnPort: String? = null,
    var csqttCustomTurnIps: String? = null,
    var csqttWorkers: Int? = null,
    var csqttObfs: String? = null,
    var csqttTurnTransport: String? = null,
    var csqttSrtpMode: String? = null,
    var csqttFingerprint: String? = null,
    var csqttClientIds: String? = null,
    var csqttCaptchaMode: String? = null,
    var csqttVkAuthMode: String? = null,
    var csqttGeneration: Long? = null,
    var csqttSalt: String? = null,

    // openflux-proxy seam: OpenFlux carrier fields (nullable, backward-compatible gson).
    // server/serverPort hold the carrier host (display only); ofTransport is OpenFlux's own
    // --transport value, ofUrl the carrier resource (Telemost link, document URL, Mail.ru
    // weblink, Cups room list, or host:port for the direct carrier) and ofKey the optional
    // session secret shared with the exit node (a secret, never logged).
    var ofTransport: String? = null,
    var ofUrl: String? = null,
    var ofKey: String? = null,
) {

    companion object {
        fun create(configType: EConfigType): ProfileItem =
            ProfileItem(configType = configType)
    }

    fun getServerAddressAndPort(): String {
        if (server.isNullOrEmpty() && configType == EConfigType.CUSTOM) {
            return "${AppConfig.LOOPBACK}:${AppConfig.PORT_SOCKS}"
        }
        return "${Utils.getIpv6Address(server)}:$serverPort"
    }

    fun isGeckoObfs(): Boolean =
        obfs.equals("gecko", ignoreCase = true)
                || minPacketSize.isNotNullEmpty()
                || maxPacketSize.isNotNullEmpty()

    /**
     * Dedicated identity for "remove duplicate configurations".
     *
     * Ignores metadata that does not affect connection:
     * - configVersion
     * - subscriptionId
     * - addedTime
     * - remarks
     * - description
     *
     * All other fields, including configType, are included in the comparison.
     *
     * Returns a copy; the caller must not modify it further.
     */
    fun duplicateIdentity(): ProfileItem =
        copy(
            configVersion = 0,
            subscriptionId = "",
            addedTime = 0L,
            remarks = "",
            description = null
        )
}
