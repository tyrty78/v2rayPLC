package com.v2ray.ang.handler

import android.os.Build
import com.v2ray.ang.AppConfig
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.dto.CheckUpdateResult
import com.v2ray.ang.dto.GitHubRelease
import com.v2ray.ang.dto.UrlContentRequest
import com.v2ray.ang.extension.concatUrl
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object UpdateCheckerManager {
    suspend fun checkForUpdate(includePreRelease: Boolean = false): CheckUpdateResult = withContext(Dispatchers.IO) {
        val url = if (includePreRelease) {
            AppConfig.APP_API_URL
        } else {
            AppConfig.APP_API_URL.concatUrl("latest")
        }

        val proxyUsername = SettingsManager.getSocksUsername()
        val proxyPassword = SettingsManager.getSocksPassword()

        var response = HttpUtil.getUrlContent(
            UrlContentRequest(
                url = url,
                timeout = 5000
            )
        )
        if (response.isNullOrEmpty()) {
            val httpPort = SettingsManager.getUrlFetchProxyPort()
            response = HttpUtil.getUrlContent(
                UrlContentRequest(
                    url = url,
                    timeout = 5000,
                    httpPort = httpPort,
                    proxyUsername = proxyUsername,
                    proxyPassword = proxyPassword
                )
            )
                ?: throw IllegalStateException("Failed to get response")
        }

        val latestRelease = if (includePreRelease) {
            JsonUtil.fromJsonSafe(response, Array<GitHubRelease>::class.java)
                ?.firstOrNull()
                ?: throw IllegalStateException("No pre-release found")
        } else {
            JsonUtil.fromJsonSafe(response, GitHubRelease::class.java)
        }
        if (latestRelease == null) {
            return@withContext CheckUpdateResult(hasUpdate = false)
        }

        val latestVersion = latestRelease.tagName.removePrefix("v")
        LogUtil.i(
            AppConfig.TAG,
            "Found new version: $latestVersion (current: ${BuildConfig.VERSION_NAME})"
        )

        return@withContext if (compareVersions(latestVersion, BuildConfig.VERSION_NAME) > 0) {
            val downloadUrl = getDownloadUrl(latestRelease, Build.SUPPORTED_ABIS[0])
            CheckUpdateResult(
                hasUpdate = true,
                latestVersion = latestVersion,
                releaseNotes = latestRelease.body,
                downloadUrl = downloadUrl,
                isPreRelease = latestRelease.prerelease
            )
        } else {
            CheckUpdateResult(hasUpdate = false)
        }
    }

    /**
     * Compares release tags such as `2.4.4`, `2.4.5` and `2.4.5-1`.
     *
     * The numeric core decides first. A suffix after `-` (or `+`) is a build/revision on top of that
     * core version, so `2.4.5-1` is newer than `2.4.5` and `2.4.5-1` is older than `2.4.5-2`. This is
     * the version format this fork ships (`2.4.5-1` = first fork build of upstream 2.4.5), so it is a
     * revision counter, not a pre-release marker.
     */
    internal fun compareVersions(version1: String, version2: String): Int {
        val v1 = parseVersion(version1)
        val v2 = parseVersion(version2)

        for (i in 0 until maxOf(v1.core.size, v2.core.size)) {
            val num1 = v1.core.getOrElse(i) { 0 }
            val num2 = v2.core.getOrElse(i) { 0 }
            if (num1 != num2) return if (num1 > num2) 1 else -1
        }
        if (v1.suffix == v2.suffix) return 0
        if (v1.suffix.isEmpty()) return -1
        if (v2.suffix.isEmpty()) return 1
        val num1 = v1.suffix.toIntOrNull()
        val num2 = v2.suffix.toIntOrNull()
        if (num1 != null && num2 != null) return if (num1 > num2) 1 else -1
        // Unparsable suffixes keep the comparison total and deterministic instead of throwing.
        return v1.suffix.compareTo(v2.suffix).coerceIn(-1, 1)
    }

    private data class ParsedVersion(val core: List<Int>, val suffix: String)

    private fun parseVersion(version: String): ParsedVersion {
        val trimmed = version.trim().removePrefix("v")
        val separator = trimmed.indexOfFirst { it == '-' || it == '+' }
        val core = if (separator < 0) trimmed else trimmed.substring(0, separator)
        val suffix = if (separator < 0) "" else trimmed.substring(separator + 1)
        return ParsedVersion(core.split('.').map { it.toIntOrNull() ?: 0 }, suffix)
    }

    private fun getDownloadUrl(release: GitHubRelease, abi: String): String {
        val isFdroid = BuildConfig.APPLICATION_ID.contains(FDROID_MARKER, ignoreCase = true)
        return selectAsset(release.assets, abi, isFdroid)?.browserDownloadUrl
            ?: throw IllegalStateException("No compatible APK found")
    }

    /**
     * Selects the application APK for [abi] from the assets of a release.
     *
     * A fork release also publishes the optional plugin APKs (`plugin-csqtt_1.0.0_arm64-v8a.apk`),
     * which name the same ABI and sort before the app APKs, so they must be excluded: they belong to
     * another package and installing one is not an update. Every release names its APKs
     * `<app>_<abi>.apk` (`v2rayPLC_2.4.5-1_arm64-v8a.apk`, `v2rayPLC_2.4.5-1-fdroid_arm64-v8a.apk`),
     * so the ABI is matched as that exact suffix; a plain substring match would accept
     * `..._x86_64.apk` as an `x86` build, and splitting the name on `_` would lose the `x86_64` ABI.
     */
    internal fun selectAsset(
        assets: List<GitHubRelease.Asset>,
        abi: String,
        isFdroid: Boolean
    ): GitHubRelease.Asset? {
        val abiSuffix = "_$abi$APK_SUFFIX"
        val assetsByAbi = assets.filter { asset ->
            asset.name.endsWith(abiSuffix, ignoreCase = true) &&
                    !asset.name.startsWith(PLUGIN_ASSET_PREFIX, ignoreCase = true)
        }

        return if (isFdroid) {
            assetsByAbi.firstOrNull { it.name.contains(FDROID_MARKER, ignoreCase = true) }
        } else {
            assetsByAbi.firstOrNull { !it.name.contains(FDROID_MARKER, ignoreCase = true) }
        }
    }

    private const val APK_SUFFIX = ".apk"
    private const val FDROID_MARKER = "fdroid"
    private const val PLUGIN_ASSET_PREFIX = "plugin"
}
