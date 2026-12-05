package com.v2ray.ang.naive

import android.content.Context
import com.v2ray.ang.core.NativePluginTrust

/**
 * Discovers the separately-installed, SagerNet-compatible NaiveProxy plugin.
 *
 * Contract (naiveproxy/apk): an exported ContentProvider advertises
 * ACTION_NATIVE_PLUGIN with meta-data id "naive-plugin"; calling "sagernet:getExecutable"
 * returns the absolute path of the executable naive binary in the plugin's nativeLibraryDir.
 * Android 11+ package visibility is granted via <queries> in the app manifest.
 *
 * Unlike the three plugins built in this repository, the NaiveProxy plugin ships from the
 * naiveproxy project, so [NativePluginTrust] accepts only its pinned package and pinned author
 * certificate (the app's own certificate is accepted too, for self-built plugins).
 */
object NaivePlugin {
    private const val PLUGIN_ID = "naive-plugin"

    /** @return absolute path to the executable naive binary, or null when the plugin is absent. */
    fun findExecutable(context: Context): String? =
        NativePluginTrust.findExecutable(context, PLUGIN_ID, NativePluginTrust.NAIVE_PACKAGE)
}
