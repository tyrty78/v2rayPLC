package com.v2ray.ang.ui.mobile.server

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import com.v2ray.ang.R
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.trusttunnel.TtOptions
import com.v2ray.ang.ui.mobile.compose.FormDropdownField
import com.v2ray.ang.ui.mobile.compose.FormTextField
import com.v2ray.ang.ui.mobile.compose.SettingsSwitchItem

/**
 * Editor for a TrustTunnel profile. Credentials reuse the existing user/password fields; the
 * address/port basic fields hold the first endpoint address, while the full list lives in
 * ttAddresses. Endpoint options map to the dedicated tt* ProfileItem fields
 * (see docs/trusttunnel/DESIGN.md). TrustTunnel tunnels UDP itself, so no UDP workaround is shown.
 */
class ServerTrustTunnelActivity : BaseServerActivity() {

    override val serverConfigType: EConfigType = EConfigType.TRUSTTUNNEL

    @Composable
    override fun ScreenContent() {
        val uiState = rememberSaveable(saver = ServerUiState.Saver) {
            ServerUiState.from(initialConfig = initialConfig)
        }.apply {
            configType = serverConfigType
            if (ttTlsProfile !in TtOptions.TLS_PROFILES) {
                ttTlsProfile = TtOptions.DEFAULT_TLS_PROFILE
            }
            if (ttUpstreamProtocol !in TtOptions.UPSTREAM_PROTOCOLS) {
                ttUpstreamProtocol = TtOptions.DEFAULT_UPSTREAM_PROTOCOL
            }
        }

        ServerEditorScaffold(
            title = serverConfigType.toString(),
            onSaveClick = { saveServer(uiState) }
        ) {
            CommonBasicFields(uiState)
            TrustTunnelFields(uiState)
        }
    }

    @Composable
    private fun TrustTunnelFields(state: ServerUiState) {
        FormTextField(
            stringResource(R.string.server_lab_tt_addresses),
            state.ttAddresses,
            { state.ttAddresses = it },
            placeholder = "1.2.3.4:443, [2001:db8::1]:8443",
            maxLines = 4
        )
        FormTextField(
            stringResource(R.string.server_lab_tt_hostname),
            state.ttHostname,
            { state.ttHostname = it },
            placeholder = "vpn.example.com"
        )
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
        FormTextField(
            stringResource(R.string.server_lab_tt_custom_sni),
            state.ttCustomSni,
            { state.ttCustomSni = it }
        )
        FormDropdownField(
            stringResource(R.string.server_lab_tt_tls_profile),
            state.ttTlsProfile,
            TtOptions.TLS_PROFILES,
            { state.ttTlsProfile = it }
        )
        FormDropdownField(
            stringResource(R.string.server_lab_tt_upstream_protocol),
            state.ttUpstreamProtocol,
            TtOptions.UPSTREAM_PROTOCOLS,
            { state.ttUpstreamProtocol = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_tt_client_random),
            state.ttClientRandom,
            { state.ttClientRandom = it },
            placeholder = "prefix[/mask]"
        )
        FormTextField(
            stringResource(R.string.server_lab_tt_client_random_auth_key),
            state.ttClientRandomAuthKey,
            { state.ttClientRandomAuthKey = it }
        )
        SettingsSwitchItem(
            title = stringResource(R.string.server_lab_tt_anti_dpi),
            checked = state.ttAntiDpi,
            onCheckedChange = { state.ttAntiDpi = it }
        )
        SettingsSwitchItem(
            title = stringResource(R.string.server_lab_tt_skip_verification),
            checked = state.ttSkipVerification,
            onCheckedChange = { state.ttSkipVerification = it }
        )
        SettingsSwitchItem(
            title = stringResource(R.string.server_lab_tt_has_ipv6),
            checked = state.ttHasIpv6,
            onCheckedChange = { state.ttHasIpv6 = it }
        )
        FormTextField(
            stringResource(R.string.server_lab_tt_certificate),
            state.ttCertificate,
            { state.ttCertificate = it },
            placeholder = "-----BEGIN CERTIFICATE-----",
            maxLines = 8
        )
        FormTextField(
            stringResource(R.string.server_lab_tt_dns_upstreams),
            state.ttDnsUpstreams,
            { state.ttDnsUpstreams = it },
            placeholder = "1.1.1.1, tls://dns.example.com",
            maxLines = 3
        )
        FormTextField(
            stringResource(R.string.server_lab_tt_subscription_url),
            state.ttSubscriptionUrl,
            { state.ttSubscriptionUrl = it },
            placeholder = "https://sub.example.com/feed"
        )
    }
}