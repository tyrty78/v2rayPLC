package com.v2ray.ang.ui.mobile.server

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.v2ray.ang.R
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.naive.NaiveOptions
import com.v2ray.ang.ui.mobile.compose.FormDropdownField
import com.v2ray.ang.ui.mobile.compose.FormTextField

/**
 * Editor for a NaiveProxy profile. The upstream transport (https/quic) is stored in
 * ProfileItem.network; credentials reuse the existing user/password fields. Advanced naive
 * options reuse existing ProfileItem fields (see docs/naiveproxy/DESIGN.md §5):
 * headers -> extra-headers (CRLF-separated), host -> host-resolver-rules,
 * mode -> insecure-concurrency.
 */
class ServerNaiveActivity : BaseServerActivity() {

    override val serverConfigType: EConfigType = EConfigType.NAIVE

    @Composable
    override fun ScreenContent() {
        val uiState = rememberSaveable(saver = ServerUiState.Saver) {
            ServerUiState.from(initialConfig = initialConfig)
        }.apply {
            configType = serverConfigType
            if (network !in listOf(NaiveOptions.TRANSPORT_HTTPS, NaiveOptions.TRANSPORT_QUIC)) {
                network = NaiveOptions.TRANSPORT_HTTPS
            }
        }

        ServerEditorScaffold(
            title = serverConfigType.toString(),
            onSaveClick = { saveServer(uiState) }
        ) {
            CommonBasicFields(uiState)
            NaiveProtocolFields(uiState)
        }
    }

    @Composable
    private fun NaiveProtocolFields(state: ServerUiState) {
        FormTextField(
            stringResource(R.string.server_lab_security4),
            state.username,
            { state.username = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_id4),
            state.password,
            { state.password = it }
        )
        FormDropdownField(
            stringResource(R.string.server_lab_network),
            state.network,
            listOf(NaiveOptions.TRANSPORT_HTTPS, NaiveOptions.TRANSPORT_QUIC),
            { state.network = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_naive_extra_headers),
            state.headers,
            { state.headers = it },
            placeholder = "Header-Name: value",
            maxLines = 6
        )
        FormTextField(
            stringResource(R.string.server_lab_naive_host_resolver),
            state.host,
            { state.host = it },
            placeholder = "MAP proxy.example.com 1.2.3.4"
        )
        FormTextField(
            stringResource(R.string.server_lab_naive_concurrency),
            state.mode,
            { state.mode = it },
            keyboardType = KeyboardType.Number,
            supportingText = stringResource(R.string.server_lab_naive_concurrency_hint)
        )
    }
}