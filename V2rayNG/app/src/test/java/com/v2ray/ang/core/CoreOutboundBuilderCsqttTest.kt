package com.v2ray.ang.core

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.LogUtil
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

class CoreOutboundBuilderCsqttTest {

    private fun csqtt() = ProfileItem.create(EConfigType.CSQTT).apply {
        remarks = "csqtt"
        server = "white.secprox.ru:46000"
    }

    @Test
    fun csqttProfileIsRefusedInsteadOfBecomingADirectOutbound() {
        // csqtt owns the VPN TUN; a group member or chain hop built from it must not exist,
        // because a bare freedom outbound would send that traffic direct.
        assertNull(CoreOutboundBuilder.convert(csqtt()))
    }

    companion object {
        /** The refusal logs through LogUtil; silence it so no Android or MMKV call runs. */
        @BeforeAll
        @JvmStatic
        fun silenceLogs() {
            LogUtil::class.java.getDeclaredField("cachedMinPriority").apply { isAccessible = true }.set(null, Int.MAX_VALUE)
        }
    }
}
