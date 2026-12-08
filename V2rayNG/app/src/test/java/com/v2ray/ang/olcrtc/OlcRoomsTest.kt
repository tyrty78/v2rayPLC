package com.v2ray.ang.olcrtc

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * One profile may name several carrier rooms (comma-separated); each room is a separate olcrtc
 * client process, and CoreConfigContextBuilder turns them into one balanced outbound set.
 * See docs/olcrtc/DESIGN.md §10.
 */
class OlcRoomsTest {

    private val key = "d823fa01cb3e0609b67322f7cf984c4ee2e4ce2e294936fc24ef38c9e59f4799"

    private fun profile(rooms: String) = ProfileItem.create(EConfigType.OLCRTC).apply {
        olcAuth = "telemost"
        olcTransport = "vp8channel"
        olcRoom = rooms
        olcKey = key
    }

    @Test
    fun splitsTrimsAndDropsBlanksAndDuplicates() {
        assertEquals(
            listOf("111", "https://telemost.yandex.ru/j/2"),
            OlcOptions.rooms(" 111 , https://telemost.yandex.ru/j/2 ,, 111\n")
        )
        assertEquals(emptyList<String>(), OlcOptions.rooms(null))
        assertEquals(emptyList<String>(), OlcOptions.rooms(" , "))
    }

    @Test
    fun newlineSeparatedRoomsAreAccepted() {
        assertEquals(listOf("111", "222"), OlcOptions.rooms("111\n222"))
    }

    @Test
    fun firstRoomIsTheSingleChainOrGroupEndpoint() {
        assertEquals("111", OlcOptions.room(profile("111, 222")))
        assertEquals("", OlcOptions.room(profile("  ")))
    }

    @Test
    fun singleRoomProfileStaysTheSameInstance() {
        val one = profile("111")
        assertSame(one, OlcOptions.roomProfiles(one).single())
    }

    @Test
    fun everyRoomBecomesOneCopyWithSharedSettings() {
        val copies = OlcOptions.roomProfiles(profile("111,222,333"))

        assertEquals(listOf("111", "222", "333"), copies.map { it.olcRoom })
        assertTrue(copies.all { it.olcKey == key })
        assertTrue(copies.all { it.olcAuth == "telemost" })
        assertTrue(copies.all { it.olcTransport == "vp8channel" })
    }

    @Test
    fun roomsBeyondTheLimitAreIgnored() {
        val many = (1..OlcOptions.MAX_ROOMS + 3).joinToString(",")

        assertEquals(OlcOptions.MAX_ROOMS, OlcOptions.roomProfiles(profile(many)).size)
    }

    @Test
    fun displayServerIsTheFirstRoomsIdentity() {
        assertEquals(
            "telemost.yandex.ru",
            OlcFmt.displayServer("https://telemost.yandex.ru/j/1, https://other.example/j/2")
        )
        assertEquals("0034268418", OlcFmt.displayServer("0034268418, 8199674002"))
        assertNull(OlcFmt.displayServer(" "))
    }
}
