package com.v2ray.ang.enums

import com.v2ray.ang.AppConfig

enum class EConfigType(val value: Int, val protocolScheme: String) {
    VMESS(1, AppConfig.VMESS),
    CUSTOM(2, AppConfig.CUSTOM),
    SHADOWSOCKS(3, AppConfig.SHADOWSOCKS),
    SOCKS(4, AppConfig.SOCKS),
    VLESS(5, AppConfig.VLESS),
    TROJAN(6, AppConfig.TROJAN),
    WIREGUARD(7, AppConfig.WIREGUARD),

    //    TUIC(8, AppConfig.TUIC),
    HYSTERIA2(9, AppConfig.HYSTERIA2),
    HYSTERIA(900, AppConfig.HYSTERIA),
    HTTP(10, AppConfig.HTTP),
    MASQUE(11, AppConfig.MASQUE),
    // naive-proxy seam: fork-local stable id (110), outside upstream ranges. The share scheme
    // is transport-dependent (naive+https / naive+quic) and is emitted by NaiveFmt.toUri, so
    // protocolScheme is empty here (mirrors CUSTOM); import registers both schemes explicitly.
    NAIVE(110, ""),
    // trusttunnel-proxy seam: fork-local stable id (111), outside upstream ranges. Single share
    // scheme "tt://"; TtFmt.toUri emits the query part and shareConfig prepends protocolScheme.
    TRUSTTUNNEL(111, AppConfig.TRUSTTUNNEL),
    POLICYGROUP(101, AppConfig.CUSTOM),
    PROXYCHAIN(102, AppConfig.CUSTOM),
    CUSTOM_OUTBOUND(103, AppConfig.CUSTOM);

    companion object {
        fun fromInt(value: Int) = entries.firstOrNull { it.value == value }
    }
}
