import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// Release signing key shared with the app: the untracked repo-root ../signing.properties keeps the
// keystore path and its passwords out of the repository. Without it the release variant is unsigned
// and CI injects -Pandroid.injected.signing.* instead.
val releaseSigning = Properties().apply {
    val file = rootProject.file("../signing.properties")
    if (file.isFile) file.inputStream().use { load(it) }
}

android {
    namespace = "com.v2ray.ang.plc.plugin.openflux"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.v2ray.ang.plc.plugin.openflux"
        // The OpenFlux client is built with cgo against NDK API 24 (getifaddrs, which
        // pion needs on Android 11+ where netlink is denied; matches the host minSdk).
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        // One APK per ABI plus a universal fallback, the same split set the app publishes: the
        // plugin ships a native executable, so a device can only use the ELF built for its own ABI.
        splits {
            abi {
                isEnable = true
                reset()
                include(
                    "arm64-v8a",
                    "armeabi-v7a",
                    "x86_64",
                    "x86"
                )
                isUniversalApk = true
            }
        }
    }

    signingConfigs {
        if (!releaseSigning.getProperty("storeFile").isNullOrBlank()) {
            create("release") {
                storeFile = rootProject.file(releaseSigning.getProperty("storeFile"))
                storePassword = releaseSigning.getProperty("storePassword")
                keyAlias = releaseSigning.getProperty("keyAlias")
                keyPassword = releaseSigning.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}
