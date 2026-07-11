# SafePath AI — Android Driver App · Design

The Kotlin/Jetpack Compose **driver app**: a Google Map of Bengaluru with a live
🟢🟡🔴 accident-risk overlay, spoken warnings before dangerous stretches, on-device AI
that explains *why* a road is risky, safer-route comparison, and community hazard
reporting — all offline-first for use while driving.

**Its role in the system (firm rules):**

- **Talks ONLY to the Spring backend** (`road-intelligence-service`, base path `/api/v1`).
  It never calls the Python `ai-service` directly — routing, scoring, and hazard
  validation are all server-side. The typed client mirrors `.claude/docs/04-api-spec.md`.
- **Gemma explains; it does not predict.** The numeric `riskScore` + factor codes always
  come from the backend. On-device **Gemma 4 E2B** (via MediaPipe LLM Inference) turns
  those structured inputs into a short spoken warning and answers free-form driver
  questions. Google Maps *shows* the risk; Gemma *explains* it; XGBoost (server-side)
  *predicts* it.
- **No business logic in the app.** The app decodes and renders exactly what the backend
  returns; the only local "compute" is decoding H3 cells and polylines for drawing.

Architecture: MVVM, coroutines/Flow. One screen ([`MainActivity`](app/src/main/java/ai/safepath/app/MainActivity.kt)
hosts [`MapScreen`](app/src/main/java/ai/safepath/app/ui/map/MapScreen.kt)) backed by a
single [`MapViewModel`](app/src/main/java/ai/safepath/app/ui/map/MapViewModel.kt), a
[`RiskRepository`](app/src/main/java/ai/safepath/app/data/RiskRepository.kt) that owns
cache-vs-network decisions, and capability classes for AI, voice, location, and
connectivity. See `.claude/docs/02-architecture.md` for the whole system.

---

## 1. Features by area

### 1.1 Map + risk overlay

**Google Map main screen.** The app's single screen is a full-bleed `GoogleMap`
(maps-compose) centred on the Silk Board corridor in Bengaluru at zoom ~12. It requests
risk data for the visible viewport on every camera-idle and on first load, keeps Google's
built-in my-location/compass controls clear of the search bar, and recentres on the demo
corridor when there's no GPS fix yet.
*Files:* [`MainActivity.kt`](app/src/main/java/ai/safepath/app/MainActivity.kt),
[`ui/map/MapScreen.kt`](app/src/main/java/ai/safepath/app/ui/map/MapScreen.kt).

**Risk heatmap overlay (🟢🟡🔴 + label).** The backend heatmap is an H3 grid; each cell is
drawn as a translucent circle at its decoded lat/lng centre, coloured by risk level
(green/amber/red). Risk is *never* colour-alone — a movable, collapsible **legend** spells
out Low/Medium/High next to each colour swatch, and the same colour tokens are reused
everywhere (map, route rows, sheet). Cell radius and colours are visual approximations of
the true hexes.
*Files:* `MapScreen.kt` (`RiskCell`, `RiskLegendOverlay`, `LegendItem`, `riskColor`),
[`ui/map/H3Decoder.kt`](app/src/main/java/ai/safepath/app/ui/map/H3Decoder.kt) (Uber H3
`cellToLatLng` decode, memoised), [`ui/theme/Color.kt`](app/src/main/java/ai/safepath/app/ui/theme/Color.kt)
(`RiskGreen`/`RiskAmber`/`RiskRed`), `res/values/strings.xml` (legend labels).

**Community hazard markers.** Active crowd-reported hazards in the viewport are drawn as
map markers whose title/snippet name the hazard type and confirmation count in words (not
colour). A failed hazards fetch keeps the previous markers rather than erroring — markers
are best-effort and not cached offline.
*Files:* `MapScreen.kt` (`HazardMarker`, `hazardTitle`), `MapViewModel.loadViewport`,
`RiskRepository.getHazards`.

**Driver-position marker + heading arrow.** The live driver position renders as a labelled
"You" pin on the idle map and as a rotating navigation arrow (drawn in code, no asset) while
navigating; the arrow's bearing is derived from consecutive fixes, ignoring GPS jitter below
a small threshold so it doesn't spin while parked. Google's blue-dot my-location layer is
also enabled when permission is granted.
*Files:* `MapScreen.kt` (driver `Marker`, `demoArrowIcon`), `MapViewModel`
(`driverLocation`/`driverBearing`, `MIN_BEARING_MOVE_METERS`),
[`location/LocationProvider.kt`](app/src/main/java/ai/safepath/app/location/LocationProvider.kt).

### 1.2 Real-time risk warnings (proximity trigger)

**Warn before reaching a high-risk segment, spoken.** As the driver's Fused-Location fixes
stream in, the ViewModel finds the nearest MEDIUM/HIGH cell within ~350 m that hasn't been
warned about yet, marks it warned (once per zone), scores it fresh via the backend, and
speaks Gemma's warning through TTS — hands-free, the demo "wow". Alongside the spoken alert
it surfaces a blinking **"⚠ … risk" pill** coloured by that zone's severity; tapping the
pill opens the full reason. Works fully offline: if `/risk/score` is unreachable it falls
back to the cached cell's own level/score/factors, and Gemma + TTS are on-device anyway.
*Files:* `MapViewModel.kt` (`checkProximity`, `startLocationUpdates`, `ProximityAlert`,
`explainActiveAlert`, `dismissAlert`, `PROXIMITY_METERS = 350`), `MapScreen.kt` (the pulsing
"Why?" `Surface`), `LocationProvider.kt`, `H3Decoder.cellCenter`.

### 1.3 On-device Gemma "Why?" explanation

**Gemma-explains-the-score.** [`GemmaExplainer`](app/src/main/java/ai/safepath/app/ai/GemmaExplainer.kt)
loads **Gemma 4 E2B** via MediaPipe `LlmInference` (`tasks-genai`), lazily and cached, and
exposes `explain(score, level, factors)` and `ask(question, context)`. Prompts are built
from an editable co-pilot "system prompt" asset plus the backend's already-final assessment
fed as structured context; the model is told to lead with the risk, name the top 1–2
factors, never read numbers, and stay 15–20 words. Output is clamped to a hard 20-word
ceiling and stripped of conversational filler for clean TTS. Model work runs on
`Dispatchers.Default`, serialised by a mutex (one `LlmInference` can't generate
concurrently).
*Files:* `ai/GemmaExplainer.kt`,
[`assets/gemma_copilot_rules.md`](app/src/main/assets/gemma_copilot_rules.md) (the editable
persona + output contract, with a built-in fallback copy in code).

**Graceful template fallback (demo-safe).** The quantized `.task` bundle is large and is
**not** shipped in the APK — it's pushed to the device (`filesDir/gemma.task` or
`/data/local/tmp/gemma.task`). If the model is absent or fails to load, `explain`/`ask`
return a deterministic **template** sentence built from the same factors, so the whole
feature still works with zero model. Each answer is tagged `GEMMA` vs `TEMPLATE` (logged and
badged in the sheet).
*Files:* `ai/GemmaExplainer.kt` (`templateExplanation`, `templateAnswer`,
`defaultModelPaths`, `isModelAvailable`, `Source`).

**"Why?" bottom sheet.** Tapping a risk cell, the "Why?" pill, or the active proximity alert
opens a modal sheet that shows the backend numbers (risk level + score, display-only), the
Gemma/template explanation text (with a spinner while generating), the human-readable
factors, and a badge saying whether Gemma or the offline template produced the text. The
same text is spoken. The sheet opens instantly with whatever is already known, then live
scoring + generation replace it.
*Files:* `MapScreen.kt` (`ExplanationBottomSheet`), `MapViewModel.kt` (`explainPoint`,
`publishExplanation`, `dismissExplanation`, `ExplanationUiState`).

**Instant cached wording (Phase 6 demo prep).** [`ExplanationStore`](app/src/main/java/ai/safepath/app/ai/ExplanationStore.kt)
caches the last **Gemma wording** per H3 cell in Room so a repeat "Why?" shows and speaks
with zero latency; live Gemma still runs and supersedes it. It also ships one clearly-scoped
**canned Silk Board demo entry** (keyed to that junction's H3 cell + immediate neighbours) so
a totally fresh install still speaks a polished sentence on stage. Only wording is cached —
the score/level/factors are always live from the backend, and a template result never
overwrites a shown cached sentence.
*Files:* `ai/ExplanationStore.kt`,
[`data/local/ExplanationCacheDao.kt`](app/src/main/java/ai/safepath/app/data/local/ExplanationCacheDao.kt)
(`CachedExplanationEntity`), `H3Decoder.cellsAround`.

### 1.4 Voice guidance (TTS + STT)

**Speak warnings & answers (TTS).** [`VoiceController`](app/src/main/java/ai/safepath/app/voice/VoiceController.kt)
wraps Android `TextToSpeech`: it speaks proximity warnings and explanations hands-free,
queues text requested before TTS finishes initialising and flushes on ready, falls back to
US English if the device locale has no TTS voice, and can flush or interrupt current speech.
*Files:* `voice/VoiceController.kt` (`speak`, `stopSpeaking`, `setSpeechListener`).

**"Ask AI" free-form voice questions (STT).** The mic button starts one `SpeechRecognizer`
session for a free-form question ("Is this safe at night?"); the transcript is answered by
Gemma grounded strictly in the current risk context and spoken back. It prefers offline
recognition (matching the app's offline ethos), auto-retries once on a transient
server-disconnect flipping offline↔online, and maps every recognizer error to a calm
driver-facing sentence — never a raw code.
*Files:* `voice/VoiceController.kt` (`startListening`, `beginSession`, `cancelListening`,
`errorMessage`), `MapViewModel.kt` (`startAskAi`, `answerQuestion`, `currentContextSummary`,
`clearVoiceStatus`), `GemmaExplainer.ask`, `MapScreen.kt` (mic `SmallFloatingActionButton`,
`onMicTap`, voice status banner).

### 1.5 Safer route recommendation

**Fastest vs Safest comparison.** A destination (search pick or long-press) triggers
`POST /route/safe`; the backend returns candidate routes with per-route ETA, distance,
cumulative risk, and a `recommended` flag. The app pre-selects the recommended route and
shows a bottom comparison card — one selectable row per route with a risk-coloured dot,
name, ETA · distance · risk label · score, and a "Recommended" badge. The app does no route
scoring; it renders what the backend returned.
*Files:* [`ui/route/RouteUi.kt`](app/src/main/java/ai/safepath/app/ui/route/RouteUi.kt)
(`RouteComparisonCard`, `RouteRow`, `RecommendedBadge`), `MapViewModel.kt` (`requestRoute`,
`recomputeRoute`, `selectRoute`, `RouteUiState`), `data/Models.kt`
(`SafeRouteRequest`/`RouteOption`).

**Route + high-risk sub-segment rendering.** The selected route is drawn as a
navigation-blue polyline; unselected alternatives are a quiet grey underneath (tap to
switch); high-risk sub-segments of the selected route are overlaid in red (wider, on top).
The app only decodes the backend's encoded polylines (`PolyUtil.decode`).
*Files:* `MapScreen.kt` (`RouteOverlay`),
[`ui/route/RouteRendering.kt`](app/src/main/java/ai/safepath/app/ui/route/RouteRendering.kt)
(`decode`, `routePoints`, `segmentPoints`, `riskColor`).

**Two-field directions + follow-me navigation.** Setting a destination opens a Google-Maps-
style two-field directions panel (From/To with swap ⇅ and a "use my location" dot); tapping
**Start** collapses the UI into a compact follow-me nav bar (route name · ETA · distance ·
risk), tracks the live GPS arrow, and keeps firing proximity warnings until **End**.
*Files:* `MapScreen.kt` (`DirectionsPanel`, `CompactDirectionsField`, `NavBar`),
`MapViewModel.kt` (`setOrigin`, `useCurrentLocationAsOrigin`, `setOriginFromSuggestion`,
`swapEndpoints`, `startNavigation`, `endNavigation`, `clearRoute`, `RouteUiState.navigating`).

**Destination search (Places autocomplete + Geocoder fallback).** The idle "Where to?" bar
and the directions fields drive a debounced type-ahead. When a Maps key is present it uses
**Google Places** autocomplete (ranked named places, biased to greater Bengaluru + country
IN, billed as one session token) and resolves the picked place's coordinates via Place
Details; otherwise it falls back to the platform `Geocoder` (region-biased, hard-filtered to
the Bengaluru box). Either path funnels into the same `requestRoute` flow.
*Files:* `MapViewModel.kt` (`onSearchQueryChanged`, `autocomplete`, `fetchPlaceLatLng`,
`geocode`, `searchDestination`, `setDestinationFromSuggestion`, `resolveSuggestion`,
`SearchSuggestion`, `placesClient`), `MapScreen.kt` (`DestinationSearchBar`),
[`SafePathApplication.kt`](app/src/main/java/ai/safepath/app/SafePathApplication.kt) (Places
init).

### 1.6 Community hazard reporting

**Report a hazard.** A FAB opens a dialog with a fixed hazard-type dropdown (waterlogging,
pothole, accident, construction, poor visibility, other) + an optional note; on submit it
`POST /hazards` at the driver's current location with an ISO timestamp and the device
`clientId`, then refreshes the markers so the new report appears. Requires a location fix.
*Files:* `ui/route/RouteUi.kt` (`ReportHazardDialog`, `HazardTypeDropdown`), `MapScreen.kt`
(report FAB, `report` UI wiring), `MapViewModel.kt` (`showReportDialog`,
`dismissReportDialog`, `reportHazard`, `clearReportMessage`, `ReportUiState`),
`RiskRepository.reportHazard`, `data/Models.kt` (`HazardType`, `ReportHazardRequest`).

**Offline outbox + auto-sync.** A report made with no connectivity is parked verbatim in a
Room outbox (keyed by the stable device `clientId` for backend dedupe) and replayed
oldest-first when connectivity returns or the app resumes; a live "N reports queued"
indicator reflects the outbox size. HTTP rejections drop the offending report so it can't
poison the queue.
*Files:* [`data/local/PendingHazardDao.kt`](app/src/main/java/ai/safepath/app/data/local/PendingHazardDao.kt)
(`PendingHazardEntity`), `RiskRepository` (`reportHazard` outbox path, `syncPendingHazards`,
`pendingHazardCount`, `ReportOutcome`), `MapViewModel.kt` (`syncPendingReports`,
`pendingReportCount`), [`data/ClientId.kt`](app/src/main/java/ai/safepath/app/data/ClientId.kt).

### 1.7 Offline-first cache (Room)

**Network-first cache with offline replay.** [`RiskRepository`](app/src/main/java/ai/safepath/app/data/RiskRepository.kt)
owns all cache-vs-network decisions (the ViewModel stays dumb). Every call is network-first;
only an `IOException` (no connectivity) falls back to cache — HTTP 4xx/5xx errors propagate
(a live-but-unhappy backend is an error, not "offline"). **Heatmap** cells are cached on
every success honouring the response's `ttlSeconds`/`generatedAt` and served offline (flagged
stale past TTL, purged after ~1 day). The **last route** is kept as one row and replayed
offline only when both endpoints are within ~300 m of the cached trip. **Explanations** and
the **hazard outbox** round out the four tables.
*Files:* `data/RiskRepository.kt`,
[`data/local/SafePathDatabase.kt`](app/src/main/java/ai/safepath/app/data/local/SafePathDatabase.kt)
(4 entities, version 3, destructive migration since it's a cache),
[`data/local/HeatmapCellDao.kt`](app/src/main/java/ai/safepath/app/data/local/HeatmapCellDao.kt)
(`HeatmapCellEntity` incl. `;`-joined `factors` for offline Gemma, `isExpired`),
[`data/local/RouteCacheDao.kt`](app/src/main/java/ai/safepath/app/data/local/RouteCacheDao.kt)
(`CachedRouteEntity`, single row, raw JSON), `data/local/PendingHazardDao.kt`,
`data/local/ExplanationCacheDao.kt`.

### 1.8 Connectivity handling

**Offline banner + stale indicator + sync-on-reconnect.** [`ConnectivityObserver`](app/src/main/java/ai/safepath/app/network/ConnectivityObserver.kt)
watches the default network via a `NetworkCallback` and emits a distinct online/offline
flow. It gates on `NET_CAPABILITY_INTERNET` (deliberately **not** `VALIDATED`, which is flaky
on emulators/VPNs/tunnels) — the "can we actually reach OUR backend" case is handled
separately by the repository's stale-cache path. A transition back online flushes the report
queue and refreshes the viewport. The UI shows a high-contrast "Offline" / "Showing saved
data" banner (icon + words, never colour alone).
*Files:* `network/ConnectivityObserver.kt`, `MapViewModel.kt` (`init` connectivity collector,
`isOffline`/`showingStaleCache` state), `MapScreen.kt` (`OfflineBanner`, `StatusBanner`,
`ErrorBanner`).

### 1.9 Backend client (talk only to Spring)

**Typed Retrofit client for `/api/v1`.** [`SafePathApi`](app/src/main/java/ai/safepath/app/data/SafePathApi.kt)
is a pure mirror of the contract — the two read endpoints (`risk/heatmap`, `hazards`), the
score (`risk/score`), the route (`route/safe`), and the hazard writes (`hazards`,
`hazards/{id}/vote`). [`RetrofitClient`](app/src/main/java/ai/safepath/app/data/RetrofitClient.kt)
builds it lazily against `BuildConfig.API_BASE_URL` with a body-logging interceptor in debug
only and sane timeouts. Wire DTOs and the tolerant enum parsing live in
[`Models.kt`](app/src/main/java/ai/safepath/app/data/Models.kt); `bboxParam` centralises the
contract's `minLng,minLat,maxLng,maxLat` ordering so callers can't swap it.
*Files:* `data/SafePathApi.kt`, `data/RetrofitClient.kt`, `data/Models.kt`, `data/ClientId.kt`.

### 1.10 Demo mode (DEBUG-only)

**Scripted drive for the stage demo.** A DEBUG-only "Demo" chip enters a real-world drive
simulation: real GPS stops, both directions endpoints become searchable, and after picking a
route **Start** replays the selected route's polyline (or a locked Silk Board corridor) as
scripted GPS at 1 Hz through the *exact same* marker + proximity path as real GPS — so the
rotating arrow, follow-camera, and spoken proximity warning all behave as in a real drive.
`setDemoMode`/`enterDemoMode` no-op in release, and the chip is gated on `BuildConfig.DEBUG`.
*Files:* [`location/DemoDriveSimulator.kt`](app/src/main/java/ai/safepath/app/location/DemoDriveSimulator.kt)
(`DEMO_ROUTE`, `densify`), `MapViewModel.kt` (`enterDemoMode`, `startSimulation`,
`demoMode`/`demoStatus`), `MapScreen.kt` (`DemoModeChip`, follow-camera `LaunchedEffect`).

### 1.11 Theme

Material 3 dynamic theme with the high-contrast, colour-blind-aware **risk colour tokens**
(`RiskGreen`/`RiskAmber`/`RiskRed`) that are always paired with a shape/label in the UI.
*Files:* `ui/theme/Color.kt`, [`ui/theme/Theme.kt`](app/src/main/java/ai/safepath/app/ui/theme/Theme.kt),
[`ui/theme/Type.kt`](app/src/main/java/ai/safepath/app/ui/theme/Type.kt).

---

## 2. Main flows

### 2.1 Viewport → heatmap → overlay

```
camera idle / map loaded / back-online
   → MapViewModel.loadViewport(bounds)
   → RiskRepository.getHeatmap(bbox)      ── network-first
        success → cache cells in Room (ttlSeconds) → return live cells
        IOException → serve cached cells (stale flag if past TTL)
   → also RiskRepository.getHazards(bbox) (best-effort, no cache)
   → MapUiState.heatmapCells / hazards
   → MapScreen draws RiskCell circles (H3Decoder centres) + HazardMarkers + legend
```

### 2.2 Proximity → warn → Gemma → speak (the "wow")

```
LocationProvider fix (or DemoDriveSimulator fix)
   → MapViewModel.checkProximity(driver)
   → nearest un-warned MED/HIGH cell within 350 m  (H3Decoder.cellCenter)
   → set ProximityAlert (blinking Why? pill)
   → ExplanationStore.get(h3)  ── cached/canned wording? speak instantly, done
      else RiskRepository.score(cell)  ── live factors (offline: cached cell factors)
           → GemmaExplainer.explain(score, level, factors)  ── template if no model
           → ExplanationStore.save(h3, gemmaWording)
           → VoiceController.speak(text)
```

### 2.3 Tap "Why?" → score → explain → show + speak

```
tap a risk cell / "Why?" pill / active alert
   → MapViewModel.explainPoint(point, cellHint)
   → open ExplanationBottomSheet immediately (cellHint numbers, "Analyzing…")
   → ExplanationStore.get(hint.h3) → fill + speak instantly if present
   → RiskRepository.score(point)  →  GemmaExplainer.explain(...)
   → publishExplanation → sheet shows text + backend numbers + factors + source badge
```

### 2.4 Safer route

```
search pick / long-press / demo endpoints
   → MapViewModel.requestRoute(dest) → recomputeRoute(origin, dest)
   → RiskRepository.safeRoute(origin, dest, preference)   ── network-first
        success → cache last trip (JSON) → routes
        IOException → replay cached trip iff endpoints within ~300 m, else offline error
   → RouteComparisonCard (pre-select recommended) → RouteOverlay polylines (+ red segments)
   → Start → follow-me NavBar + camera tracks GPS (or startSimulation in demo)
```

### 2.5 Report a hazard (online + offline)

```
report FAB → ReportHazardDialog(type, note)
   → MapViewModel.reportHazard → RiskRepository.reportHazard(location, type, …, clientId)
        online  → POST /hazards → "reported" → refresh markers
        offline → enqueue in Room outbox → "saved, will sync"
   → on reconnect / resume → syncPendingReports → RiskRepository.syncPendingHazards()
        replays outbox oldest-first (clientId dedupes); refresh markers
```

---

## 3. Backend integration

The app calls **only** these Spring `/api/v1` endpoints (via `SafePathApi`); it never
reaches the `ai-service`:

| Endpoint | Used for | Called from |
|----------|----------|-------------|
| `GET /risk/heatmap?bbox=&time=` | 🟢🟡🔴 overlay + offline tile cache | `RiskRepository.getHeatmap` |
| `GET /hazards?bbox=&since=` | community hazard markers | `RiskRepository.getHazards` |
| `POST /risk/score` | fresh score + factors for Gemma to explain | `RiskRepository.score` |
| `POST /route/safe` | fastest/safest candidate routes | `RiskRepository.safeRoute` |
| `POST /hazards` | submit a hazard report (live or replayed) | `RiskRepository.reportHazard` / `syncPendingHazards` |
| `POST /hazards/{id}/vote` | crowd-validate a hazard (client method present) | `SafePathApi.voteHazard` |

**Base URL configuration.** The backend base URL is *not* hardcoded. `build.gradle.kts`
reads `API_BASE_URL` from `apps/android/local.properties` (uncommitted) and exposes it as
`BuildConfig.API_BASE_URL`, which `RetrofitClient` consumes. It defaults to the Android
emulator's host loopback `http://10.0.2.2:8080/api/v1/`; set it to a public HTTPS tunnel
(ngrok/cloudflared) to run a sideloaded APK on a real phone. `usesCleartextTraffic="true"` +
the `INTERNET` permission allow the emulator loopback in debug.
*Files:* `app/build.gradle.kts` (`apiBaseUrl`, `buildConfigField`),
`data/RetrofitClient.kt`, `local.properties(.example)`, `AndroidManifest.xml`.

---

## 4. Config, data & contract

### 4.1 SDKs, keys & model setup

- **Google Maps SDK for Android** + Maps Compose + android-maps-utils
  (`PolyUtil`/`SphericalUtil`), and **Google Places SDK** for search type-ahead. The Maps
  key comes from `MAPS_API_KEY` in `local.properties`, injected into the manifest
  `com.google.android.geo.API_KEY` via `manifestPlaceholders` and exposed as
  `BuildConfig.MAPS_API_KEY`. Places is initialised once in `SafePathApplication`; a blank
  key degrades search to the platform Geocoder and the app still builds/runs.
- **On-device Gemma 4 E2B** via MediaPipe `com.google.mediapipe:tasks-genai`. The `.task`
  bundle is **not** in the APK — push it to `filesDir/gemma.task` or
  `/data/local/tmp/gemma.task` (see the app README / `MEMORY.md`). Absent ⇒ template
  fallback.
- **Uber H3** (`com.uber:h3`) decodes heatmap cell indexes to centres (native `.so` in
  `jniLibs/`, with a classpath fallback for JVM tests).
- **Voice** uses the platform `TextToSpeech` + `SpeechRecognizer` — no extra dependency.
- **Room** (`androidx.room` + KSP) for the offline cache; **Retrofit + Gson + OkHttp** for
  the client; **Fused Location Provider** for position.
*Files:* `app/build.gradle.kts`, `AndroidManifest.xml`, `SafePathApplication.kt`.

Configurable values are centralised near where they're owned rather than inlined: base/Maps
config in `build.gradle.kts`→`BuildConfig`; proximity radius, Bengaluru bias box, debounce,
demo throttle in `MapViewModel` companion constants; model paths/token budget/word cap in
`GemmaExplainer` companion; cache TTL/purge/route-match distances in `RiskRepository`
companion; risk colours in `ui/theme/Color.kt`; the Gemma persona in the editable
`assets/gemma_copilot_rules.md`.

### 4.2 Permissions (AndroidManifest)

`INTERNET`, `ACCESS_NETWORK_STATE` (connectivity banner + sync), `ACCESS_FINE_LOCATION` /
`ACCESS_COARSE_LOCATION` (driver marker + proximity, requested at runtime from `MapScreen`),
`RECORD_AUDIO` (Ask AI mic, requested on mic tap), and a `<queries>` entry for the speech
`RecognitionService` so `SpeechRecognizer.isRecognitionAvailable()` works.

### 4.3 Room schema (cache only, never a source of truth)

| Table | Entity | Holds |
|-------|--------|-------|
| `heatmap_cells` | `HeatmapCellEntity` | H3 cell, score, level, `;`-joined factors, fetch time, TTL |
| `cached_route` | `CachedRouteEntity` | single last-trip endpoints + preference + full `SafeRouteResponse` JSON |
| `pending_hazards` | `PendingHazardEntity` | offline hazard-report outbox (+ `clientId`) |
| `cached_explanations` | `CachedExplanationEntity` | last Gemma wording per H3 cell (wording only) |

Migrations are destructive by design (losing the cache costs one re-fetch).
*File:* `data/local/SafePathDatabase.kt` (version 3).

### 4.4 Shared enums the app must match (`04-api-spec.md`)

The app mirrors the contract's single-source-of-truth vocabulary and parses it tolerantly:

- **riskLevel:** `low | medium | high` — `RiskLevel.fromWire` (+ an `UNKNOWN` guard); the
  score→band fallback (Low < 2, Medium [2,4), High ≥ 4) matches the backend/ai-service.
- **factor codes:** `poor_lighting, heavy_truck_traffic, sharp_curve, junction,
  high_speed_zone, rain, low_visibility, high_traffic, accident_blackspot, narrow_road,
  active_hazard` — humanised for display/Gemma by `factorLabel`, with a safe fallback for any
  future code.
- **hazard type:** `waterlogging | pothole | accident | construction | poor_visibility |
  other` — the `HazardType` enum drives the report dropdown and the wire value.
*File:* `data/Models.kt`.

> Keep this `Design.md` updated in the same change that adds or alters a feature (per
> `.claude/docs/coding-guidelines.md` §4). It is the app-scoped complement to the repo-wide
> `.claude/docs/08-detailed-design.md`.
