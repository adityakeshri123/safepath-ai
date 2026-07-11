import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // Kotlin 2.0 Compose Compiler Gradle plugin (replaces the old
    // composeOptions { kotlinCompilerExtensionVersion } block).
    id("org.jetbrains.kotlin.plugin.compose")
    // KSP for the Room annotation processor (Phase 5 offline cache).
    id("com.google.devtools.ksp")
}

// --- Read secrets from local.properties (NOT committed to git) --------------
// Create apps/android/local.properties with a line like:
//     MAPS_API_KEY=YOUR_GOOGLE_MAPS_KEY
// The value is exposed to the manifest (Phase 1 Maps meta-data) and to
// BuildConfig. A safe empty default keeps the Phase 0 skeleton building even
// when no key is present.
val localProperties = Properties().apply {
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { load(it) }
    }
}
val mapsApiKey: String = localProperties.getProperty("MAPS_API_KEY", "")

// Backend base URL. Overridable from local.properties (e.g. an ngrok/cloudflared
// HTTPS tunnel so a sideloaded APK on a physical phone can reach the backend).
// Defaults to the Android emulator's host loopback (10.0.2.2) when not set.
val apiBaseUrl: String = localProperties.getProperty("API_BASE_URL", "http://10.0.2.2:8080/api/v1/")

android {
    namespace = "ai.safepath.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "ai.safepath.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Injected into AndroidManifest.xml as ${MAPS_API_KEY} (Phase 1 Maps meta-data).
        manifestPlaceholders["MAPS_API_KEY"] = mapsApiKey

        // Also exposed to Kotlin as BuildConfig.MAPS_API_KEY.
        buildConfigField("String", "MAPS_API_KEY", "\"$mapsApiKey\"")

        // Backend base URL — value comes from local.properties (see apiBaseUrl above),
        // falling back to the emulator host loopback. Set API_BASE_URL in local.properties
        // to a public HTTPS tunnel to run a sideloaded APK on a real phone.
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    // --- Core AndroidX + lifecycle ------------------------------------------
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.activity:activity-compose:1.9.2")

    // --- Jetpack Compose (managed by BOM so all Compose artifacts align) ----
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    // Extended Material icons (mic, warning) for the Phase 2 voice/"Why?" affordances.
    implementation("androidx.compose.material:material-icons-extended")

    // MVVM: ViewModel wired into Compose (used from Phase 1 onward).
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    // collectAsStateWithLifecycle — lifecycle-aware StateFlow collection in Compose.
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")

    // Kotlin coroutines — powers the ViewModel's viewportLoad + StateFlow plumbing.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // --- Phase 1 (Maps + risk overlay) — ENABLED (tasks 13–14) --------------
    // Google Maps SDK for Android + Maps Compose to embed the map and draw the
    // 🟢🟡🔴 risk overlay from GET /api/v1/risk/heatmap.
    implementation("com.google.android.gms:play-services-maps:19.0.0")
    implementation("com.google.maps.android:maps-compose:6.1.2")
    implementation("com.google.maps.android:maps-compose-utils:6.1.2")
    // Android Maps utility library (spherical geometry, clustering helpers used later).
    implementation("com.google.maps.android:android-maps-utils:3.8.2")

    // Google Places SDK for Android — the search bar's type-ahead. Gives ranked, NAMED
    // places (exactly like the Google Maps search box) instead of the postal-address rows
    // android.location.Geocoder returns. See MapViewModel.autocomplete / fetchPlaceLatLng.
    implementation("com.google.android.libraries.places:places:4.1.0")
    // Bridges the Places Task API into coroutines (Task.await) for the ViewModel.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")

    // Uber H3 — decode heatmap cell IDs (H3 indexes) to their lat/lng centers so
    // each cell can be drawn as a translucent circle on the map. Backend owns the
    // scoring; the app only decodes + renders.
    implementation("com.uber:h3:4.4.0")

    // --- Networking: talk ONLY to Spring /api/v1 (never ai-service) ---------
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    // --- Location: driver-position marker + proximity trigger (Phase 2) ------
    // Fused Location Provider gives smooth, battery-friendly location updates used to
    // fire the spoken proximity warning as the driver approaches a high-risk cell.
    implementation("com.google.android.gms:play-services-location:21.3.0")

    // --- Phase 5 (offline resilience) — Room offline cache — ENABLED ---------
    // Caches heatmap cells (honouring the response's `ttlSeconds`), the last computed
    // routes, and an outbox of hazard reports made offline (synced on reconnect using
    // the contract's `clientId` for dedupe). See data/local/SafePathDatabase.kt.
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // --- Phase 2 (on-device Gemma + voice) — ENABLED for the "why?" feature --
    // MediaPipe LLM Inference to run Gemma 4 E2B on-device. Gemma EXPLAINS the
    // backend's score + factor codes; it never predicts. See ai/GemmaExplainer.kt.
    // The quantized `.task` bundle is NOT shipped in the APK (too large) — push it to
    // the device (see README). GemmaExplainer falls back to a template if it's absent.
    implementation("com.google.mediapipe:tasks-genai:0.10.24")
    //
    // Voice (TTS/STT) uses the platform android.speech.tts.TextToSpeech and
    // android.speech.SpeechRecognizer APIs — no extra dependency needed.

    // --- Test + tooling ------------------------------------------------------
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
