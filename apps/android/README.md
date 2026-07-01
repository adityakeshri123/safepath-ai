# SafePath AI — Android Driver App

The driver-facing app for SafePath AI: real-time road-risk warnings for Bengaluru,
a 🟢🟡🔴 risk overlay on the map, and on-device Gemma that explains *why* a road is risky.

- **Stack:** Kotlin, Jetpack Compose, Material 3, MVVM (ViewModel + coroutines/Flow).
- **Talks only to Spring** (`/api/v1`) — never to the Python ai-service directly.
- **Package / namespace:** `ai.safepath.app`
- **Phase 0 status:** runnable "Hello" Compose skeleton (map, networking, Gemma, and
  voice are stubbed with clear TODOs + commented dependency hooks).

## Toolchain versions

| Tool | Version |
|------|---------|
| Android Gradle Plugin (AGP) | 8.5.2 |
| Kotlin | 2.0.20 |
| Compose Compiler plugin | 2.0.20 (`org.jetbrains.kotlin.plugin.compose`) |
| Gradle wrapper | 8.9 |
| Compose BOM | 2024.09.03 |
| Java / Kotlin JVM target | 17 |
| compileSdk / targetSdk | 34 |
| minSdk | 26 |

## Open & build in Android Studio

1. Open **Android Studio** (Ladybug / 2024.2.1+ recommended for AGP 8.5).
2. **File → Open** and select `apps/android/` (this folder), not the repo root.
3. Android Studio runs the **Gradle sync**, which:
   - downloads the Gradle 8.9 distribution and generates the wrapper JAR
     (`gradle/wrapper/gradle-wrapper.jar` is intentionally **not** committed — the
     IDE/`gradle wrapper` recreates it), and
   - downloads all declared dependencies (Compose BOM, AndroidX, etc.).
   > This requires network access on first sync. Nothing was run/downloaded when the
   > project was scaffolded.
4. Pick a device/emulator (API 26+) and **Run** ▶. You should see the "SafePath AI"
   screen with the 🟢🟡🔴 risk legend.

> If you prefer the CLI after the IDE has generated the wrapper JAR:
> `cd apps/android && ./gradlew :app:assembleDebug`.

## Configuration

### 1. Maps API key (needed from Phase 1)

Copy the example and add your key:

```bash
cp local.properties.example local.properties
```

Then set in `apps/android/local.properties` (git-ignored):

```properties
MAPS_API_KEY=YOUR_GOOGLE_MAPS_ANDROID_KEY
```

This value is injected into the manifest as `${MAPS_API_KEY}` (for the
`com.google.android.geo.API_KEY` meta-data) **and** exposed as
`BuildConfig.MAPS_API_KEY`. It defaults to an empty string, so the Phase 0
skeleton builds without a key.

### 2. Backend base URL

The app talks to the Spring backend at `/api/v1`. The base URL lives in
`BuildConfig.API_BASE_URL` (see `app/build.gradle.kts`):

- **Emulator → host machine:** `http://10.0.2.2:8080/api/v1/` (the current default).
- **Physical device on the same Wi-Fi:** use the host's LAN IP, e.g.
  `http://192.168.1.42:8080/api/v1/`.
- **Production:** an HTTPS URL. (`usesCleartextTraffic="true"` is set only to allow
  plain-HTTP against `10.0.2.2` / LAN during local dev — remove for release.)

Build against the **Postman mock** first (Phase 0 deliverable), then switch to the
live backend once `/risk/*` lands.

## Project layout

```
apps/android/
├─ settings.gradle.kts          # rootProject "SafePathAI", include(":app")
├─ build.gradle.kts             # AGP + Kotlin + Compose plugins (apply false)
├─ gradle.properties            # AndroidX, official code style, JVM args
├─ gradle/wrapper/gradle-wrapper.properties   # Gradle 8.9 (no jar committed)
├─ gradlew / gradlew.bat        # wrapper scripts
├─ local.properties.example     # copy → local.properties (MAPS_API_KEY, sdk.dir)
└─ app/
   ├─ build.gradle.kts          # com.android.application module
   ├─ proguard-rules.pro
   └─ src/main/
      ├─ AndroidManifest.xml     # INTERNET perm, launcher Activity, Maps meta-data (commented)
      ├─ java/ai/safepath/app/
      │  ├─ SafePathApplication.kt
      │  ├─ MainActivity.kt      # "Hello" Compose screen + risk legend
      │  └─ ui/theme/            # Color.kt (risk tokens), Theme.kt, Type.kt
      └─ res/                    # strings, colors, themes, adaptive launcher icon
```

## Roadmap TODOs

### Phase 1 — Map + risk overlay (this app's core "wow")
- [ ] Add **Google Maps SDK** (`play-services-maps`) + **Maps Compose**
      (`maps-compose`) — dependency lines are already commented in `app/build.gradle.kts`.
- [ ] Uncomment the `com.google.android.geo.API_KEY` meta-data in the manifest and
      supply `MAPS_API_KEY` in `local.properties`.
- [ ] Embed the map in `MainActivity` (replace the placeholder `HomeScreen`).
- [ ] Add the **network layer** (Retrofit/OkHttp) — typed client to Spring `/api/v1`
      only. Add a `MapViewModel` (MVVM).
- [ ] Fetch `GET /api/v1/risk/heatmap` and draw the **🟢🟡🔴 overlay** from the H3 cells.
- [ ] Add **Room** for offline-first caching of risk tiles + routes (respect `ttlSeconds`)
      and to queue offline hazard reports for later sync.
- [ ] Location permissions + show the driver's position.

### Phase 2 — On-device Gemma + voice
- [ ] Integrate **MediaPipe LLM Inference** to run **Gemma 3 1B** on-device
      (dependency line commented in `app/build.gradle.kts`). Pre-download/bundle the
      quantized model for demos.
- [ ] **Gemma explains, never predicts:** feed it the backend's `riskScore` +
      `factors` (fixed factor-code vocabulary) to produce natural-language warnings and
      answer "why?" / free-form driver questions — fully offline.
- [ ] Cache the demo segment's explanation as an offline fallback.
- [ ] **Voice-first UX:** `TextToSpeech` (spoken warnings) + `SpeechRecognizer`
      (hands-free "Ask AI"). Add `RECORD_AUDIO` permission (commented in manifest).
- [ ] **Proximity trigger:** warn *before* the driver reaches a high-risk segment,
      spoken via TTS. This is the demo "wow": map turns red + Gemma speaks on approach.
```
