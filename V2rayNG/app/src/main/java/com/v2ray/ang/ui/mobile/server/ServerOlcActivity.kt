package com.v2ray.ang.ui.mobile.server

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.v2ray.ang.R
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.olcrtc.OlcOptions
import com.v2ray.ang.ui.mobile.compose.FormDropdownField
import com.v2ray.ang.ui.mobile.compose.FormTextField

/**
 * Editor for an olcrtc profile. The endpoint is a WebRTC conference room on a carrier
 * (jitsi/telemost/wbstream), not an address:port, so the basic address/port fields are
 * hidden here: server/serverPort keep the first room's URL host (or the raw room id) as
 * display identity only, while the dedicated olc* ProfileItem fields carry the rooms, the
 * 64-hex key and the transport tuning (see docs/olcrtc/DESIGN.md). The room field takes a
 * comma-separated list: each room becomes its own client process and the core balances
 * traffic across them. olcrtc tunnels TCP only, so the naive-style UDP workaround is
 * applied by the core config builder.
 */
class ServerOlcActivity : BaseServerActivity() {

    override val serverConfigType: EConfigType = EConfigType.OLCRTC

    @Composable
    override fun ScreenContent() {
        val uiState = rememberSaveable(saver = ServerUiState.Saver) {
            ServerUiState.from(initialConfig = initialConfig)
        }.apply {
            configType = serverConfigType
            if (olcAuth.isBlank()) olcAuth = OlcOptions.DEFAULT_AUTH
            if (olcTransport.isBlank()) olcTransport = OlcOptions.DEFAULT_TRANSPORT
        }

        ServerEditorScaffold(
            title = serverConfigType.toString(),
            onSaveClick = { saveServer(uiState) }
        ) {
            CommonBasicFields(uiState, showEndpointFields = false)
            OlcFields(uiState)
        }
    }

    @Composable
    private fun OlcFields(state: ServerUiState) {
        FormDropdownField(
            stringResource(R.string.server_lab_olc_auth),
            state.olcAuth,
            OlcOptions.AUTH_PROVIDERS,
            { state.olcAuth = it }
        )
        FormDropdownField(
            stringResource(R.string.server_lab_olc_transport),
            state.olcTransport,
            OlcOptions.TRANSPORTS,
            { state.olcTransport = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_olc_room),
            state.olcRoom,
            { state.olcRoom = it },
            placeholder = "https://meet.jit.si/room",
            maxLines = 3
        )
        FormTextField(
            stringResource(R.string.server_lab_olc_key),
            state.olcKey,
            { state.olcKey = it },
            placeholder = "0123456789abcdef… (64 hex)"
        )
        if (state.olcAuth == "wbstream") {
            FormTextField(
                stringResource(R.string.server_lab_olc_token),
                state.olcToken,
                { state.olcToken = it }
            )
        }
        FormTextField(
            stringResource(R.string.server_lab_olc_dns),
            state.olcDns,
            { state.olcDns = it },
            placeholder = OlcOptions.DEFAULT_DNS
        )
        when (state.olcTransport) {
            "vp8channel" -> {
                FormTextField(
                    stringResource(R.string.server_lab_olc_vp8_fps),
                    state.olcVp8Fps,
                    { state.olcVp8Fps = it },
                    keyboardType = KeyboardType.Number,
                    placeholder = OlcOptions.DEFAULT_VP8_FPS.toString()
                )
                FormTextField(
                    stringResource(R.string.server_lab_olc_vp8_batch),
                    state.olcVp8Batch,
                    { state.olcVp8Batch = it },
                    keyboardType = KeyboardType.Number,
                    placeholder = OlcOptions.DEFAULT_VP8_BATCH.toString()
                )
            }
            "seichannel" -> {
                FormTextField(
                    stringResource(R.string.server_lab_olc_sei_fps),
                    state.olcSeiFps,
                    { state.olcSeiFps = it },
                    keyboardType = KeyboardType.Number,
                    placeholder = OlcOptions.DEFAULT_SEI_FPS.toString()
                )
                FormTextField(
                    stringResource(R.string.server_lab_olc_sei_batch),
                    state.olcSeiBatch,
                    { state.olcSeiBatch = it },
                    keyboardType = KeyboardType.Number,
                    placeholder = OlcOptions.DEFAULT_SEI_BATCH.toString()
                )
                FormTextField(
                    stringResource(R.string.server_lab_olc_sei_frag),
                    state.olcSeiFrag,
                    { state.olcSeiFrag = it },
                    keyboardType = KeyboardType.Number,
                    placeholder = OlcOptions.DEFAULT_SEI_FRAG.toString()
                )
                FormTextField(
                    stringResource(R.string.server_lab_olc_sei_ack),
                    state.olcSeiAckMs,
                    { state.olcSeiAckMs = it },
                    keyboardType = KeyboardType.Number,
                    placeholder = OlcOptions.DEFAULT_SEI_ACK_MS.toString()
                )
            }
        }
    }
}