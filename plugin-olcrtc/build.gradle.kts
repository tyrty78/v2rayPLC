plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.v2ray.ang.plc.plugin.olcrtc"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.v2ray.ang.plc.plugin.olcrtc"
        // cgo build targets NDK API 24 (getifaddrs for Android 11+ netlink denial);
        // matches the host app minSdk.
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