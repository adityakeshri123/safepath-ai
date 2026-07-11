# SafePath AI — Android Driver App

The driver-facing app for SafePath AI: real-time road-risk warnings for Bengaluru,
a 🟢🟡🔴 risk overlay on the map, and on-device Gemma that explains *why* a road is risky.

- **Stack:** Kotlin, Jetpack Compose, Material 3, MVVM (ViewModel + coroutines/Flow).
- **Talks only to Spring** (`/api/v1`) — never to the Python ai-service directly.
- **Package / namespace:** `ai.safepath.app`
- **Phase 1 status (tasks 13–14):** live map screen — a Google Map centred on Bengaluru
  with the 🟢🟡🔴 **risk heatmap** (from `GET /api/v1/risk/heatmap`) and community
  **hazard markers** (`GET /api/v1/hazards`), driven by a `MapViewModel` (MVVM +
  coroutines/Flow).
- **Phase 2 status (the "wow"):** on-device **Gemma 4 E2B** (MediaPipe LLM Inference)
  explains risk in plain language via a **"⚠ Why?"** bottom sheet + **spoken** warnings
  (TextToSpeech), a **mic "Ask AI"** button (SpeechRecognizer), and a **proximity trigger**
  that speaks a warning as the driver approaches a high-risk zone. Gemma explains only —
  the score always comes from `POST /api/v1/risk/score`. See **Configuration §3–4** for the
  model push and permissions.
- **Phase 3 status (routing + community):** **safer routes** and **hazard reporting**.
  - **Safer route:** **long-press the map** to set a destination → `POST /api/v1/route/safe`
    → a **"Fastest vs Safest"** comparison card (ETA, distance, cumulative risk per route,
    with a **Recommended** badge on the backend-flagged route). Selecting a route draws it
    as a **`Polyline`** on the map — the encoded polyline is decoded on-device with
    `PolyUtil.decode` — and any **high-risk sub-segments are overlaid in red**.
  - **Report a hazard:** a **"Report hazard" FAB** opens a dialog (hazard-type dropdown from
    the fixed vocabulary + optional note) → `POST /api/v1/hazards` at the driver's current
    location → the hazard markers refresh so the report shows up. Offline queueing (Room)
    is a **TODO**; it is online-only for now. The app still computes no routing/scoring —
    the backend owns all of it (see **How the Phase 3 flow works** below).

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

### 3. On-device Gemma model (Phase 2 — the "Why?" / voice explanations)

The app runs **Gemma 4 E2B** on-device via **MediaPipe LLM Inference**
(`com.google.mediapipe:tasks-genai:0.10.24`). Gemma **explains** the backend's risk score
and factor codes in plain language and answers free-form "Ask AI" questions — it **never
predicts** the score (that always comes from `POST /api/v1/risk/score`).

The quantized model bundle (`.task` / `.litertlm`, ~1–3 GB by quantization) is **not** shipped in the APK. Get it
onto the device before the demo:

1. Download the Gemma 4 E2B MediaPipe `.task` bundle (e.g. `gemma-4-E2B-it-web.task`) from
   Hugging Face (`litert-community`) / Kaggle. Any single-file MediaPipe LLM `.task` for
   Gemma 4 works. (LiteRT-LM `.litertlm` is Google's newer on-device runtime — see the plan.)
2. Rename it to `gemma.task` and push it to the device with `adb`:

   ```bash
   # Quick dev location (default; readable by the app on most debug devices):
   adb push gemma.task /data/local/tmp/gemma.task
   ```

   Or copy it into the app-private files dir (survives across runs, more robust than
   `/data/local/tmp` on locked-down devices):

   ```bash
   adb push gemma.task /data/local/tmp/gemma.task
   adb shell run-as ai.safepath.app cp /data/local/tmp/gemma.task files/gemma.task
   ```

   `GemmaExplainer` looks up **`filesDir/gemma.task`** first, then
   **`/data/local/tmp/gemma.task`** (see `GemmaExplainer.defaultModelPaths`). The first
   that exists wins; the chosen path is logged (tag `GemmaExplainer`).

**Graceful fallback (demo-safe).** If no `.task` bundle is found — or MediaPipe fails to
load it — the app does **not** break: `GemmaExplainer` returns a clean **template**
sentence built from the same backend factors (e.g. *"High-risk road ahead due to poor
lighting and heavy truck traffic. Slow down and stay alert."*), and the bottom sheet shows
an "Offline template (Gemma model not loaded)" note. So the whole "Why?" + spoken-warning
flow works even without the model — pushing the model just upgrades the phrasing to the
real on-device LLM.

### 4. Voice & location permissions (runtime)

- **Microphone (`RECORD_AUDIO`)** — required only for **"Ask AI"** (the mic button). The
  app requests it at runtime the first time you tap the mic; deny it and the rest of the
  app still works (you just can't ask free-form voice questions). Spoken *warnings*
  (TextToSpeech) need **no** permission.
- **Location (`ACCESS_FINE/COARSE_LOCATION`)** — powers the driver-position marker and the
  **proximity trigger** (spoken warning as you approach a high-risk zone). Requested at
  runtime on first launch; without it the map still shows the risk overlay and the "Why?"
  button falls back to scoring the map centre.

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
      ├─ AndroidManifest.xml     # INTERNET + location + RECORD_AUDIO perms, launcher, Maps meta-data
      ├─ java/ai/safepath/app/
      │  ├─ SafePathApplication.kt
      │  ├─ MainActivity.kt      # hosts MapScreen
      │  ├─ data/                # API layer (talks only to Spring /api/v1)
      │  │  ├─ Models.kt         # Heatmap, Hazard, RiskLevel, Score + Route + hazard-report DTOs
      │  │  ├─ SafePathApi.kt    # Retrofit: getHeatmap, getHazards, risk/score, route/safe, POST/vote hazards
      │  │  ├─ RetrofitClient.kt # BuildConfig.API_BASE_URL + OkHttp logging
      │  │  └─ RiskRepository.kt # thin wrapper over the API (score(), safeRoute(), reportHazard())
      │  ├─ ai/                  # on-device AI
      │  │  └─ GemmaExplainer.kt # MediaPipe LlmInference (Gemma 4 E2B); template fallback
      │  ├─ voice/               # hands-free voice
      │  │  └─ VoiceController.kt# TextToSpeech (speak) + SpeechRecognizer (Ask AI)
      │  ├─ location/            # driver position + proximity trigger
      │  │  └─ LocationProvider.kt # FusedLocationProvider → Flow<LatLng>
      │  ├─ ui/map/              # MVVM map feature
      │  │  ├─ MapViewModel.kt   # StateFlow<MapUiState>; viewport + score/explain/proximity/voice + route + report
      │  │  ├─ MapScreen.kt      # map + risk circles + hazards + route polyline + "⚠ Why?" + mic + report FAB
      │  │  └─ H3Decoder.kt      # decode H3 cell → lat/lng center (Uber H3)
      │  ├─ ui/route/            # Phase 3 route + report UI
      │  │  ├─ RouteRendering.kt # decode route polylines (PolyUtil) + risk-level → colour
      │  │  └─ RouteUi.kt        # "Fastest vs Safest" card + "Report hazard" dialog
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
- [x] Integrate **MediaPipe LLM Inference** (`tasks-genai:0.10.24`) to run **Gemma 4 E2B**
      on-device (`ai/GemmaExplainer.kt`). Model bundle pushed via `adb` (see Configuration §3).
- [x] **Gemma explains, never predicts:** `GemmaExplainer.explain()` / `.ask()` turn the
      backend's `riskScore` + `factors` (fixed vocabulary) into natural-language warnings
      and free-form answers — fully offline. The score always comes from `/risk/score`.
- [x] **Graceful fallback:** if the `.task` bundle is absent/fails to load, a template
      sentence built from the same factors is used, so the demo works without the model.
- [x] **Voice-first UX:** `voice/VoiceController.kt` — `TextToSpeech` (spoken warnings) +
      `SpeechRecognizer` (hands-free "Ask AI"). `RECORD_AUDIO` declared + runtime-requested.
- [x] **Proximity trigger:** `LocationProvider` (Fused Location) → `MapViewModel` scores the
      nearest high-risk cell as the driver approaches (~350 m) and speaks a Gemma warning
      **once per zone**. This is the demo "wow": map turns red + Gemma speaks on approach.
- [ ] TODO: cache the specific demo segment's explanation for a fully deterministic run;
      switch cell circles to true H3 hexagons.

#### How the Phase 2 flow works
- **Tap a red cell / "⚠ Why?":** `MapViewModel.explainPoint()` calls `POST /risk/score` for
  that point, feeds the returned factors to `GemmaExplainer.explain()`, then shows the
  result in a bottom sheet **and** speaks it via TTS.
- **Mic ("Ask AI"):** `SpeechRecognizer` → `GemmaExplainer.ask(question, riskContext)` →
  answer shown + spoken. Grounded only in the current risk context; needs mic permission.
- **Proximity:** on each location update, the nearest un-warned HIGH cell within ~350 m is
  scored and its Gemma warning is spoken once (debounced by H3 cell id).

### Phase 3 — Routing & community hazards
- [x] **Data layer:** `SafePathApi.safeRoute()` (`POST /route/safe`) + `postHazard()`
      (`POST /hazards`) + `voteHazard()`; DTOs `SafeRouteRequest/Response`, `RouteOption`,
      `RiskSegment`, `ReportHazardRequest/Response`, `HazardType` (`data/Models.kt`).
      `RiskRepository` gains `safeRoute(...)` and `reportHazard(...)`.
- [x] **Safer-route UI:** long-press the map to set a destination → `POST /route/safe` →
      a **"Fastest vs Safest"** comparison card (`ui/route/RouteUi.kt`) with ETA, distance,
      cumulative risk, and a **Recommended** badge. The selected route is drawn as a
      **`Polyline`**; high-risk sub-segments are overlaid in **red**.
- [x] **Report hazard:** a **"Report hazard" FAB** → dialog (fixed-vocabulary type dropdown
      + optional note) → `POST /hazards` at the current location → markers refresh.
- [ ] TODO: offline queue (Room outbox keyed by `clientId`) for hazard reports + route
      cache; a route-preference toggle (fastest/safest/balanced) on the comparison card.

#### How the Phase 3 flow works
- **Safer route:** `GoogleMap(onMapLongClick=…)` → `MapViewModel.requestRoute(dest)` calls
  `RiskRepository.safeRoute(origin, dest, preference)` (origin = the driver's fix, else the
  viewport centre). The response's routes go into `RouteUiState`; the backend-flagged
  `recommended` route is pre-selected. `RouteComparisonCard` shows the comparison; picking a
  row calls `selectRoute()`. `RouteOverlay` (in `MapScreen`) decodes the selected route's
  polyline via `RouteRendering.decode` (`PolyUtil.decode`, from `android-maps-utils`) and
  draws a base `Polyline` coloured by the route's overall risk, then overlays each
  `riskSegment` polyline in red (wider, `zIndex = 1f`).
- **Report hazard:** the FAB calls `MapViewModel.showReportDialog()`; `ReportHazardDialog`
  collects a `HazardType` + note and calls `reportHazard(type, note)`, which POSTs to
  `/hazards` at the current `driverLocation` (with an ISO `reportedAt` + a stable
  `clientId` from `Settings.Secure.ANDROID_ID` for dedupe), then re-runs `loadViewport(...)`
  so the new marker appears. A brief status banner confirms the report.
- **No business logic in the app:** routing, route scoring, and hazard validation are all
  server-side; the app only sends the driver's intent and renders the returned DTOs.
