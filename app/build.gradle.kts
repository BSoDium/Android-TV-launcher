plugins {
    id("com.android.application")
}

android {
    namespace = "fr.bsodium.tvlauncher"
    compileSdk = 36

    defaultConfig {
        applicationId = "fr.bsodium.tvlauncher"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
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

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
}
