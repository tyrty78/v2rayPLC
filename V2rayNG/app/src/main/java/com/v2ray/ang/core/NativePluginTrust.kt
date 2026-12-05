package com.v2ray.ang.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil
import java.io.File
import java.security.MessageDigest

/**
 * Resolves the executable of a separately installed SagerNet-compatible native plugin and
 * verifies where that executable comes from.
 *
 * The SagerNet contract only carries a textual plugin id, so a hostile app could advertise
 * the same id with its own ContentProvider and have the app execute an arbitrary file with
 * its own UID. Every lookup therefore requires all of the following before the path is
 * returned:
 *
 * 1. the provider belongs to the single pinned package for that transport;
 * 2. that package is signed with a trusted certificate — the app's own signing certificate
 *    for the plugins built in this repository, the pinned upstream author certificate for
 *    the NaiveProxy plugin (both sets accept the app certificate so a self-built plugin
 *    signed with the app key keeps working in debug builds);
 * 3. the returned path is an executable file inside that package's `nativeLibraryDir`.
 *
 * The provider is only asked for the path after checks 1 and 2 pass.
 */
object NativePluginTrust {
    const val ACTION_NATIVE_PLUGIN = "io.nekohasekai.sagernet.plugin.ACTION_NATIVE_PLUGIN"
    const val METADATA_KEY_ID = "io.nekohasekai.sagernet.plugin.id"

    private const val METHOD_GET_EXECUTABLE = "sagernet:getExecutable"
    private const val EXTRA_ENTRY = "io.nekohasekai.sagernet.plugin.EXTRA_ENTRY"

    /** NaiveProxy plugin: built and published by the naiveproxy project, not by this repo. */
    const val NAIVE_PACKAGE = "io.nekohasekai.sagernet.plugin.naive"

    /**
     * SHA-256 of the naiveproxy plugin signing certificate (`CN=klzgrad`, naiveproxy
     * `154.0.8037.49-5`). Refresh it together with the plugin link in the release notes and
     * `docs/naiveproxy/DESIGN.md` when the author publishes under a new key.
     */
    private const val NAIVE_CERT_SHA256 =
        "b7baa7fb895988eb731adb41882b53ade139f77de537b7c011ec33bd9677cbae"

    /**
     * @param pluginId value of the provider's `io.nekohasekai.sagernet.plugin.id` meta-data.
     * @param expectedPackage the only package allowed to serve that plugin id.
     * @return absolute path of the verified executable, or null when the plugin is absent or
     *   fails verification.
     */
    fun findExecutable(context: Context, pluginId: String, expectedPackage: String): String? {
        return try {
            val packageManager = context.packageManager
            val ownDigests = signerDigests(packageManager, context.packageName)
            if (ownDigests.isEmpty()) {
                LogUtil.e(AppConfig.TAG, "NativePluginTrust: cannot read own signing certificate")
                return null
            }
            val providers = packageManager.queryIntentContentProviders(
                Intent(ACTION_NATIVE_PLUGIN), PackageManager.GET_META_DATA
            )
            for (info in providers) {
                val providerInfo = info.providerInfo ?: continue
                if (providerInfo.metaData?.getString(METADATA_KEY_ID) != pluginId) continue
                val pluginPackage = providerInfo.packageName ?: continue
                if (pluginPackage != expectedPackage) {
                    LogUtil.w(
                        AppConfig.TAG,
                        "NativePluginTrust: ignoring $pluginId from untrusted package $pluginPackage"
                    )
                    continue
                }
                if (!isTrustedSigner(packageManager, pluginPackage, pluginId, ownDigests)) continue
                val nativeLibraryDir = nativeLibraryDir(packageManager, pluginPackage) ?: continue
                val authority = providerInfo.authority ?: continue

                val result = context.contentResolver.call(
                    Uri.parse("content://$authority"), METHOD_GET_EXECUTABLE, null, null
                ) ?: continue
                val path = result.getString(EXTRA_ENTRY) ?: continue
                if (!isExecutableInside(nativeLibraryDir, path)) {
                    LogUtil.w(
                        AppConfig.TAG,
                        "NativePluginTrust: $pluginId returned a path outside its nativeLibraryDir"
                    )
                    continue
                }
                return path
            }
            null
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "NativePluginTrust: failed to query $pluginId", e)
            null
        }
    }

    /** True when every signer of [packageName] is trusted for [pluginId]. */
    private fun isTrustedSigner(
        packageManager: PackageManager,
        packageName: String,
        pluginId: String,
        ownDigests: Set<String>,
    ): Boolean {
        val digests = signerDigests(packageManager, packageName)
        if (digests.isEmpty()) {
            LogUtil.w(AppConfig.TAG, "NativePluginTrust: $pluginId has no readable signature")
            return false
        }
        val trusted = if (packageName == NAIVE_PACKAGE) {
            ownDigests + NAIVE_CERT_SHA256
        } else {
            ownDigests
        }
        val accepted = digests.all { it in trusted }
        if (!accepted) {
            LogUtil.w(
                AppConfig.TAG,
                "NativePluginTrust: $pluginId signature does not match a trusted certificate"
            )
        }
        return accepted
    }

    /** SHA-256 digests of every signing certificate of [packageName]; empty when unreadable. */
    private fun signerDigests(packageManager: PackageManager, packageName: String): Set<String> {
        return try {
            @Suppress("DEPRECATION")
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners
            } else {
                // GET_SIGNATURES is the only signer query below Android 9. Remove this branch
                // when minSdk reaches 28.
                packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures
            }
            signatures.orEmpty().mapNotNull { it?.toByteArray() }.map { sha256Hex(it) }.toSet()
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "NativePluginTrust: cannot read signer of $packageName", e)
            emptySet()
        }
    }

    private fun nativeLibraryDir(packageManager: PackageManager, packageName: String): String? {
        return try {
            packageManager.getApplicationInfo(packageName, 0).nativeLibraryDir
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "NativePluginTrust: cannot read nativeLibraryDir of $packageName", e)
            null
        }
    }

    /**
     * True when [entryPath] is an executable file directly inside [nativeLibraryDir]. Both
     * paths are canonicalized, so a symlink or `..` that escapes the plugin directory fails.
     */
    fun isExecutableInside(nativeLibraryDir: String, entryPath: String): Boolean {
        if (nativeLibraryDir.isBlank() || entryPath.isBlank()) return false
        val dir = File(nativeLibraryDir).canonicalFile
        val entry = File(entryPath).canonicalFile
        if (entry.parentFile != dir) return false
        return entry.isFile && entry.canExecute()
    }

    /** Lowercase hex SHA-256 of [bytes]. */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
