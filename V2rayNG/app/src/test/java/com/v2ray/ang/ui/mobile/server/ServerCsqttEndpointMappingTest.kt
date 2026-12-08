package com.v2ray.ang.ui.mobile.server

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ServerCsqttEndpointMappingTest {

    @Test
    fun theSavedProfileMirrorsThePeerIntoTheDisplayAddressAndPort() {
        // The editor shows one peer field; the profile list still reads server:serverPort.
        val state = ServerUiState(configType = EConfigType.CSQTT).apply {
            remarks = "vk"
            csqttPeer = "78.24.222.146:46000"
            csqttPassword = "pw"
            csqttVkSession = "vk1.a.token"
        }

        val config = state.toProfileItem(ProfileItem.create(EConfigType.CSQTT))

        assertEquals("78.24.222.146", config.server)
        assertEquals("46000", config.serverPort)
        assertEquals("78.24.222.146:46000", config.csqttPeer)
    }

    @Test
    fun anEndpointTypedOnlyIntoTheOldAddressFieldsBecomesThePeer() {
        // Profiles saved while the editor still had address/port inputs keep working.
        val saved = ProfileItem.create(EConfigType.CSQTT).apply {
            server = "78.24.222.146"
            serverPort = "46000"
            csqttPassword = "pw"
        }

        val state = ServerUiState.fromProfileItem(saved)

        assertEquals("78.24.222.146:46000", state.csqttPeer)
        assertEquals("pw", state.csqttPassword)
    }

    @Test
    fun aStoredPeerIsKeptAsItIs() {
        val saved = ProfileItem.create(EConfigType.CSQTT).apply {
            server = "78.24.222.146"
            serverPort = "46000"
            csqttPeer = "csqtt.example.com:443"
        }

        assertEquals("csqtt.example.com:443", ServerUiState.fromProfileItem(saved).csqttPeer)
    }
}
