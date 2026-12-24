plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "t.probe"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "t.probe"
        minSdk = 31
        targetSdk = 35
        versionCode = 2
        versionName = "0.2"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

