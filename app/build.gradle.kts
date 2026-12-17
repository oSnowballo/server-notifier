plugins {
    id("com.android.application")
}

android {
    namespace = "com.example.servernotifier"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.example.servernotifier"
        minSdk = 26
        // Stay on 36 so Android 17's mandatory local-network runtime permission
        // doesn't block connections to a LAN address. compileSdk still uses 37.
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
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
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
}
