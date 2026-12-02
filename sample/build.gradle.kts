plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ai.niio.demo"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "ai.niio.demo"
        minSdk = 26
        // 34 keeps the demo's own screens out of Android 15's edge-to-edge
        // layout. The SDK's chat screen handles edge-to-edge itself, so apps
        // targeting 35 are fine.
        targetSdk = 34
        versionCode = 1
        versionName = providers.gradleProperty("sdkVersion").get()
    }

    // A fixed debug key kept in the repo, so each new demo APK installs over
    // the last. Only for this demo app: never sign a real app with it.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("sample/demo.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("debug") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // An app outside this repo uses: implementation("com.github.tahaiqbaldevsy:niio-android-sdk:<version>")
    implementation(project(":niio-chat"))
    // Scans the portal's QR code. Runs in Google Play services: no camera permission.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
}
