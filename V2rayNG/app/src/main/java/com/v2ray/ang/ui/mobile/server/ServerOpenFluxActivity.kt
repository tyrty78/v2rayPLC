package com.v2ray.ang.ui.mobile.server

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import com.v2ray.ang.R
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.openflux.OfOptions
import com.v2ray.ang.ui.mobile.compose.FormDropdownField
import com.v2ray.ang.ui.mobile.compose.FormTextField

/**
 * Editor for an OpenFlux profile. OpenFlux has no endpoint address of its own: the carrier
 * resource (a Telemost meeting link, a Yandex/Mail.ru document URL, a Cups room list, or
 * `host:port` for the direct carrier) is the endpoint, and the exit node owns egress through its
 * local xray. `server`/`serverPort` only carry the carrier host for the profile list, so the
 * basic address/port inputs are hidden (same shape as the OLCRTC editor).
 * See docs/openflux/DESIGN.md.
 */
class ServerOpenFluxActivity : BaseServerActivity() {

    override val serverConfigType: EConfigType = EConfigType.OPENFLUX

    @Composable
    override fun ScreenContent() {
        val uiState = rememberSaveable(saver = ServerUiState.Saver) {
            ServerUiState.from(initialConfig = initialConfig)
        }.apply {
            configType = serverConfigType
            if (ofTransport !in OfOptions.TRANSPORTS) {
                ofTransport = OfOptions.DEFAULT_TRANSPORT
            }
        }

        ServerEditorScaffold(
            title = serverConfigType.toString(),
            onSaveClick = { saveServer(uiState) }
        ) {
            CommonBasicFields(uiState, showEndpointFields = false)
            OpenFluxFields(uiState)
        }
    }

    @Composable
    private fun OpenFluxFields(state: ServerUiState) {
        FormDropdownField(
            stringResource(R.string.server_lab_of_transport),
            state.ofTransport,
            OfOptions.TRANSPORTS,
            { state.ofTransport = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_of_url),
            state.ofUrl,
            { state.ofUrl = it },
            placeholder = "https://telemost.yandex.ru/j/00000000000000",
            maxLines = 4
        )
        FormTextField(
            stringResource(R.string.server_lab_of_key),
            state.ofKey,
            { state.ofKey = it },
            placeholder = stringResource(R.string.server_lab_of_key_hint)
        )
    }
}
