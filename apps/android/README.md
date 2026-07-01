# SafePath AI — Android Driver App

The driver-facing app for SafePath AI: real-time road-risk warnings for Bengaluru,
a 🟢🟡🔴 risk overlay on the map, and on-device Gemma that explains *why* a road is risky.

- **Stack:** Kotlin, Jetpack Compose, Material 3, MVVM (ViewModel + coroutines/Flow).
- **Talks only to Spring** (`/api/v1`) — never to the Python ai-service directly.
- **Package / namespace:** `ai.safepath.app`
- **Phase 1 status (tasks 13–14):** live map screen — a Google Map centred on Bengaluru
  with the 🟢🟡🔴 **risk heatmap** (from `GET /api/v1/risk/heatmap`) and community
  **hazard markers** (`GET /api/v1/hazards`), driven by a `MapViewModel` (MVVM +
  coroutines/Flow). Gemma, voice, hazard reporting, and routing remain stubbed with
  clear Phase 2/3 TODOs.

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
4. Set your Maps key and start the backend (see **Configuration** below) — the map and
   the risk overlay need both.
5. Pick a device/emulator (API 26+) and **Run** ▶. You should see a Google Map centred on
   Bengaluru (Silk Board) with the 🟢🟡🔴 risk overlay + hazard markers and the labelled
   legend. Without a Maps key the map tiles stay blank; without the backend the overlay is
   empty and an error banner appears.

> If you prefer the CLI after the IDE has generated the wrapper JAR:
> `cd apps/android && ./gradlew :app:assembleDebug`.

## Configuration

### 1. Maps API key (required for the map)

Copy the example and add your key:

```bash
cp local.properties.example local.properties
```

Then set in `apps/android/local.properties` (git-ignored):

```properties
MAPS_API_KEY=YOUR_GOOGLE_MAPS_ANDROID_KEY
```

Get the key from the **Google Cloud Console**:

1. Create/select a project and open **APIs & Services → Library**.
2. Enable **"Maps SDK for Android"**.
3. **APIs & Services → Credentials → Create credentials → API key**, then (recommended)
   restrict it to Android apps using this app's package `ai.safepath.app` + your debug
   SHA-1.

This value is injected into the manifest as `${MAPS_API_KEY}` (for the
`com.google.android.geo.API_KEY` meta-data) **and** exposed as `BuildConfig.MAPS_API_KEY`.
It defaults to an empty string so the project still builds, but the map tiles render blank
until a valid key is set.

### 2. Backend base URL

The app talks to the Spring backend at `/api/v1`. The base URL lives in
`BuildConfig.API_BASE_URL` (see `app/build.gradle.kts`):

- **Emulator → host machine:** `http://10.0.2.2:8080/api/v1/` (the current default).
- **Physical device on the same Wi-Fi:** use the host's LAN IP, e.g.
  `http://192.168.1.42:8080/api/v1/`.
- **Production:** an HTTPS URL. (`usesCleartextTraffic="true"` is set only to allow
  plain-HTTP against `10.0.2.2` / LAN during local dev — remove for release.)

The map overlay and hazard markers need the backend **running**. Bring the stack up from
the repo root with `docker compose up` (starts postgres + ai-service + backend), then the
app reaches Spring at `http://10.0.2.2:8080/api/v1/` from the emulator. You can also build
against the **Postman mock** first, then switch to the live backend once `/risk/*` and
`/hazards` land. If the backend is unreachable the map still loads (tiles need the Maps
key) but the overlay is empty and an error banner is shown.

To override the base URL for a physical device, change the `API_BASE_URL`
`buildConfigField` in `app/build.gradle.kts` to your host's LAN IP.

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
      ├─ AndroidManifest.xml     # INTERNET + location perms, launcher Activity, Maps meta-data
      ├─ java/ai/safepath/app/
      │  ├─ SafePathApplication.kt
      │  ├─ MainActivity.kt      # hosts MapScreen
      │  ├─ data/                # API layer (talks only to Spring /api/v1)
      │  │  ├─ Models.kt         # HeatmapResponse/HeatmapCell, Hazard, RiskLevel enum
      │  │  ├─ SafePathApi.kt    # Retrofit: getHeatmap(bbox,time), getHazards(bbox,since)
      │  │  ├─ RetrofitClient.kt # BuildConfig.API_BASE_URL + OkHttp logging
      │  │  └─ RiskRepository.kt # thin wrapper over the API
      │  ├─ ui/map/              # MVVM map feature
      │  │  ├─ MapViewModel.kt   # StateFlow<MapUiState>; loads viewport via coroutines
      │  │  ├─ MapScreen.kt      # GoogleMap + risk circles + hazard markers + legend
      │  │  └─ H3Decoder.kt      # decode H3 cell → lat/lng center (Uber H3)
      │  └─ ui/theme/            # Color.kt (risk tokens), Theme.kt, Type.kt
      └─ res/                    # strings, colors, themes, adaptive launcher icon
```

## Roadmap TODOs

### Phase 1 — Map + risk overlay (this app's core "wow")
- [x] Add **Google Maps SDK** (`play-services-maps`) + **Maps Compose** (`maps-compose`
      + `maps-compose-utils`) and `android-maps-utils`.
- [x] Enable the `com.google.android.geo.API_KEY` meta-data in the manifest (fed from
      `MAPS_API_KEY` in `local.properties`).
- [x] Embed the map in `MainActivity` (now hosts `MapScreen`).
- [x] Add the **network layer** (Retrofit/OkHttp + Gson) — typed client to Spring
      `/api/v1` only (`data/`). Add a `MapViewModel` (MVVM, `StateFlow`).
- [x] Fetch `GET /api/v1/risk/heatmap` and draw the **🟢🟡🔴 overlay** — each H3 cell is
      decoded to its lat/lng center (Uber H3) and drawn as a translucent circle. Also
      fetch `GET /api/v1/hazards` and draw a marker per hazard.
- [ ] Add **Room** for offline-first caching of risk tiles + routes (respect `ttlSeconds`)
      and to queue offline hazard reports for later sync.
- [ ] Location permissions are declared; still TODO: runtime request + show the driver's
      position. Consider true H3 hexagon polygons (`cellToBoundary`) instead of circles.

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
