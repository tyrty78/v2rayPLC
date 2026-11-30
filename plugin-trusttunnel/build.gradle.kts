plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.v2ray.ang.plc.plugin.trusttunnel"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.v2ray.ang.plc.plugin.trusttunnel"
        // native binary is built against android-26 (upstream adapter minSdk)
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.3.1"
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