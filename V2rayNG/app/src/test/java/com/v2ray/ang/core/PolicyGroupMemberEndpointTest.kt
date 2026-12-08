package com.v2ray.ang.core

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.olcrtc.OlcFmt
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PolicyGroupMemberEndpointTest {

    /** A real olcrtc profile: the room sits in `server` for display only. */
    private fun olcrtc(room: String): ProfileItem = OlcFmt.parse(
        "olcrtc://telemost?vp8channel@$room" +
            "#ad47504803b874e07cdb88c2ae1b058bdbe76103d24abb7e10ee64e704390e70"
    )!!

    @Test
    fun olcrtcRoomIdIsRoutableEvenThoughItIsNeitherIpNorUrl() {
        // Regression: the room id failed the IP/URL check, so every OLCRTC profile was dropped
        // from policy groups and chains - including the two rooms meant to be balanced.
        val member = olcrtc("0034268418")

        assertNotNull(member.server)
        assertTrue(CoreConfigContextBuilder.profileReachesOutbound(member))
    }

    @Test
    fun olcrtcRoomUrlHostIsRoutable() {
        val member = olcrtc("https://telemost.yandex.ru/j/123456")

        assertTrue(CoreConfigContextBuilder.profileReachesOutbound(member))
    }

    @Test
    fun olcrtcProfileWithoutRoomIsRefused() {
        // The IP/URL gate sits behind the empty check; an empty room can never be an outbound.
        val member = ProfileItem.create(EConfigType.OLCRTC).apply { server = "" }

        assertFalse(CoreConfigContextBuilder.profileReachesOutbound(member))
    }

    @Test
    fun olcrtcRoomListIsRoutableWithoutADisplayServer() {
        // A profile added by hand never fills `server` (the editor hides it); the room list plus
        // the key is what the outbound needs.
        val member = ProfileItem.create(EConfigType.OLCRTC).apply {
            olcRoom = "0034268418, 8199674002"
            olcKey = "ad47504803b874e07cdb88c2ae1b058bdbe76103d24abb7e10ee64e704390e70"
        }

        assertTrue(CoreConfigContextBuilder.profileReachesOutbound(member))
    }

    @Test
    fun olcrtcProfileWithoutKeyIsRefused() {
        val member = ProfileItem.create(EConfigType.OLCRTC).apply { olcRoom = "0034268418" }

        assertFalse(CoreConfigContextBuilder.profileReachesOutbound(member))
    }

    @Test
    fun emptyServerIsRefusedForOrdinaryTransport() {
        val member = ProfileItem.create(EConfigType.VMESS).apply { server = "" }

        assertFalse(CoreConfigContextBuilder.profileReachesOutbound(member))
    }
}
