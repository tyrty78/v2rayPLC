package com.v2ray.ang.trusttunnel

import android.content.Context
import com.v2ray.ang.core.NativePluginTrust

/**
 * Discovers the separately-installed, SagerNet-compatible TrustTunnel plugin.
 *
 * Contract (mirrors NaivePlugin): an exported ContentProvider advertises ACTION_NATIVE_PLUGIN
 * with meta-data id "trusttunnel-plugin"; calling "sagernet:getExecutable" returns the absolute
 * path of the executable TrustTunnel CLI binary (libttclient.so) in the plugin's nativeLibraryDir.
 * Android 11+ package visibility is granted by the app's existing QUERY_ALL_PACKAGES permission.
 *
 * The provider is only consulted after [NativePluginTrust] confirms that its package is this
 * project's plugin package, that the package is signed with the app's certificate, and that
 * the returned path is an executable inside that package's nativeLibraryDir.
 */
object TtPlugin {
    private const val PLUGIN_ID = "trusttunnel-plugin"
    private const val PLUGIN_PACKAGE = "com.v2ray.ang.plc.plugin.trusttunnel"

    /** @return absolute path to the executable TrustTunnel binary, or null when the plugin is absent. */
    fun findExecutable(context: Context): String? =
        NativePluginTrust.findExecutable(context, PLUGIN_ID, PLUGIN_PACKAGE)
}
