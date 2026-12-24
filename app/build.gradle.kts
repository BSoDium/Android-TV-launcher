plugins {
    id("com.android.application")
}

android {
    namespace = "fr.bsodium.tvautostart"
    compileSdk = 36

    defaultConfig {
        applicationId = "fr.bsodium.tvautostart"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.1.1"
    }

    signingConfigs {
        // Shared sideloading key, so that an APK from any machine or from CI can
        // update an installed one. Not suitable for distribution.
        getByName("debug") {
            storeFile = file("debug.keystore")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}
