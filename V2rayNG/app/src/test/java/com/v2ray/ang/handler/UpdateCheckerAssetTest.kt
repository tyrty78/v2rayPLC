package com.v2ray.ang.handler

import com.v2ray.ang.dto.GitHubRelease
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class UpdateCheckerAssetTest {

    private val abis = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64", "universal")

    private fun asset(name: String) = GitHubRelease.Asset(name, "https://example.invalid/$name")

    /** The asset list of the fork's v2.4.5-1 release, in the order the GitHub API returns it. */
    private val forkReleaseAssets: List<GitHubRelease.Asset> =
        (listOf("plugin-csqtt_1.0.0", "plugin-olcrtc_1.0.0", "plugin-trusttunnel_1.3.1")
            .flatMap { plugin -> abis.map { "${plugin}_${it}.apk" } } +
                listOf("SHA256SUMS.txt") +
                abis.map { "v2rayPLC_2.4.5-1_$it.apk" })
            .map(::asset)

    @Test
    fun appApkIsChosenOverPluginApkForTheSameAbi() {
        abis.forEach { abi ->
            val selected = UpdateCheckerManager.selectAsset(forkReleaseAssets, abi, isFdroid = false)
            assertEquals(
                "v2rayPLC_2.4.5-1_$abi.apk",
                selected?.name,
                "an update must offer the app APK, not a plugin APK"
            )
        }
    }

    @Test
    fun x86IsNotSatisfiedByTheX86_64Apk() {
        val x8664Only = listOf(asset("v2rayPLC_2.4.5-1_x86_64.apk"))
        assertNull(UpdateCheckerManager.selectAsset(x8664Only, "x86", isFdroid = false))
        assertEquals(
            "v2rayPLC_2.4.5-1_x86_64.apk",
            UpdateCheckerManager.selectAsset(x8664Only, "x86_64", isFdroid = false)?.name
        )
    }

    @Test
    fun arm64IsNotSatisfiedByTheArmeabiV7aApk() {
        val v7aOnly = listOf(asset("v2rayPLC_2.4.5-1_armeabi-v7a.apk"))
        assertNull(UpdateCheckerManager.selectAsset(v7aOnly, "arm64-v8a", isFdroid = false))
    }

    @Test
    fun fdroidBuildTakesTheFdroidApkAndPlayBuildThePlainOne() {
        val assets = listOf(
            asset("v2rayNG_2.4.5_arm64-v8a.apk"),
            asset("v2rayNG_2.4.5-fdroid_arm64-v8a.apk")
        )
        assertEquals(
            "v2rayNG_2.4.5-fdroid_arm64-v8a.apk",
            UpdateCheckerManager.selectAsset(assets, "arm64-v8a", isFdroid = true)?.name
        )
        assertEquals(
            "v2rayNG_2.4.5_arm64-v8a.apk",
            UpdateCheckerManager.selectAsset(assets, "arm64-v8a", isFdroid = false)?.name
        )
    }

    @Test
    fun pluginOnlyOrChecksumOnlyReleaseOffersNothing() {
        val noAppApk = forkReleaseAssets.filterNot { it.name.startsWith("v2rayPLC") }
        assertNull(UpdateCheckerManager.selectAsset(noAppApk, "arm64-v8a", isFdroid = false))
    }
}
