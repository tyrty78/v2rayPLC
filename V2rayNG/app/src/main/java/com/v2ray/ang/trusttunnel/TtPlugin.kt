package com.v2ray.ang.trusttunnel

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import java.io.File

/**
 * Discovers the separately-installed, SagerNet-compatible TrustTunnel plugin.
 *
 * Contract (mirrors NaivePlugin): an exported ContentProvider advertises ACTION_NATIVE_PLUGIN
 * with meta-data id "trusttunnel-plugin"; calling "sagernet:getExecutable" returns the absolute
 * path of the executable TrustTunnel CLI binary (libttclient.so) in the plugin's nativeLibraryDir.
 * Android 11+ package visibility is granted by the app's existing QUERY_ALL_PACKAGES permission.
 */
object TtPlugin {
    private const val ACTION_NATIVE_PLUGIN = "io.nekohasekai.sagernet.plugin.ACTION_NATIVE_PLUGIN"
    private const val METADATA_KEY_ID = "io.nekohasekai.sagernet.plugin.id"
    private const val METHOD_GET_EXECUTABLE = "sagernet:getExecutable"
    private const val EXTRA_ENTRY = "io.nekohasekai.sagernet.plugin.EXTRA_ENTRY"
    private const val PLUGIN_ID = "trusttunnel-plugin"

    /** @return absolute path to the executable TrustTunnel binary, or null when the plugin is absent. */
    fun findExecutable(context: Context): String? {
        return try {
            val providers = context.packageManager.queryIntentContentProviders(
                Intent(ACTION_NATIVE_PLUGIN), PackageManager.GET_META_DATA
            )
            for (info in providers) {
                val providerInfo = info.providerInfo ?: continue
                val id = providerInfo.metaData?.getString(METADATA_KEY_ID) ?: continue
                if (id != PLUGIN_ID) continue
                val authority = providerInfo.authority ?: continue

                val result = context.contentResolver.call(
                    Uri.parse("content://$authority"), METHOD_GET_EXECUTABLE, null, null
                ) ?: continue
                val path = result.getString(EXTRA_ENTRY) ?: continue
                if (path.isNotEmpty() && File(path).canExecute()) {
                    return path
                }
            }
            null
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "TtPlugin: failed to query plugin", e)
            null
        }
    }
}