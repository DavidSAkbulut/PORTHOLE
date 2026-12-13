plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    kotlin("plugin.serialization") version "2.1.0"
}

android {
    namespace = "com.davidsakbulut.porthole"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.davidsakbulut.porthole"
        minSdk = 23
        targetSdk = 36
        versionCode = 11
        versionName = "1.3.0"
    }

    // Release signing comes from env (CI secrets). Without them the release APK is
    // signed with the debug key so it can still be sideloaded.
    val releaseKeystore = System.getenv("PORTHOLE_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("PORTHOLE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PORTHOLE_KEY_ALIAS")
                keyPassword = System.getenv("PORTHOLE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions { unitTests { isIncludeAndroidResources = true } }
    // The language can be changed inside the app, so every install needs all
    // languages (no per-language App Bundle splits).
    bundle { language { enableSplit = false } }
}

// `-PportholeShots=<dir>` renders the store/website screenshots (see StoreScreenshots).
tasks.withType<Test>().configureEach {
    val shots = (project.findProperty("portholeShots") ?: "").toString()
    systemProperty("porthole.shots", shots)
    // Robolectric is heavy; plain test runs leave the screenshot class out.
    if (shots.isBlank()) exclude("**/StoreScreenshots*")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation("androidx.compose.material:material-icons-extended")
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.appcompat)

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.8.5")
    // ViewModel
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    // JSON serialization
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    // WebSocket transport
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // QR pairing: CameraX preview + ZXing decoder
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    // DataStore for settings persistence
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    // CameraX core (camera-camera2 implies it, but explicit for ImageAnalysis)
    implementation("androidx.camera:camera-core:1.4.2")

    testImplementation(libs.junit)
    // Renders the real Compose screens on the JVM for the website screenshots.
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(libs.androidx.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
