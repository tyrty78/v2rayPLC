plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.v2ray.ang.plc.plugin.csqtt"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.v2ray.ang.plc.plugin.csqtt"
        // The Rust client is cross-compiled with cargo-ndk -P 26; match the host app minSdk.
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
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