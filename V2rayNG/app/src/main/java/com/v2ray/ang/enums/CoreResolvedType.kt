package com.v2ray.ang.enums

/** Runtime type used during config assembly only. */
enum class CoreResolvedType {
    NORMAL,
    POLICYGROUP,

    // olcrtc-proxy seam: one profile with several equivalent endpoints (an OLCRTC profile
    // naming several carrier rooms). Every endpoint becomes its own outbound and a balancer
    // picks among them, while routing keeps addressing the profile as one target.
    BALANCED,
    PROXYCHAIN,
}