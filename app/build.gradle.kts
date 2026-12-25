plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.therafsh.dlauncher"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.therafsh.dlauncher"
        minSdk = 31
        targetSdk = 35
        versionCode = 9
        versionName = "0.8"
    }

    buildTypes {
        release {
            // Android runs it with less work than a debug build. The same key as ever: debug.keystore in ANDROID_USER_HOME
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

