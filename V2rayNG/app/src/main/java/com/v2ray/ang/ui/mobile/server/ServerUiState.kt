package com.v2ray.ang.ui.mobile.server

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.DEFAULT_PORT
import com.v2ray.ang.AppConfig.MASQUE_LOCAL_ADDRESS_V4
import com.v2ray.ang.AppConfig.MASQUE_LOCAL_ADDRESS_V6
import com.v2ray.ang.AppConfig.MASQUE_LOCAL_REMOTE_DNS
import com.v2ray.ang.AppConfig.REALITY
import com.v2ray.ang.AppConfig.WIREGUARD_LOCAL_ADDRESS_V4
import com.v2ray.ang.AppConfig.WIREGUARD_LOCAL_ADDRESS_V6
import com.v2ray.ang.AppConfig.WIREGUARD_LOCAL_MTU
import com.v2ray.ang.AppConfig.WIREGUARD_LOCAL_REMOTE_DNS
import com.v2ray.ang.AppConfig.XDRIVE_SERVICE_GOOGLE_DRIVE
import com.v2ray.ang.csqtt.CsqttOptions
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.enums.NetworkType
import com.v2ray.ang.extension.nullIfBlank
import com.v2ray.ang.olcrtc.OlcFmt
import com.v2ray.ang.util.JsonUtil

class ServerUiState(
    configType: EConfigType,
    remarks: String = "",
    address: String = "",
    port: String = DEFAULT_PORT.toString(),
    password: String = "",
    method: String = "",
    flow: String = "",
    encryption: String = "",
    username: String = "",
    muxEnabled: Boolean = false,
    muxMaxInnerConns: Int = AppConfig.DEFAULT_MUX_MAX_INNER_CONNS.toInt(),
    muxXudpMaxInnerConns: Int = AppConfig.DEFAULT_MUX_XUDP_MAX_INNER_CONNS.toInt(),
    muxXudpProxyUDP443: String = "",
    muxMaxReuseTimes: Int? = null,
    muxXudpMaxReuseTimes: Int? = null,
    secretKey: String = "",
    publicKey: String = "",
    preSharedKey: String = "",
    reserved: String = "0,0,0",
    localAddress: String = if (configType == EConfigType.MASQUE) "$MASQUE_LOCAL_ADDRESS_V4,$MASQUE_LOCAL_ADDRESS_V6" else "$WIREGUARD_LOCAL_ADDRESS_V4,$WIREGUARD_LOCAL_ADDRESS_V6",
    mtu: String = WIREGUARD_LOCAL_MTU,
    obfs: String = "",
    remoteDNS: String = if (configType == EConfigType.MASQUE) MASQUE_LOCAL_REMOTE_DNS else WIREGUARD_LOCAL_REMOTE_DNS,
    obfsPassword: String = "",
    minPacketSize: String = "",
    maxPacketSize: String = "",
    portHopping: String = "",
    portHoppingInterval: String = "",
    bandwidthDown: String = "",
    bandwidthUp: String = "",
    network: String = NetworkType.TCP.type,
    headerType: String = "none",
    mode: String = "",
    xhttpMode: String = "",
    serviceName: String = "",
    authority: String = "",
    host: String = "",
    path: String = "",
    headers: String = "",
    xhttpExtra: String = "",
    xdriveService: String = "",
    xdriveSecrets: String = "",
    xdriveExtra: String = "",
    finalMask: String = "",
    seed: String = "",
    kcpMtu: String = "",
    kcpTti: String = "",
    browserDialerMode: String = "",
    streamSecurity: String = "",
    sni: String = "",
    allowInsecure: Boolean = false,
    fingerPrint: String = "",
    alpn: String = "",
    publicKeyReality: String = "",
    shortId: String = "",
    spiderX: String = "",
    mldsa65Verify: String = "",
    echConfigList: String = "",
    verifyPeerCertByName: String = "",
    pinnedCA256: String = "",
    isFetchingCert: Boolean = false,
    // trusttunnel-proxy seam
    ttAddresses: String = "",
    ttHostname: String = "",
    ttCustomSni: String = "",
    ttClientRandom: String = "",
    ttClientRandomAuthKey: String = "",
    ttTlsProfile: String = "",
    ttUpstreamProtocol: String = "",
    ttAntiDpi: Boolean = false,
    ttSkipVerification: Boolean = false,
    ttHasIpv6: Boolean = true,
    ttCertificate: String = "",
    ttDnsUpstreams: String = "",
    ttSubscriptionUrl: String = "",
    // olcrtc-proxy seam
    olcAuth: String = "",
    olcTransport: String = "",
    olcRoom: String = "",
    olcKey: String = "",
    olcToken: String = "",
    olcDns: String = "",
    olcVp8Fps: String = "",
    olcVp8Batch: String = "",
    olcSeiFps: String = "",
    olcSeiBatch: String = "",
    olcSeiFrag: String = "",
    olcSeiAckMs: String = "",
    // csqtt-proxy seam
    csqttPeer: String = "",
    csqttVkHashes: String = "",
    csqttVkSession: String = "",
    csqttPassword: String = "",
    csqttTurn: String = "",
    csqttTurnPort: String = "",
    csqttCustomTurnIps: String = "",
    csqttWorkers: String = "",
    csqttObfs: String = "",
    csqttTurnTransport: String = "",
    csqttSrtpMode: String = "",
    csqttFingerprint: String = "",
    csqttClientIds: String = "",
    csqttCaptchaMode: String = "",
    csqttVkAuthMode: String = "",
    csqttGeneration: String = "",
    csqttSalt: String = ""
) {
    var configType by mutableStateOf(configType)
    var remarks by mutableStateOf(remarks)
    var address by mutableStateOf(address)
    var port by mutableStateOf(port)
    var password by mutableStateOf(password)
    var method by mutableStateOf(method)
    var flow by mutableStateOf(flow)
    var encryption by mutableStateOf(encryption)
    var username by mutableStateOf(username)
    var muxEnabled by mutableStateOf(muxEnabled)
    var muxMaxInnerConns by mutableStateOf(muxMaxInnerConns)
    var muxXudpMaxInnerConns by mutableStateOf(muxXudpMaxInnerConns)
    var muxXudpProxyUDP443 by mutableStateOf(muxXudpProxyUDP443)
    var muxMaxReuseTimes by mutableStateOf(muxMaxReuseTimes)
    var muxXudpMaxReuseTimes by mutableStateOf(muxXudpMaxReuseTimes)
    var secretKey by mutableStateOf(secretKey)
    var publicKey by mutableStateOf(publicKey)
    var preSharedKey by mutableStateOf(preSharedKey)
    var reserved by mutableStateOf(reserved)
    var localAddress by mutableStateOf(localAddress)
    var mtu by mutableStateOf(mtu)
    var remoteDNS by mutableStateOf(remoteDNS)
    var obfs by mutableStateOf(obfs)
    var obfsPassword by mutableStateOf(obfsPassword)
    var minPacketSize by mutableStateOf(minPacketSize)
    var maxPacketSize by mutableStateOf(maxPacketSize)
    var portHopping by mutableStateOf(portHopping)
    var portHoppingInterval by mutableStateOf(portHoppingInterval)
    var bandwidthDown by mutableStateOf(bandwidthDown)
    var bandwidthUp by mutableStateOf(bandwidthUp)
    var network by mutableStateOf(network)
    var headerType by mutableStateOf(headerType)
    var mode by mutableStateOf(mode)
    var xhttpMode by mutableStateOf(xhttpMode)
    var serviceName by mutableStateOf(serviceName)
    var authority by mutableStateOf(authority)
    var host by mutableStateOf(host)
    var path by mutableStateOf(path)
    var headers by mutableStateOf(headers)
    var xhttpExtra by mutableStateOf(xhttpExtra)
    var xdriveService by mutableStateOf(xdriveService)
    var xdriveSecrets by mutableStateOf(xdriveSecrets)
    var xdriveExtra by mutableStateOf(xdriveExtra)
    var finalMask by mutableStateOf(finalMask)
    var seed by mutableStateOf(seed)
    var kcpMtu by mutableStateOf(kcpMtu)
    var kcpTti by mutableStateOf(kcpTti)
    var browserDialerMode by mutableStateOf(browserDialerMode)
    var streamSecurity by mutableStateOf(streamSecurity)
    var sni by mutableStateOf(sni)
    var allowInsecure by mutableStateOf(allowInsecure)
    var fingerPrint by mutableStateOf(fingerPrint)
    var alpn by mutableStateOf(alpn)
    var publicKeyReality by mutableStateOf(publicKeyReality)
    var shortId by mutableStateOf(shortId)
    var spiderX by mutableStateOf(spiderX)
    var mldsa65Verify by mutableStateOf(mldsa65Verify)
    var echConfigList by mutableStateOf(echConfigList)
    var verifyPeerCertByName by mutableStateOf(verifyPeerCertByName)
    var pinnedCA256 by mutableStateOf(pinnedCA256)
    var isFetchingCert by mutableStateOf(isFetchingCert)

    // trusttunnel-proxy seam
    var ttAddresses by mutableStateOf(ttAddresses)
    var ttHostname by mutableStateOf(ttHostname)
    var ttCustomSni by mutableStateOf(ttCustomSni)
    var ttClientRandom by mutableStateOf(ttClientRandom)
    var ttClientRandomAuthKey by mutableStateOf(ttClientRandomAuthKey)
    var ttTlsProfile by mutableStateOf(ttTlsProfile)
    var ttUpstreamProtocol by mutableStateOf(ttUpstreamProtocol)
    var ttAntiDpi by mutableStateOf(ttAntiDpi)
    var ttSkipVerification by mutableStateOf(ttSkipVerification)
    var ttHasIpv6 by mutableStateOf(ttHasIpv6)
    var ttCertificate by mutableStateOf(ttCertificate)
    var ttDnsUpstreams by mutableStateOf(ttDnsUpstreams)
    var ttSubscriptionUrl by mutableStateOf(ttSubscriptionUrl)

    // olcrtc-proxy seam
    var olcAuth by mutableStateOf(olcAuth)
    var olcTransport by mutableStateOf(olcTransport)
    var olcRoom by mutableStateOf(olcRoom)
    var olcKey by mutableStateOf(olcKey)
    var olcToken by mutableStateOf(olcToken)
    var olcDns by mutableStateOf(olcDns)
    var olcVp8Fps by mutableStateOf(olcVp8Fps)
    var olcVp8Batch by mutableStateOf(olcVp8Batch)
    var olcSeiFps by mutableStateOf(olcSeiFps)
    var olcSeiBatch by mutableStateOf(olcSeiBatch)
    var olcSeiFrag by mutableStateOf(olcSeiFrag)
    var olcSeiAckMs by mutableStateOf(olcSeiAckMs)

    // csqtt-proxy seam
    var csqttPeer by mutableStateOf(csqttPeer)
    var csqttVkHashes by mutableStateOf(csqttVkHashes)
    var csqttVkSession by mutableStateOf(csqttVkSession)
    var csqttPassword by mutableStateOf(csqttPassword)
    var csqttTurn by mutableStateOf(csqttTurn)
    var csqttTurnPort by mutableStateOf(csqttTurnPort)
    var csqttCustomTurnIps by mutableStateOf(csqttCustomTurnIps)
    var csqttWorkers by mutableStateOf(csqttWorkers)
    var csqttObfs by mutableStateOf(csqttObfs)
    var csqttTurnTransport by mutableStateOf(csqttTurnTransport)
    var csqttSrtpMode by mutableStateOf(csqttSrtpMode)
    var csqttFingerprint by mutableStateOf(csqttFingerprint)
    var csqttClientIds by mutableStateOf(csqttClientIds)
    var csqttCaptchaMode by mutableStateOf(csqttCaptchaMode)
    var csqttVkAuthMode by mutableStateOf(csqttVkAuthMode)
    var csqttGeneration by mutableStateOf(csqttGeneration)
    var csqttSalt by mutableStateOf(csqttSalt)

    var isRemarksError by mutableStateOf(false)
    var isAddressError by mutableStateOf(false)
    var isPortError by mutableStateOf(false)
    var isPasswordError by mutableStateOf(false)

    fun toProfileItem(initialConfig: ProfileItem): ProfileItem {
        val isVmess = configType == EConfigType.VMESS
        val isVless = configType == EConfigType.VLESS
        val isShadowsocks = configType == EConfigType.SHADOWSOCKS
        val isSocksOrHttp = configType == EConfigType.SOCKS || configType == EConfigType.HTTP
        val isWireguard = configType == EConfigType.WIREGUARD
        val isMasque = configType == EConfigType.MASQUE
        val isHysteria2 = configType == EConfigType.HYSTERIA2
        // naive-proxy seam: NAIVE reuses username/headers fields (see docs/naiveproxy/DESIGN.md §5).
        val isNaive = configType == EConfigType.NAIVE
        // trusttunnel-proxy seam: TRUSTTUNNEL reuses username/password and adds tt* fields.
        val isTrustTunnel = configType == EConfigType.TRUSTTUNNEL
        // olcrtc-proxy seam: OLCRTC keeps its endpoint in dedicated olc* fields.
        val isOlc = configType == EConfigType.OLCRTC
        // csqtt-proxy seam: CSQTT keeps its endpoint in dedicated csqtt* fields.
        val isCsqtt = configType == EConfigType.CSQTT
        // csqtt edits one peer endpoint; the list caption keeps showing its host:port.
        val csqttEndpoint = if (isCsqtt) CsqttOptions.splitPeer(csqttPeer) else null
        val isXdrive = network == NetworkType.XDRIVE.type

        return initialConfig.copy(
            configType = configType,
            remarks = remarks,
            // olcrtc-proxy seam: the profile list shows `server`, which carries the first room's
            // identity for an OLCRTC profile; the editable endpoint is the room list itself.
            // csqtt-proxy seam: likewise, server/serverPort mirror the editable peer endpoint.
            server = when {
                isOlc -> OlcFmt.displayServer(olcRoom)
                isCsqtt -> csqttEndpoint?.first ?: csqttPeer.trim()
                else -> address
            },
            serverPort = if (isCsqtt) csqttEndpoint?.second ?: port else port,
            password = password,
            method = when {
                isVmess || isShadowsocks -> method
                isVless -> encryption
                else -> null
            },
            flow = if (isVless) flow else null,
            username = if (isSocksOrHttp || isNaive || isTrustTunnel) username else null,
            muxEnabled = muxEnabled,
            muxMaxInnerConns = muxMaxInnerConns,
            muxXudpMaxInnerConns = muxXudpMaxInnerConns,
            muxXudpProxyUDP443 = muxXudpProxyUDP443,
            muxMaxReuseTimes = muxMaxReuseTimes,
            muxXudpMaxReuseTimes = muxXudpMaxReuseTimes,
            secretKey = if (isWireguard || isMasque) secretKey else null,
            publicKey = when {
                isWireguard || isMasque -> publicKey
                streamSecurity == REALITY -> publicKeyReality
                else -> null
            },
            preSharedKey = if (isWireguard) preSharedKey else null,
            reserved = if (isWireguard) reserved else null,
            localAddress = if (isWireguard || isMasque) localAddress else null,
            mtu = if (isWireguard) mtu.toIntOrNull() else null,
            remoteDNS = if (isWireguard || isMasque) remoteDNS else null,
            obfs = if (isHysteria2) obfs.nullIfBlank() else null,
            obfsPassword = if (isHysteria2) obfsPassword else null,
            minPacketSize = if (isHysteria2) minPacketSize.nullIfBlank() else null,
            maxPacketSize = if (isHysteria2) maxPacketSize.nullIfBlank() else null,
            portHopping = if (isHysteria2) portHopping else null,
            portHoppingInterval = if (isHysteria2) portHoppingInterval else null,
            bandwidthDown = if (isHysteria2) bandwidthDown else null,
            bandwidthUp = if (isHysteria2) bandwidthUp else null,
            network = network,
            headerType = headerType,
            mode = mode.nullIfBlank(),
            xhttpMode = xhttpMode.nullIfBlank(),
            serviceName = serviceName.nullIfBlank(),
            authority = authority.nullIfBlank(),
            host = host,
            path = path,
            headers = if (isMasque || isNaive) headers.nullIfBlank() else null,
            xhttpExtra = if (network == NetworkType.XHTTP.type) xhttpExtra.nullIfBlank() else null,
            xdriveService = if (isXdrive) xdriveService.ifBlank { XDRIVE_SERVICE_GOOGLE_DRIVE } else null,
            xdriveSecrets = if (isXdrive) xdriveSecrets.nullIfBlank() else null,
            xdriveExtra = if (isXdrive) xdriveExtra.nullIfBlank() else null,
            finalMask = finalMask.nullIfBlank(),
            seed = seed.nullIfBlank(),
            kcpMtu = kcpMtu.toIntOrNull(),
            kcpTti = kcpTti.toIntOrNull(),
            browserDialerMode = if (network in listOf(NetworkType.WS.type, NetworkType.XHTTP.type)) {
                browserDialerMode.nullIfBlank()
            } else {
                null
            },
            security = streamSecurity,
            sni = sni,
            insecure = allowInsecure,
            fingerPrint = fingerPrint,
            alpn = alpn,
            shortId = shortId,
            spiderX = spiderX,
            mldsa65Verify = mldsa65Verify,
            echConfigList = echConfigList,
            verifyPeerCertByName = verifyPeerCertByName,
            pinnedCA256 = pinnedCA256,
            // trusttunnel-proxy seam
            ttAddresses = if (isTrustTunnel) ttAddresses.nullIfBlank() else null,
            ttHostname = if (isTrustTunnel) ttHostname.nullIfBlank() else null,
            ttCustomSni = if (isTrustTunnel) ttCustomSni.nullIfBlank() else null,
            ttClientRandom = if (isTrustTunnel) ttClientRandom.nullIfBlank() else null,
            ttClientRandomAuthKey = if (isTrustTunnel) ttClientRandomAuthKey.nullIfBlank() else null,
            ttTlsProfile = if (isTrustTunnel) ttTlsProfile.nullIfBlank() else null,
            ttUpstreamProtocol = if (isTrustTunnel) ttUpstreamProtocol.nullIfBlank() else null,
            ttAntiDpi = if (isTrustTunnel) ttAntiDpi else null,
            ttSkipVerification = if (isTrustTunnel) ttSkipVerification else null,
            ttHasIpv6 = if (isTrustTunnel) ttHasIpv6 else null,
            ttCertificate = if (isTrustTunnel) ttCertificate.nullIfBlank() else null,
            ttDnsUpstreams = if (isTrustTunnel) ttDnsUpstreams.nullIfBlank() else null,
            ttSubscriptionUrl = if (isTrustTunnel) ttSubscriptionUrl.nullIfBlank() else null,
            // olcrtc-proxy seam
            olcAuth = if (isOlc) olcAuth.nullIfBlank() else null,
            olcTransport = if (isOlc) olcTransport.nullIfBlank() else null,
            olcRoom = if (isOlc) olcRoom.nullIfBlank() else null,
            olcKey = if (isOlc) olcKey.nullIfBlank() else null,
            olcToken = if (isOlc) olcToken.nullIfBlank() else null,
            olcDns = if (isOlc) olcDns.nullIfBlank() else null,
            olcVp8Fps = if (isOlc) olcVp8Fps.toIntOrNull() else null,
            olcVp8Batch = if (isOlc) olcVp8Batch.toIntOrNull() else null,
            olcSeiFps = if (isOlc) olcSeiFps.toIntOrNull() else null,
            olcSeiBatch = if (isOlc) olcSeiBatch.toIntOrNull() else null,
            olcSeiFrag = if (isOlc) olcSeiFrag.toIntOrNull() else null,
            olcSeiAckMs = if (isOlc) olcSeiAckMs.toIntOrNull() else null,
            // csqtt-proxy seam
            csqttPeer = if (isCsqtt) csqttPeer.nullIfBlank() else null,
            csqttVkHashes = if (isCsqtt) csqttVkHashes.nullIfBlank() else null,
            csqttVkSession = if (isCsqtt) csqttVkSession.nullIfBlank() else null,
            csqttPassword = if (isCsqtt) csqttPassword.nullIfBlank() else null,
            csqttTurn = if (isCsqtt) csqttTurn.nullIfBlank() else null,
            csqttTurnPort = if (isCsqtt) csqttTurnPort.nullIfBlank() else null,
            csqttCustomTurnIps = if (isCsqtt) csqttCustomTurnIps.nullIfBlank() else null,
            csqttWorkers = if (isCsqtt) csqttWorkers.toIntOrNull()?.let { CsqttOptions.clampWorkers(it) } else null,
            csqttObfs = if (isCsqtt) csqttObfs.nullIfBlank() else null,
            csqttTurnTransport = if (isCsqtt) csqttTurnTransport.nullIfBlank() else null,
            csqttSrtpMode = if (isCsqtt) csqttSrtpMode.nullIfBlank() else null,
            csqttFingerprint = if (isCsqtt) csqttFingerprint.nullIfBlank() else null,
            csqttClientIds = if (isCsqtt) csqttClientIds.nullIfBlank() else null,
            csqttCaptchaMode = if (isCsqtt) csqttCaptchaMode.nullIfBlank() else null,
            csqttVkAuthMode = if (isCsqtt) csqttVkAuthMode.nullIfBlank() else null,
            csqttGeneration = if (isCsqtt) csqttGeneration.toLongOrNull() else null,
            csqttSalt = if (isCsqtt) csqttSalt.nullIfBlank() else null
        )
    }

    // Preserve temporarily hidden fields without changing what a permanent save writes.
    private fun draftSnapshot() = toProfileItem(ProfileItem.create(configType)).also { draft ->
        if (draft.publicKey == null) draft.publicKey = publicKeyReality
        draft.xhttpExtra = xhttpExtra
        draft.xdriveService = xdriveService
        draft.xdriveSecrets = xdriveSecrets
        draft.xdriveExtra = xdriveExtra
        draft.browserDialerMode = browserDialerMode
    }

    companion object {
        /**
         * Rebuilds the single peer field for a csqtt profile saved while the editor still had
         * separate address/port inputs: such a profile carries the endpoint only in
         * server/serverPort, and the peer field is what the tunnel dials.
         */
        private fun csqttPeerFromEndpoint(config: ProfileItem): String =
            listOfNotNull(config.server, config.serverPort)
                .filter { it.isNotBlank() }
                .joinToString(":")

        fun fromProfileItem(
            initialConfig: ProfileItem
        ): ServerUiState =
            ServerUiState(
                configType = initialConfig.configType,
                remarks = initialConfig.remarks,
                address = initialConfig.server ?: "",
                port = initialConfig.serverPort ?: DEFAULT_PORT.toString(),
                password = initialConfig.password ?: "",
                method = initialConfig.method ?: "",
                flow = initialConfig.flow ?: "",
                encryption = initialConfig.method ?: "",
                username = initialConfig.username ?: "",
                muxEnabled = initialConfig.muxEnabled == true,
                muxMaxInnerConns = initialConfig.muxMaxInnerConns ?: AppConfig.DEFAULT_MUX_MAX_INNER_CONNS.toInt(),
                muxXudpMaxInnerConns = initialConfig.muxXudpMaxInnerConns ?: AppConfig.DEFAULT_MUX_XUDP_MAX_INNER_CONNS.toInt(),
                muxXudpProxyUDP443 = initialConfig.muxXudpProxyUDP443
                    ?.takeIf { it == "reject" || it == "allow" || it == "skip" }.orEmpty(),
                muxMaxReuseTimes = initialConfig.muxMaxReuseTimes,
                muxXudpMaxReuseTimes = initialConfig.muxXudpMaxReuseTimes,
                secretKey = initialConfig.secretKey ?: "",
                publicKey = initialConfig.publicKey ?: "",
                preSharedKey = initialConfig.preSharedKey ?: "",
                reserved = initialConfig.reserved ?: "0,0,0",
                localAddress = initialConfig.localAddress ?: "",
                mtu = initialConfig.mtu?.toString() ?: WIREGUARD_LOCAL_MTU,
                remoteDNS = initialConfig.remoteDNS ?: "",
                obfs = initialConfig.obfs ?: "",
                obfsPassword = initialConfig.obfsPassword ?: "",
                minPacketSize = initialConfig.minPacketSize ?: "",
                maxPacketSize = initialConfig.maxPacketSize ?: "",
                portHopping = initialConfig.portHopping ?: "",
                portHoppingInterval = initialConfig.portHoppingInterval ?: "",
                bandwidthDown = initialConfig.bandwidthDown ?: "",
                bandwidthUp = initialConfig.bandwidthUp ?: "",
                network = initialConfig.network ?: NetworkType.TCP.type,
                headerType = initialConfig.headerType ?: "none",
                mode = initialConfig.mode ?: "",
                xhttpMode = initialConfig.xhttpMode ?: "",
                serviceName = initialConfig.serviceName ?: "",
                authority = initialConfig.authority ?: "",
                host = initialConfig.host ?: "",
                path = initialConfig.path ?: "",
                headers = initialConfig.headers ?: "",
                xhttpExtra = initialConfig.xhttpExtra ?: "",
                xdriveService = initialConfig.xdriveService ?: "",
                xdriveSecrets = initialConfig.xdriveSecrets ?: "",
                xdriveExtra = initialConfig.xdriveExtra ?: "",
                finalMask = initialConfig.finalMask ?: "",
                seed = initialConfig.seed ?: "",
                kcpMtu = initialConfig.kcpMtu?.toString() ?: "",
                kcpTti = initialConfig.kcpTti?.toString() ?: "",
                browserDialerMode = initialConfig.browserDialerMode ?: "",
                streamSecurity = initialConfig.security ?: "",
                sni = initialConfig.sni ?: "",
                allowInsecure = initialConfig.insecure == true,
                fingerPrint = initialConfig.fingerPrint ?: "",
                alpn = initialConfig.alpn ?: "",
                publicKeyReality = initialConfig.publicKey ?: "",
                shortId = initialConfig.shortId ?: "",
                spiderX = initialConfig.spiderX ?: "",
                mldsa65Verify = initialConfig.mldsa65Verify ?: "",
                echConfigList = initialConfig.echConfigList ?: "",
                verifyPeerCertByName = initialConfig.verifyPeerCertByName ?: "",
                pinnedCA256 = initialConfig.pinnedCA256 ?: "",
                // trusttunnel-proxy seam
                ttAddresses = initialConfig.ttAddresses ?: "",
                ttHostname = initialConfig.ttHostname ?: "",
                ttCustomSni = initialConfig.ttCustomSni ?: "",
                ttClientRandom = initialConfig.ttClientRandom ?: "",
                ttClientRandomAuthKey = initialConfig.ttClientRandomAuthKey ?: "",
                ttTlsProfile = initialConfig.ttTlsProfile ?: "",
                ttUpstreamProtocol = initialConfig.ttUpstreamProtocol ?: "",
                ttAntiDpi = initialConfig.ttAntiDpi == true,
                ttSkipVerification = initialConfig.ttSkipVerification == true,
                ttHasIpv6 = initialConfig.ttHasIpv6 ?: true,
                ttCertificate = initialConfig.ttCertificate ?: "",
                ttDnsUpstreams = initialConfig.ttDnsUpstreams ?: "",
                ttSubscriptionUrl = initialConfig.ttSubscriptionUrl ?: "",
                // olcrtc-proxy seam
                olcAuth = initialConfig.olcAuth ?: "",
                olcTransport = initialConfig.olcTransport ?: "",
                olcRoom = initialConfig.olcRoom ?: "",
                olcKey = initialConfig.olcKey ?: "",
                olcToken = initialConfig.olcToken ?: "",
                olcDns = initialConfig.olcDns ?: "",
                olcVp8Fps = initialConfig.olcVp8Fps?.toString() ?: "",
                olcVp8Batch = initialConfig.olcVp8Batch?.toString() ?: "",
                olcSeiFps = initialConfig.olcSeiFps?.toString() ?: "",
                olcSeiBatch = initialConfig.olcSeiBatch?.toString() ?: "",
                olcSeiFrag = initialConfig.olcSeiFrag?.toString() ?: "",
                olcSeiAckMs = initialConfig.olcSeiAckMs?.toString() ?: "",
                // csqtt-proxy seam
                csqttPeer = initialConfig.csqttPeer?.takeIf { it.isNotBlank() }
                    ?: csqttPeerFromEndpoint(initialConfig),
                csqttVkHashes = initialConfig.csqttVkHashes ?: "",
                csqttVkSession = initialConfig.csqttVkSession ?: "",
                csqttPassword = initialConfig.csqttPassword ?: "",
                csqttTurn = initialConfig.csqttTurn ?: "",
                csqttTurnPort = initialConfig.csqttTurnPort ?: "",
                csqttCustomTurnIps = initialConfig.csqttCustomTurnIps ?: "",
                csqttWorkers = initialConfig.csqttWorkers?.toString() ?: "",
                csqttObfs = initialConfig.csqttObfs ?: "",
                csqttTurnTransport = initialConfig.csqttTurnTransport ?: "",
                csqttSrtpMode = initialConfig.csqttSrtpMode ?: "",
                csqttFingerprint = initialConfig.csqttFingerprint ?: "",
                csqttClientIds = initialConfig.csqttClientIds ?: "",
                csqttCaptchaMode = initialConfig.csqttCaptchaMode ?: "",
                csqttVkAuthMode = initialConfig.csqttVkAuthMode ?: "",
                csqttGeneration = initialConfig.csqttGeneration?.toString() ?: "",
                csqttSalt = initialConfig.csqttSalt ?: ""
            )

        fun from(
            initialConfig: ProfileItem
        ): ServerUiState = fromProfileItem(initialConfig)

        // ProfileItem stores these three text inputs as integers, losing empty or unfinished values.
        val Saver = listSaver<ServerUiState, String>(
            save = { listOf(JsonUtil.toJson(it.draftSnapshot()), it.mtu, it.kcpMtu, it.kcpTti) },
            restore = { (json, mtuText, kcpMtuText, kcpTtiText) ->
                JsonUtil.fromJsonSafe(json, ProfileItem::class.java)?.let { profile ->
                    fromProfileItem(profile).apply {
                        mtu = mtuText
                        kcpMtu = kcpMtuText
                        kcpTti = kcpTtiText
                    }
                }
            }
        )
    }
}
