package com.v2ray.ang.ui.mobile.server

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.v2ray.ang.R
import com.v2ray.ang.csqtt.CsqttOptions
import com.v2ray.ang.csqtt.CsqttVkLoginActivity
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.ui.mobile.compose.FormDropdownField
import com.v2ray.ang.ui.mobile.compose.FormTextField

/**
 * Editor for a csqtt profile. csqtt is a packet-level TURN/RTP tunnel through a VK call:
 * the peer field is the csqtt server address:port, together with the VK account session and
 * the tunnel password. The basic address/port fields stay hidden because the peer already
 * carries them (see docs/csqtt/DESIGN.md), and the profile's display address/port are derived
 * from it. csqtt owns the TUN device, so Xray runs only as a lifecycle anchor for this profile.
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
            CommonBasicFields(uiState, showEndpointFields = false)
            CsqttFields(uiState)
        }
    }

    /**
     * The peer must be host:port, the tunnel password must be set, and the profile needs a way
     * to reach the call - a VK account session or guest call hashes imported from a deep link.
     */
    override fun validateProtocolConfig(config: ProfileItem): Boolean {
        if (CsqttOptions.splitPeer(CsqttOptions.peer(config)) == null) {
            viewModel.toast(R.string.server_lab_csqtt_peer)
            return false
        }
        if (CsqttOptions.password(config).isBlank()) {
            viewModel.toast(R.string.server_lab_csqtt_password)
            return false
        }
        if (!CsqttOptions.canConnect(config)) {
            viewModel.toast(R.string.server_lab_csqtt_vk_session)
            return false
        }
        return true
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
            stringResource(R.string.server_lab_csqtt_vk_session),
            state.csqttVkSession,
            { state.csqttVkSession = it },
            placeholder = "vk1.a.…",
            maxLines = 3
        )
        // VK hands out a session only to its own login page, so the profile cannot be filled
        // with a cookie file. The WebView logs in and returns the cookie set of its own jar;
        // the field above stays the single place the profile keeps it.
        val context = LocalContext.current
        val vkLoginLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val session = result.data?.getStringExtra(CsqttVkLoginActivity.EXTRA_SESSION).orEmpty()
                if (session.isNotEmpty()) state.csqttVkSession = session
            }
        }
        TextButton(onClick = {
            vkLoginLauncher.launch(Intent(context, CsqttVkLoginActivity::class.java))
        }) {
            Text(stringResource(R.string.server_lab_csqtt_vk_login))
        }
        FormTextField(
            stringResource(R.string.server_lab_csqtt_password),
            state.csqttPassword,
            { state.csqttPassword = it }
        )
        // No TURN host/port/IP inputs: the account path takes TURN credentials from the VK
        // session, and a profile imported from a csqtt:// link keeps the overrides it carries
        // (ServerUiState round-trips them untouched), so the client still receives --turn,
        // --port and --custom-turn-ips when a profile has them.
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
