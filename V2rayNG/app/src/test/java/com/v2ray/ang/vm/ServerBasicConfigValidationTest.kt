package com.v2ray.ang.vm

import android.app.Application
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.ui.mobile.server.ServerUiState
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

class ServerBasicConfigValidationTest {

    private val viewModel = ServerViewModel(mock<Application>())

    @Test
    fun olcrtcSavesWithoutTheDisplayOnlyEndpoint() {
        val state = ServerUiState(
            configType = EConfigType.OLCRTC,
            remarks = "room",
            address = "",
            port = ""
        )

        assertTrue(viewModel.validateBasicConfig(state))
        assertFalse(state.isAddressError)
        assertFalse(state.isPortError)
    }

    @Test
    fun olcrtcStillRequiresRemarks() {
        val state = ServerUiState(configType = EConfigType.OLCRTC, remarks = " ")

        assertFalse(viewModel.validateBasicConfig(state))
        assertTrue(state.isRemarksError)
        assertFalse(state.isAddressError)
    }

    @Test
    fun csqttSavesWithoutTheDuplicateEndpoint() {
        val state = ServerUiState(
            configType = EConfigType.CSQTT,
            remarks = "vk",
            address = "",
            port = "",
            csqttPeer = "1.2.3.4:46000"
        )

        assertTrue(viewModel.validateBasicConfig(state))
        assertFalse(state.isAddressError)
        assertFalse(state.isPortError)
    }

    @Test
    fun vmessRequiresAddressAndPort() {
        val state = ServerUiState(
            configType = EConfigType.VMESS,
            remarks = "server",
            address = "",
            port = ""
        )

        assertFalse(viewModel.validateBasicConfig(state))
        assertTrue(state.isAddressError)
        assertTrue(state.isPortError)
    }

    @Test
    fun hysteria2KeepsTheAddressRequirementAndSkipsThePort() {
        val state = ServerUiState(
            configType = EConfigType.HYSTERIA2,
            remarks = "server",
            address = "",
            port = ""
        )

        assertFalse(viewModel.validateBasicConfig(state))
        assertTrue(state.isAddressError)
        assertFalse(state.isPortError)
    }
}
