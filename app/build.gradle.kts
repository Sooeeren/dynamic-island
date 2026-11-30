plugins {
    id("com.android.application")
}

android {
    namespace = "com.dynamicisland"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.dynamicisland"
        minSdk = 30
        targetSdk = 36
        versionCode = 8
        versionName = "0.4.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key so the release APK is installable out of the box.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
