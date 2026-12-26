plugins {
    id("com.android.application")
}

android {
    namespace = "com.cordonyx.poc"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.cordonyx.poc"
        minSdk = 26 // Android 8.0: first version with TYPE_APPLICATION_OVERLAY
        // Keep 36 for the POC. Targeting 37 (Android 17) also requires the
        // ACCESS_LOCAL_NETWORK runtime permission for LAN connections.
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Prebuilt Google WebRTC (package org.webrtc)
    implementation("io.github.webrtc-sdk:android:150.7871.10")
    // WebSocket client for signaling
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // ComponentActivity + registerForActivityResult
    implementation("androidx.activity:activity:1.10.1")

    testImplementation("junit:junit:4.13.2")
}
