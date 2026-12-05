package com.v2ray.ang.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.text.TextUtils
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.util.LogUtil

/**
 * Locale/Tasker plugin entry point (`FIRE_SETTING`).
 *
 * Reviewed during the 2.4.5 security pass: the receiver must stay exported because Tasker,
 * MacroDroid, Automate and other Locale-protocol hosts are third-party apps. A signature-level
 * permission or a sender allowlist would break every host whose signature we do not pin, and
 * Android only exposes the sender identity (`getSentFromUid`) from API 34, so older releases
 * cannot tell a task host from any other app either. The payload is limited to a switch and a
 * profile GUID, so a hostile broadcast can start or stop the tunnel for an already configured
 * profile but cannot execute commands or reach app data. Accepted risk, documented in
 * docs/SECURITY.md.
 */
class TaskerReceiver : BroadcastReceiver() {

    /**
     * This method is called when the BroadcastReceiver is receiving an Intent broadcast.
     * It retrieves the bundle from the intent and checks the switch and guid values.
     * Depending on the switch value, it starts or stops the V2Ray service.
     *
     * @param context The Context in which the receiver is running.
     * @param intent The Intent being received.
     */
    override fun onReceive(context: Context, intent: Intent?) {
        try {
            val bundle = intent?.getBundleExtra(AppConfig.TASKER_EXTRA_BUNDLE)
            val switch = bundle?.getBoolean(AppConfig.TASKER_EXTRA_BUNDLE_SWITCH, false)
            val guid = bundle?.getString(AppConfig.TASKER_EXTRA_BUNDLE_GUID).orEmpty()

            if (switch == null || TextUtils.isEmpty(guid)) {
                return
            } else if (switch) {
                if (guid == AppConfig.TASKER_DEFAULT_GUID) {
                    LauncherManager.startServiceFromToggle(context)
                } else {
                    LauncherManager.startService(context, guid)
                }
            } else {
                LauncherManager.stopService(context)
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Error processing Tasker broadcast", e)
        }
    }
}
