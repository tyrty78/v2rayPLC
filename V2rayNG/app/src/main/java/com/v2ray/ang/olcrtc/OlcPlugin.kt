package com.v2ray.ang.olcrtc

import android.content.Context
import com.v2ray.ang.core.NativePluginTrust

/**
 * Discovers the separately-installed, SagerNet-compatible OlcRTC plugin.
 *
 * Contract (mirrors TtPlugin/NaivePlugin): an exported ContentProvider advertises
 * ACTION_NATIVE_PLUGIN with meta-data id "olcrtc-plugin"; calling "sagernet:getExecutable"
 * returns the absolute path of the executable olcrtc CLI binary (libolcrtc.so) in the
 * plugin's nativeLibraryDir. Android 11+ package visibility is granted by the app's
 * existing QUERY_ALL_PACKAGES permission.
 *
 * The provider is only consulted after [NativePluginTrust] confirms that its package is this
 * project's plugin package, that the package is signed with the app's certificate, and that
 * the returned path is an executable inside that package's nativeLibraryDir.
 */
object OlcPlugin {
    private const val PLUGIN_ID = "olcrtc-plugin"
    private const val PLUGIN_PACKAGE = "com.v2ray.ang.plc.plugin.olcrtc"

    /** @return absolute path to the executable olcrtc binary, or null when the plugin is absent. */
    fun findExecutable(context: Context): String? =
        NativePluginTrust.findExecutable(context, PLUGIN_ID, PLUGIN_PACKAGE)
}
