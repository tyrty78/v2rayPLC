package com.v2ray.ang.csqtt

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CsqttOptionsTest {

    private fun profile(): ProfileItem = ProfileItem.create(EConfigType.CSQTT).apply {
        csqttPeer = "1.2.3.4:46000"
        csqttVkHashes = "-Wabc,-Wdef"
        csqttPassword = "secret"
    }

    @Test
    fun canConnectRequiresPeerHashesAndPassword() {
        assertTrue(CsqttOptions.canConnect(profile()))
        assertFalse(CsqttOptions.canConnect(ProfileItem.create(EConfigType.CSQTT)))
        val noPw = profile().apply { csqttPassword = null }
        assertFalse(CsqttOptions.canConnect(noPw))
    }

    @Test
    fun defaultsAppliedWhenUnset() {
        val e = CsqttOptions.endpoint(profile())
        assertEquals(CsqttOptions.DEFAULT_WORKERS, e.workers)
        assertEquals(CsqttOptions.DEFAULT_OBFS, e.obfs)
        assertEquals(CsqttOptions.DEFAULT_TURN_TRANSPORT, e.turnTransport)
        assertEquals(CsqttOptions.DEFAULT_SRTP_MODE, e.srtpMode)
        assertEquals(CsqttOptions.DEFAULT_FINGERPRINT, e.fingerprint)
        assertEquals(CsqttOptions.DEFAULT_CLIENT_IDS, e.clientIds)
        assertEquals(CsqttOptions.DEFAULT_CAPTCHA_MODE, e.captchaMode)
        assertEquals(CsqttOptions.DEFAULT_VK_AUTH_MODE, e.vkAuthMode)
    }

    @Test
    fun buildArgsHasRequiredFlagsAndNoPassword() {
        val args = CsqttOptions.buildArgs(CsqttOptions.endpoint(profile()))
        assertTrue(args.contains("--peer"))
        assertTrue(args.contains("1.2.3.4:46000"))
        assertTrue(args.contains("--vk"))
        assertTrue(args.contains("-Wabc,-Wdef"))
        assertTrue(args.contains("--tun-uds"))
        assertTrue(args.contains(CsqttOptions.TUN_UDS_NAME))
        assertFalse(args.contains("secret"))
        assertFalse(args.contains("--password"))
    }

    @Test
    fun environmentCarriesPasswordAndEvents() {
        val env = CsqttOptions.environment(CsqttOptions.endpoint(profile()), "/data/app/lib")
        assertEquals("secret", env["CSQTT_PASSWORD"])
        assertEquals("1", env["CSQTT_EVENTS"])
        assertEquals("/data/app/lib", env["LD_LIBRARY_PATH"])
    }

    @Test
    fun workerCountIsBounded() {
        assertEquals(4, CsqttOptions.workers(profile().apply { csqttWorkers = 4 }))
        assertEquals(CsqttOptions.DEFAULT_WORKERS, CsqttOptions.workers(profile().apply { csqttWorkers = 0 }))
        assertEquals(CsqttOptions.DEFAULT_WORKERS, CsqttOptions.workers(profile().apply { csqttWorkers = -5 }))
        assertEquals(CsqttOptions.MAX_WORKERS, CsqttOptions.workers(profile().apply { csqttWorkers = 1_000_000 }))
        assertEquals(CsqttOptions.MAX_WORKERS, CsqttOptions.clampWorkers(CsqttOptions.MAX_WORKERS + 1))
        assertEquals(CsqttOptions.DEFAULT_WORKERS, CsqttOptions.clampWorkers(null))
    }

    @Test
    fun invalidEnumValuesFallBackToDefaults() {
        val p = profile().apply {
            csqttTurnTransport = "bogus"
            csqttSrtpMode = "bogus"
            csqttFingerprint = "bogus"
        }
        val e = CsqttOptions.endpoint(p)
        assertEquals(CsqttOptions.DEFAULT_TURN_TRANSPORT, e.turnTransport)
        assertEquals(CsqttOptions.DEFAULT_SRTP_MODE, e.srtpMode)
        assertEquals(CsqttOptions.DEFAULT_FINGERPRINT, e.fingerprint)
    }

    @Test
    fun aSessionAloneIsEnoughToConnect() {
        // VK disabled anonymous joins, so a profile with cookies and no call hashes is valid.
        val p = profile().apply {
            csqttVkHashes = null
            csqttVkSession = "vk1.a.token"
        }

        assertTrue(CsqttOptions.canConnect(p))
        assertFalse(CsqttOptions.canConnect(profile().apply { csqttPassword = null }))
    }

    @Test
    fun theAccountPathSwitchesTheHashModeAndDropsGuestHashes() {
        val e = CsqttOptions.endpoint(profile(), vkToken = "vk1.a.token")

        val args = CsqttOptions.buildArgs(e)

        assertEquals("auto_js", args[args.indexOf("--vk-hash-mode") + 1])
        assertEquals(CsqttOptions.VK_AUTH_MODE_AUTO_JS, e.vkAuthMode)
        assertEquals(CsqttOptions.VK_AUTH_MODE_AUTO_JS, args[args.indexOf("--vk-auth-mode") + 1])
        // The client takes the hashes from the token it creates a call with.
        assertFalse(args.contains("--vk"))
        assertFalse(args.contains("--Wabc"))
        assertFalse(args.contains("vk1.a.token"))
    }

    @Test
    fun aGuestProfileKeepsTheManualHashMode() {
        val args = CsqttOptions.buildArgs(CsqttOptions.endpoint(profile()))

        assertEquals("manual", args[args.indexOf("--vk-hash-mode") + 1])
        assertEquals("-Wabc,-Wdef", args[args.indexOf("--vk") + 1])
        assertFalse(args.contains("auto_js"))
    }

    @Test
    fun theSessionIsCarriedWithoutBeingResolved() {
        // endpoint() stays pure: the network exchange happens on the start path.
        val p = profile().apply { csqttVkSession = "p=P1; remixsid=R1" }
        val e = CsqttOptions.endpoint(p)

        assertEquals("p=P1; remixsid=R1", e.vkSession)
        assertEquals(null, e.vkToken)
        assertEquals(CsqttOptions.DEFAULT_VK_AUTH_MODE, e.vkAuthMode)
    }

    @Test
    fun thePeerSplitsIntoHostAndPort() {
        assertEquals("1.2.3.4" to "46000", CsqttOptions.splitPeer("1.2.3.4:46000"))
        assertEquals("csqtt.example.com" to "443", CsqttOptions.splitPeer(" csqtt.example.com:443 "))
        assertEquals("[::1]" to "46000", CsqttOptions.splitPeer("[::1]:46000"))
    }

    @Test
    fun aPeerWithoutAHostOrAValidPortIsRejected() {
        assertNull(CsqttOptions.splitPeer(""))
        assertNull(CsqttOptions.splitPeer("1.2.3.4"))
        assertNull(CsqttOptions.splitPeer("1.2.3.4:"))
        assertNull(CsqttOptions.splitPeer(":46000"))
        assertNull(CsqttOptions.splitPeer("1.2.3.4:0"))
        assertNull(CsqttOptions.splitPeer("1.2.3.4:70000"))
        assertNull(CsqttOptions.splitPeer("1.2.3.4:port"))
    }
}