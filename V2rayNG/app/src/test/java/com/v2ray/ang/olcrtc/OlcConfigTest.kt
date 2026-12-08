package com.v2ray.ang.olcrtc

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OlcConfigTest {

    // appendLine uses the platform separator; normalize so multi-line assertions are stable.
    private fun render(e: OlcEndpoint, dataDir: String) = OlcConfig.render(e, dataDir).replace("\r\n", "\n")

    private fun endpoint() = OlcEndpoint(
        localPort = 10808,
        auth = "jitsi",
        transport = "datachannel",
        room = "https://meet.example.org/myroom",
        key = "d823fa01cb3e0609b67322f7cf984c4ee2e4ce2e294936fc24ef38c9e59f4799",
    )

    @Test
    fun rendersRequiredCncSections() {
        val yaml = render(endpoint(), "/data/user/0/app/files/olcrtc-data")
        assertTrue(yaml.contains("mode: cnc"))
        assertTrue(yaml.contains("  provider: \"jitsi\""))
        assertTrue(yaml.contains("  id: \"https://meet.example.org/myroom\""))
        assertTrue(yaml.contains("  key: \"d823fa01cb3e0609b67322f7cf984c4ee2e4ce2e294936fc24ef38c9e59f4799\""))
        assertTrue(yaml.contains("  transport: \"datachannel\""))
        assertTrue(yaml.contains("  dns: \"8.8.8.8:53\""))
        assertTrue(yaml.contains("  host: \"127.0.0.1\""))
        assertTrue(yaml.contains("  port: 10808"))
        assertTrue(yaml.contains("data: \"/data/user/0/app/files/olcrtc-data\""))
        assertTrue(yaml.contains("debug: false"))
        // No transport tuning sections when nothing is configured.
        assertFalse(yaml.contains("vp8:"))
        assertFalse(yaml.contains("sei:"))
        assertFalse(yaml.contains("token:"))
    }

    @Test
    fun rendersVp8TuningOnlyForVp8Transport() {
        val yaml = render(
            endpoint().copy(transport = "vp8channel", vp8Fps = 60, vp8Batch = 32, seiFps = 10),
            "/d"
        )
        assertTrue(yaml.contains("vp8:\n  fps: 60\n  batch_size: 32\n"))
        assertFalse(yaml.contains("sei:"))
    }

    @Test
    fun doesNotEmitTheSeparateControlTrack() {
        val yaml = render(endpoint().copy(transport = "vp8channel"), "/d")
        // The client-side split needs a plugin built from the patched olcrtc sources and its
        // data plane did not survive a device check (DESIGN §10); the YAML keeps only the
        // tuning keys the shipped CLI accepts.
        assertFalse(yaml.contains("vp8:"))

        val tuned = render(endpoint().copy(transport = "vp8channel", vp8Fps = 30, vp8Batch = 64), "/d")
        assertTrue(tuned.contains("vp8:\n  fps: 30\n  batch_size: 64\n"))
        assertFalse(tuned.contains("separate_control_track"))
    }

    @Test
    fun rendersSeiTuningOnlyForSeiTransport() {
        val yaml = render(
            endpoint().copy(transport = "seichannel", seiFps = 30, seiBatch = 64, seiFrag = 900, seiAckMs = 2000),
            "/d"
        )
        assertTrue(yaml.contains("sei:\n  fps: 30\n  batch_size: 64\n  fragment_size: 900\n  ack_timeout_ms: 2000\n"))
        assertFalse(yaml.contains("vp8:"))
    }

    @Test
    fun rendersTokenOnlyWhenSet() {
        val yaml = render(endpoint().copy(auth = "wbstream", token = "tok123"), "/d")
        assertTrue(yaml.contains("  token: \"tok123\""))
    }

    @Test
    fun escapesQuotesBackslashesAndControlChars() {
        val yaml = render(endpoint().copy(room = "a\"b\\c\nd\te"), "/d")
        assertTrue(yaml.contains("  id: \"a\\\"b\\\\c\\nd\\te\""))
    }

    @Test
    fun customDnsIsEmitted() {
        val yaml = render(endpoint().copy(dns = "1.1.1.1:53"), "/d")
        assertTrue(yaml.contains("  dns: \"1.1.1.1:53\""))
    }
}