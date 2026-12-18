buildscript {
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21") }
}
plugins {
    id("com.android.application") version "9.5.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
}
android {
    namespace = "local.shakelab"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "local.shakelab"
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        // OpenCV ships large native libraries. Keep the phone ABI and the emulator ABI only.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    androidResources { noCompress += "task" }
    testOptions { unitTests.all { it.maxHeapSize = "2g" } }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("com.google.mediapipe:tasks-vision:1.4.0")
    // Breathing module: Lucas-Kanade optical flow. Desktop OpenCV of the same version runs the
    // identical Java API in JVM unit tests.
    implementation("org.opencv:opencv:4.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.openpnp:opencv:4.9.0-0")
}
