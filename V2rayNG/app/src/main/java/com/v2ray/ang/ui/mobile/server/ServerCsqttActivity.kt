package com.v2ray.ang.ui.mobile.server

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.v2ray.ang.R
import com.v2ray.ang.csqtt.CsqttOptions
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.ui.mobile.compose.FormDropdownField
import com.v2ray.ang.ui.mobile.compose.FormTextField

/**
 * Editor for a csqtt profile. csqtt is a packet-level TURN/RTP tunnel through a VK call:
 * the peer is the csqtt server address:port, plus VK call hashes and a tunnel password.
 * The basic address/port fields are display-only (peer host/port); dedicated csqtt* fields
 * carry the endpoint (see docs/csqtt/DESIGN.md). csqtt owns the TUN device, so Xray runs
 * only as a lifecycle anchor for this profile.
 */
class ServerCsqttActivity : BaseServerActivity() {

    override val serverConfigType: EConfigType = EConfigType.CSQTT

    @Composable
    override fun ScreenContent() {
        val uiState = rememberSaveable(saver = ServerUiState.Saver) {
            ServerUiState.from(initialConfig = initialConfig)
        }.apply {
            configType = serverConfigType
            if (csqttObfs.isBlank()) csqttObfs = CsqttOptions.DEFAULT_OBFS
            if (csqttTurnTransport.isBlank()) csqttTurnTransport = CsqttOptions.DEFAULT_TURN_TRANSPORT
            if (csqttSrtpMode.isBlank()) csqttSrtpMode = CsqttOptions.DEFAULT_SRTP_MODE
            if (csqttFingerprint.isBlank()) csqttFingerprint = CsqttOptions.DEFAULT_FINGERPRINT
            if (csqttCaptchaMode.isBlank()) csqttCaptchaMode = CsqttOptions.DEFAULT_CAPTCHA_MODE
            if (csqttVkAuthMode.isBlank()) csqttVkAuthMode = CsqttOptions.DEFAULT_VK_AUTH_MODE
        }

        ServerEditorScaffold(
            title = serverConfigType.toString(),
            onSaveClick = { saveServer(uiState) }
        ) {
            CommonBasicFields(uiState)
            CsqttFields(uiState)
        }
    }

    @Composable
    private fun CsqttFields(state: ServerUiState) {
        FormTextField(
            stringResource(R.string.server_lab_csqtt_peer),
            state.csqttPeer,
            { state.csqttPeer = it },
            placeholder = "1.2.3.4:46000"
        )
        FormTextField(
            stringResource(R.string.server_lab_csqtt_vk_hashes),
            state.csqttVkHashes,
            { state.csqttVkHashes = it },
            placeholder = "-Wabc,-Wdef",
            maxLines = 3
        )
        FormTextField(
            stringResource(R.string.server_lab_csqtt_vk_session),
            state.csqttVkSession,
            { state.csqttVkSession = it },
            placeholder = "vk1.a.…",
            maxLines = 3
        )
        FormTextField(
            stringResource(R.string.server_lab_csqtt_password),
            state.csqttPassword,
            { state.csqttPassword = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_csqtt_turn),
            state.csqttTurn,
            { state.csqttTurn = it },
            placeholder = "turn.example.com"
        )
        FormTextField(
            stringResource(R.string.server_lab_csqtt_turn_port),
            state.csqttTurnPort,
            { state.csqttTurnPort = it },
            keyboardType = KeyboardType.Number
        )
        FormTextField(
            stringResource(R.string.server_lab_csqtt_custom_turn_ips),
            state.csqttCustomTurnIps,
            { state.csqttCustomTurnIps = it },
            maxLines = 2
        )
        FormTextField(
            stringResource(R.string.server_lab_csqtt_workers),
            state.csqttWorkers,
            { state.csqttWorkers = it },
            keyboardType = KeyboardType.Number,
            placeholder = CsqttOptions.DEFAULT_WORKERS.toString()
        )
        FormDropdownField(
            stringResource(R.string.server_lab_csqtt_obfs),
            state.csqttObfs,
            CsqttOptions.OBFS_MODES,
            { state.csqttObfs = it }
        )
        FormDropdownField(
            stringResource(R.string.server_lab_csqtt_turn_transport),
            state.csqttTurnTransport,
            CsqttOptions.TURN_TRANSPORTS,
            { state.csqttTurnTransport = it }
        )
        FormDropdownField(
            stringResource(R.string.server_lab_csqtt_srtp_mode),
            state.csqttSrtpMode,
            CsqttOptions.SRTP_MODES,
            { state.csqttSrtpMode = it }
        )
        FormDropdownField(
            stringResource(R.string.server_lab_csqtt_fingerprint),
            state.csqttFingerprint,
            CsqttOptions.FINGERPRINTS,
            { state.csqttFingerprint = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_csqtt_client_ids),
            state.csqttClientIds,
            { state.csqttClientIds = it },
            placeholder = CsqttOptions.DEFAULT_CLIENT_IDS
        )
        FormDropdownField(
            stringResource(R.string.server_lab_csqtt_captcha_mode),
            state.csqttCaptchaMode,
            CsqttOptions.CAPTCHA_MODES,
            { state.csqttCaptchaMode = it }
        )
        FormDropdownField(
            stringResource(R.string.server_lab_csqtt_vk_auth_mode),
            state.csqttVkAuthMode,
            CsqttOptions.VK_AUTH_MODES,
            { state.csqttVkAuthMode = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_csqtt_generation),
            state.csqttGeneration,
            { state.csqttGeneration = it },
            keyboardType = KeyboardType.Number
        )
        FormTextField(
            stringResource(R.string.server_lab_csqtt_salt),
            state.csqttSalt,
            { state.csqttSalt = it }
        )
    }
}