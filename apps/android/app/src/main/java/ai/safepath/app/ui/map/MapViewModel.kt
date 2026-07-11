package ai.safepath.app.ui.map

import android.app.Application
import android.location.Geocoder
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ai.safepath.app.BuildConfig
import ai.safepath.app.ai.ExplanationStore
import ai.safepath.app.ai.GemmaExplainer
import ai.safepath.app.data.ClientId
import ai.safepath.app.data.Hazard
import ai.safepath.app.data.HazardType
import ai.safepath.app.data.HeatmapCell
import ai.safepath.app.data.RiskLevel
import ai.safepath.app.data.RiskRepository
import ai.safepath.app.data.RouteOption
import ai.safepath.app.data.RoutePreference
import ai.safepath.app.data.ScoreResult
import ai.safepath.app.location.DemoDriveSimulator
import ai.safepath.app.location.LocationProvider
import ai.safepath.app.network.ConnectivityObserver
import ai.safepath.app.voice.VoiceController
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.AutocompleteSessionToken
import com.google.android.libraries.places.api.model.Place
import com.google.android.libraries.places.api.model.RectangularBounds
import com.google.android.libraries.places.api.net.FetchPlaceRequest
import com.google.android.libraries.places.api.net.FindAutocompletePredictionsRequest
import com.google.android.libraries.places.api.net.PlacesClient
import com.google.maps.android.PolyUtil
import com.google.maps.android.SphericalUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Immutable UI state for the map screen. The composable renders exactly this — no
 * business logic in the view.
 */
data class MapUiState(
    val heatmapCells: List<HeatmapCell> = emptyList(),
    val hazards: List<Hazard> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    /** True once the first viewport load has finished (gates the "no data" empty state). */
    val hasLoadedViewport: Boolean = false,
    /** True when the device has no validated internet connection (persistent banner). */
    val isOffline: Boolean = false,
    /** True when the heatmap on screen came from an EXPIRED offline cache (visible hint). */
    val showingStaleCache: Boolean = false,
    /** Hazard reports queued offline, waiting to sync ("N reports queued…" indicator). */
    val pendingReportCount: Int = 0,
    /** Live driver position for the marker + proximity trigger; null until first fix. */
    val driverLocation: LatLng? = null,
    /** The "⚠ Why?" bottom sheet — null when hidden. */
    val explanation: ExplanationUiState? = null,
    /** Active proximity warning (a risk zone just ahead) — drives the blinking Why? alert. */
    val activeAlert: ProximityAlert? = null,
    /** True while the mic is actively listening for an "Ask AI" question. */
    val isListening: Boolean = false,
    /** Transient one-line voice/mic status (e.g. errors) shown near the mic button. */
    val voiceStatus: String? = null,
    /** Type-ahead matches for the destination search bar (tap one → route to it). */
    val searchSuggestions: List<SearchSuggestion> = emptyList(),
    /** Safer-route state: the destination, candidate routes, and the selected route. */
    val route: RouteUiState = RouteUiState(),
    /** Report-a-hazard state: dialog visibility, in-flight, and a transient result banner. */
    val report: ReportUiState = ReportUiState(),
    /** DEBUG-only demo (Phase 6): true from entering the simulated-navigation demo until exit. */
    val demoMode: Boolean = false,
    /** One-line demo instruction/status ("search a start and destination…"). */
    val demoStatus: String? = null,
    /** Heading (degrees) of the last driver fix — rotates the arrow marker. */
    val driverBearing: Float = 0f,
) {
    /** True while the scripted demo simulation is the position source instead of GPS. */
    val isDemoMode: Boolean get() = demoMode

    /** Directions-planning UI is up: a destination is set, or we're in demo endpoint entry. */
    val planningUi: Boolean get() = !route.navigating && (route.destination != null || demoMode)
}

/**
 * Safer-route UI state. Holds the tapped [destination], the backend's candidate [routes]
 * (fastest + safest), the [selectedRouteId] to draw, and load/error flags. [fromCache] is
 * true when the routes were replayed from the offline cache (last saved trip). The app
 * draws only what the backend returned — it never computes routes or risk.
 */
data class RouteUiState(
    val destination: LatLng? = null,
    val destinationLabel: String = "",
    /** Explicit start point; null means "Your location" (resolved to live GPS at request time). */
    val origin: LatLng? = null,
    val originLabel: String = "Your location",
    val routes: List<RouteOption> = emptyList(),
    val selectedRouteId: String? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val fromCache: Boolean = false,
    /** True once the driver taps "Start" — the UI collapses to the follow-me nav bar. */
    val navigating: Boolean = false,
) {
    /** The currently selected route (defaults to the recommended/first when unset). */
    val selectedRoute: RouteOption?
        get() = routes.firstOrNull { it.id == selectedRouteId }
            ?: routes.firstOrNull { it.recommended }
            ?: routes.firstOrNull()

    /** Directions-planning phase: a destination is set but we haven't started moving yet. */
    val planning: Boolean get() = destination != null && !navigating
}

/**
 * One match for the search bar's suggestion list. Comes from Google Places autocomplete
 * (ranked named places) when available, else the platform Geocoder fallback.
 *
 * A Places prediction carries no coordinates — only a [placeId] to resolve later — so [latLng]
 * is null until [MapViewModel.fetchPlaceLatLng] fetches the picked place's Place Details. A
 * Geocoder fallback row is the reverse: it already has [latLng] and no [placeId].
 */
data class SearchSuggestion(
    val title: String,
    val subtitle: String?,
    val latLng: LatLng?,
    val placeId: String? = null,
)

/**
 * An active proximity warning: a MEDIUM/HIGH risk zone the driver is approaching. Beyond the
 * spoken warning it drives a visual cue (the blinking Why? pill); tapping that opens the full
 * reason for [cell] via [MapViewModel.explainActiveAlert].
 */
data class ProximityAlert(
    val center: LatLng,
    val cell: HeatmapCell,
    val riskLevel: RiskLevel,
    val riskScore: Double,
)

/** State for the "Report a hazard" flow: dialog open, submitting, and a result message. */
data class ReportUiState(
    val dialogVisible: Boolean = false,
    val isSubmitting: Boolean = false,
    val resultMessage: String? = null,
)

/**
 * State of the risk-explanation bottom sheet. Carries the backend numbers (display only)
 * and the on-device Gemma text (or template fallback). [isGenerating] drives a spinner
 * while Gemma runs.
 */
data class ExplanationUiState(
    val title: String,
    val riskLevel: RiskLevel,
    val riskScore: Double,
    val factors: List<String>,
    val explanationText: String,
    val isGenerating: Boolean = false,
    /** Whether the text came from Gemma or the template fallback (for a small badge). */
    val fromModel: Boolean = false,
)

/**
 * MVVM ViewModel backing [MapScreen]. Holds heatmap cells + hazards as a [StateFlow] and
 * loads them per viewport; also owns the Phase 2 AI experience:
 *
 *  - **Score + explain:** tap a cell / the "Why?" button → [RiskRepository.score] for that
 *    point → [GemmaExplainer.explain] (on-device Gemma; template fallback) → shown in a
 *    bottom sheet AND spoken via [VoiceController].
 *  - **Ask AI:** [startAskAi] listens for a free-form question and answers it via Gemma
 *    over the current risk context, spoken back.
 *  - **Proximity trigger:** [startLocationUpdates] watches the driver's position and speaks
 *    a warning ONCE per high-risk cell as they approach (debounced by cell id).
 *
 * Phase 5 adds offline resilience, but the *decisions* live in [RiskRepository] (cache vs
 * network); this ViewModel only mirrors the outcome into state: the offline banner
 * ([ConnectivityObserver]), the stale-cache indicator, the queued-report count, and a
 * queue flush ([syncPendingReports]) on reconnect / app resume. Offline, the explanation
 * path stays fully on-device: cached cell level + Gemma (or its template) + TTS.
 *
 * Phase 6 (demo prep) adds two things:
 *  - **Demo mode** ([setDemoMode], DEBUG builds only): swaps the Fused Location feed for
 *    [DemoDriveSimulator]'s scripted drive so the proximity warning fires on cue on stage.
 *    Everything downstream is untouched — the scripted fixes flow through the exact same
 *    marker + [checkProximity] path as real GPS.
 *  - **Instant explanations** ([ExplanationStore]): the last Gemma wording per cell (plus
 *    one canned Silk Board demo entry) shows/speaks immediately, then live Gemma replaces
 *    it. Wording only — scores always come live from the backend.
 *
 * The app performs no scoring/routing/validation — the backend owns those; Gemma only
 * EXPLAINS the backend's score + factors.
 */
class MapViewModel @JvmOverloads constructor(
    application: Application,
    private val repository: RiskRepository = RiskRepository(application.applicationContext),
    private val gemma: GemmaExplainer = GemmaExplainer(application.applicationContext),
    private val voice: VoiceController = VoiceController(application.applicationContext),
    private val locationProvider: LocationProvider = LocationProvider(application.applicationContext),
    private val connectivity: ConnectivityObserver = ConnectivityObserver(application.applicationContext),
    private val explanationStore: ExplanationStore = ExplanationStore(application.applicationContext),
    private val demoDrive: DemoDriveSimulator = DemoDriveSimulator(),
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(MapUiState())
    val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

    // Track the in-flight viewport load so rapid camera changes cancel the stale request.
    private var loadJob: Job? = null
    private var locationJob: Job? = null
    private var demoJob: Job? = null
    private var scoreJob: Job? = null
    private var routeJob: Job? = null
    private var searchJob: Job? = null
    private var suggestJob: Job? = null
    private var reportJob: Job? = null
    private var syncJob: Job? = null

    // Last visible viewport — reused to refresh hazard markers after a report lands.
    private var lastBounds: LatLngBounds? = null

    /** When the viewport was last actually loaded — throttles demo-follow reloads. */
    private var lastViewportLoadMs = 0L

    // Cells we've already warned about, so the proximity trigger fires once per zone.
    private val warnedCells = mutableSetOf<String>()

    // Demo simulation bookkeeping (DEBUG only): last fix, for deriving the arrow heading.
    private var lastDemoFix: LatLng? = null

    /** Stable per-device UUID for offline-sync dedupe on hazard reports (contract `clientId`). */
    private val clientId: String = ClientId.get(application)

    // --- Search type-ahead: Google Places (preferred) or the Geocoder fallback ---
    /**
     * Places client for the search bar's autocomplete, or null when Places isn't usable
     * (blank [BuildConfig.MAPS_API_KEY] or [Places.initialize] never ran — see
     * [ai.safepath.app.SafePathApplication]). Null flips the whole search path back to the
     * platform [Geocoder] so the app still builds and runs.
     */
    private val placesClient: PlacesClient? =
        if (BuildConfig.MAPS_API_KEY.isNotBlank() && Places.isInitialized()) {
            runCatching { Places.createClient(application) }.getOrNull()
        } else {
            null
        }

    /** True when Google Places autocomplete is wired up; false ⇒ use the Geocoder fallback. */
    private val placesAvailable: Boolean get() = placesClient != null

    /**
     * Google's billing session token: created when a fresh search starts, reused across every
     * keystroke of [findAutocompletePredictions], and passed to [fetchPlace] on the pick — then
     * nulled so the next search opens a new session (this is how Places bills a whole search as
     * one unit). Null between searches; only ever touched from the main thread.
     */
    private var sessionToken: AutocompleteSessionToken? = null

    init {
        // Connectivity → offline banner; a transition back online flushes the report
        // queue and refreshes the viewport so cached data is replaced with live data.
        viewModelScope.launch {
            connectivity.observe().collect { online ->
                val wasOffline = _uiState.value.isOffline
                _uiState.update { it.copy(isOffline = !online) }
                if (online && wasOffline) {
                    syncPendingReports()
                    lastBounds?.let { loadViewport(it) }
                }
            }
        }
        // Mirror the offline outbox size into the UI ("N reports queued — will sync…").
        viewModelScope.launch {
            repository.pendingHazardCount().collect { count ->
                _uiState.update { it.copy(pendingReportCount = count) }
            }
        }
    }

    /**
     * Fetch the heatmap + hazards for the currently visible [bounds]. Safe to call on
     * every camera-idle: it cancels any previous in-flight load first. Offline, the
     * repository serves cached cells (flagged stale past their TTL); hazard markers are
     * best-effort — a failed hazards fetch keeps the previous markers rather than erroring.
     */
    fun loadViewport(bounds: LatLngBounds, time: String? = null) {
        lastBounds = bounds
        // The follow-camera idles once per demo fix; skip most of those reloads.
        val now = android.os.SystemClock.elapsedRealtime()
        if (_uiState.value.route.navigating &&
            now - lastViewportLoadMs < DEMO_VIEWPORT_THROTTLE_MS
        ) {
            return
        }
        lastViewportLoadMs = now
        val sw = bounds.southwest
        val ne = bounds.northeast

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val heatmap = repository.getHeatmap(
                    minLng = sw.longitude,
                    minLat = sw.latitude,
                    maxLng = ne.longitude,
                    maxLat = ne.latitude,
                    time = time,
                )
                val hazards = try {
                    repository.getHazards(
                        minLng = sw.longitude,
                        minLat = sw.latitude,
                        maxLng = ne.longitude,
                        maxLat = ne.latitude,
                    ).hazards
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null // keep whatever markers we already had
                }
                _uiState.update {
                    it.copy(
                        heatmapCells = heatmap.cells,
                        hazards = hazards ?: it.hazards,
                        isLoading = false,
                        errorMessage = null,
                        hasLoadedViewport = true,
                        showingStaleCache = heatmap.fromCache && heatmap.stale,
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // don't swallow cancellation from a superseded viewport load
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        hasLoadedViewport = true,
                        // Never surface raw exception text to the driver — always friendly copy.
                        errorMessage = if (e is IOException) {
                            "Offline — no saved risk data for this area yet."
                        } else {
                            "Couldn't load risk data. Try again in a moment."
                        },
                    )
                }
            }
        }
    }

    // --- Offline outbox: flush queued hazard reports ---------------------------

    /**
     * Replay queued offline hazard reports against the backend. Called when connectivity
     * returns and on app resume; also safe to call any time (no-op while one is running
     * or when the queue is empty). On success the markers refresh so synced reports appear.
     */
    fun syncPendingReports() {
        if (syncJob?.isActive == true) return
        syncJob = viewModelScope.launch {
            val synced = try {
                repository.syncPendingHazards()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                0 // stay queued; we'll retry on the next reconnect/resume
            }
            if (synced > 0) {
                _uiState.update {
                    it.copy(report = it.report.copy(resultMessage = "Queued reports synced. Thanks!"))
                }
                lastBounds?.let { loadViewport(it) }
            }
        }
    }

    // --- Location + proximity trigger ---------------------------------------

    /**
     * Begin observing the driver's location (call after location permission is granted).
     * Updates the marker and drives the proximity trigger. Idempotent — a second call
     * replaces the previous subscription. No-op while demo mode is replaying the scripted
     * drive (the two feeds must never run at once).
     */
    fun startLocationUpdates() {
        if (_uiState.value.demoMode) return
        if (locationJob?.isActive == true) return
        locationJob = viewModelScope.launch {
            locationProvider.locationUpdates().collect { latLng ->
                // Turn the navigation arrow toward travel: heading from the previous fix,
                // but only once we've actually moved a few metres (GPS jitter while parked
                // must not spin the arrow). Otherwise keep the last heading.
                val prev = _uiState.value.driverLocation
                val bearing = prev
                    ?.takeIf { SphericalUtil.computeDistanceBetween(it, latLng) >= MIN_BEARING_MOVE_METERS }
                    ?.let { SphericalUtil.computeHeading(it, latLng).toFloat() }
                    ?: _uiState.value.driverBearing
                _uiState.update { it.copy(driverLocation = latLng, driverBearing = bearing) }
                checkProximity(latLng)
            }
        }
    }

    fun stopLocationUpdates() {
        locationJob?.cancel()
        locationJob = null
    }

    // --- Demo mode (Phase 6, DEBUG builds only) --------------------------------

    /**
     * Enter the DEBUG-only demo — a real-world drive simulation. Real GPS stops and the
     * normal directions UI opens with BOTH endpoints searchable (there's no live location to
     * start from in a simulation). The driver searches a start + destination, picks the
     * safest route, then taps Start: [startNavigation] replays that route as scripted GPS
     * (see [startSimulation]), so the moving arrow, follow-camera and proximity voice-alerts
     * all behave exactly like a real drive. Exit via the panel's ✕ or the nav bar's End
     * ([clearRoute]).
     */
    fun enterDemoMode() {
        if (!BuildConfig.DEBUG) return
        demoJob?.cancel()
        stopLocationUpdates()
        warnedCells.clear()
        lastDemoFix = null
        _uiState.update {
            it.copy(
                demoMode = true,
                driverLocation = null,
                demoStatus = "Demo: search a start and destination, then pick a route.",
                // Fresh entry with an empty, searchable origin (no GPS start in the demo).
                route = RouteUiState(originLabel = ""),
            )
        }
    }

    /**
     * Replay the SELECTED [route]'s polyline as a scripted drive (DEBUG demo). The app
     * computes no path itself — it drives what the backend returned. Everything downstream
     * (the rotating arrow, follow-camera, and the ≤350 m proximity voice-alerts) is identical
     * to real GPS; only the position feed is scripted.
     */
    private fun startSimulation(route: RouteOption) {
        val waypoints = route.polyline
            ?.let { runCatching { PolyUtil.decode(it) }.getOrNull() }
            ?.takeIf { it.size >= 2 }
            ?: return
        demoJob?.cancel() // never let two scripted drives overlap
        warnedCells.clear() // every run re-earns its warnings
        lastDemoFix = null
        _uiState.update {
            it.copy(route = it.route.copy(navigating = true), demoStatus = null)
        }
        demoJob = viewModelScope.launch {
            val path = DemoDriveSimulator.densify(waypoints)
            demoDrive.locationUpdates(path).collect { fix ->
                val bearing = lastDemoFix
                    ?.let { prev -> SphericalUtil.computeHeading(prev, fix).toFloat() }
                    ?: _uiState.value.driverBearing
                lastDemoFix = fix
                _uiState.update { it.copy(driverLocation = fix, driverBearing = bearing) }
                checkProximity(fix)
            }
            _uiState.update { it.copy(demoStatus = "Demo arrived at the destination.") }
        }
    }

    /**
     * Proximity trigger: if the driver is within [PROXIMITY_METERS] of a MEDIUM- or
     * HIGH-risk cell they haven't been warned about yet, score that cell, speak a warning,
     * and remember it so we warn once per zone. Only the nearest un-warned cell fires.
     *
     * A cell with a cached/canned wording ([ExplanationStore]) is spoken instantly with
     * zero generation latency (the on-stage guarantee); only the WORDING is cached — the
     * cell's level/score on screen are still the backend's numbers.
     *
     * Works fully offline: if `/risk/score` is unreachable the warning falls back to the
     * (possibly cached) cell's own level/score, and Gemma + TTS are on-device anyway.
     */
    private fun checkProximity(driver: LatLng) {
        val nearest = _uiState.value.heatmapCells
            .asSequence()
            .filter {
                // Warn on MEDIUM and HIGH cells (never LOW/UNKNOWN — that would alert
                // constantly); still once per cell via `warnedCells`.
                (it.riskLevel == RiskLevel.HIGH || it.riskLevel == RiskLevel.MEDIUM) &&
                    it.h3 !in warnedCells
            }
            .mapNotNull { cell ->
                val center = H3Decoder.cellCenter(cell.h3) ?: return@mapNotNull null
                val meters = SphericalUtil.computeDistanceBetween(driver, center)
                cell to meters
            }
            .filter { (_, meters) -> meters <= PROXIMITY_METERS }
            .minByOrNull { (_, meters) -> meters }
            ?.first ?: return

        warnedCells.add(nearest.h3)
        val center = H3Decoder.cellCenter(nearest.h3) ?: return
        // Visual cue alongside the spoken warning: the Why? pill blinks with this zone's
        // level. Tapping it opens the exact reason (see [explainActiveAlert]). Uses the
        // cell's own level/score; the sheet refreshes live numbers when opened.
        _uiState.update {
            it.copy(
                activeAlert = ProximityAlert(
                    center = center,
                    cell = nearest,
                    riskLevel = nearest.riskLevel,
                    riskScore = nearest.riskScore,
                ),
            )
        }
        // Fetch fresh factors from the backend, then speak Gemma's warning (no UI sheet —
        // the driver shouldn't look at the screen; this is the hands-free "wow").
        viewModelScope.launch {
            // Instant path (Phase 6): a saved/canned wording for this cell speaks with no
            // generation lag. The warning must land BEFORE the driver reaches the zone.
            explanationStore.get(nearest.h3)?.let { cached ->
                voice.speak(cached.text)
                return@launch
            }

            val result = runCatching {
                repository.score(lat = center.latitude, lng = center.longitude, id = nearest.h3)
            }.getOrNull()

            val level = result?.riskLevel ?: nearest.riskLevel
            // Live factors when online; OFFLINE fall back to the cached cell's own factors
            // (Route A payoff) so Gemma explains the real reasons, not just the bare level.
            val factors = result?.factorLabels() ?: nearest.factorLabels()
            val score = result?.riskScore ?: nearest.riskScore
            val explanation = gemma.explain(score, level, factors)
            explanationStore.save(nearest.h3, explanation) // Gemma wording only; no-op for template
            voice.speak(explanation.text)
        }
    }

    // --- Tap "Why?" → score → explain → show + speak -------------------------

    /**
     * Explain the risk at [point] (a tapped high-risk cell, or the driver's current
     * position from the "Why?" button). Scores the point via the backend, then asks
     * on-device Gemma to explain the returned factors. Shows the result in the bottom
     * sheet and speaks it. [cellHint] pre-fills the sheet from already-known cell data so
     * it opens instantly while scoring/generation runs.
     *
     * Phase 6: if the cell already has a saved/canned wording ([ExplanationStore]), it
     * fills the sheet AND is spoken immediately (the sheet is never blank on stage);
     * live scoring + Gemma still run and their text replaces it when ready — silently,
     * so one tap never speaks twice. A template result never overwrites a shown cached
     * sentence (it would only lose polish); the backend's numbers always refresh.
     *
     * Offline this still produces a spoken/text explanation: scoring fails → we explain
     * the cached cell's own risk level via on-device Gemma (or its template) instead.
     */
    fun explainPoint(point: LatLng, cellHint: HeatmapCell? = null) {
        scoreJob?.cancel()
        // Open the sheet immediately with whatever we already know.
        _uiState.update {
            it.copy(
                explanation = ExplanationUiState(
                    title = "Why is this risky?",
                    riskLevel = cellHint?.riskLevel ?: RiskLevel.UNKNOWN,
                    riskScore = cellHint?.riskScore ?: 0.0,
                    factors = emptyList(),
                    explanationText = "Analyzing this location…",
                    isGenerating = true,
                ),
            )
        }
        scoreJob = viewModelScope.launch {
            // Instant path (Phase 6): saved/canned wording for this cell — wording only,
            // the numbers on the sheet stay the backend's.
            val cached = explanationStore.get(cellHint?.h3)
            if (cached != null) {
                _uiState.update {
                    it.copy(
                        explanation = it.explanation?.copy(
                            explanationText = cached.text,
                            isGenerating = true, // live path still running below
                            fromModel = cached.fromGemma,
                        ),
                    )
                }
                voice.speak(cached.text)
            }

            // Live path: backend score → on-device Gemma. Unchanged by the cache above.
            val result = runCatching {
                repository.score(lat = point.latitude, lng = point.longitude, id = cellHint?.h3)
            }.getOrNull()

            // Backend unreachable → explain the cell hint's own (possibly cached) numbers,
            // including its cached factors (Route A payoff) so the offline explanation names
            // the real reasons instead of feeding Gemma an empty factor list.
            val level = result?.riskLevel ?: cellHint?.riskLevel ?: RiskLevel.UNKNOWN
            val score = result?.riskScore ?: cellHint?.riskScore ?: 0.0
            val factors = result?.factorLabels() ?: cellHint?.factorLabels() ?: emptyList()
            val explanation = gemma.explain(score, level, factors)
            explanationStore.save(cellHint?.h3, explanation) // Gemma wording only

            // Fresh Gemma text replaces the cached wording; a TEMPLATE never downgrades a
            // cached/canned sentence already on screen.
            val fresh = explanation.source == GemmaExplainer.Source.GEMMA
            val text: String
            val fromModel: Boolean
            if (cached != null && !fresh) {
                text = cached.text
                fromModel = cached.fromGemma
            } else {
                text = explanation.text
                fromModel = fresh
            }
            publishExplanation(
                level = level,
                score = score,
                factors = factors,
                text = text,
                fromModel = fromModel,
                // The cached wording was already spoken above — never speak twice per tap.
                speak = cached == null,
            )
        }
    }

    private fun publishExplanation(
        level: RiskLevel,
        score: Double,
        factors: List<String>,
        text: String,
        fromModel: Boolean,
        speak: Boolean = true,
    ) {
        _uiState.update {
            it.copy(
                explanation = ExplanationUiState(
                    title = "Why is this risky?",
                    riskLevel = level,
                    riskScore = score,
                    factors = factors,
                    explanationText = text,
                    isGenerating = false,
                    fromModel = fromModel,
                ),
            )
        }
        if (speak) voice.speak(text)
    }

    /** Dismiss the explanation bottom sheet and stop any active speech. */
    fun dismissExplanation() {
        voice.stopSpeaking()
        _uiState.update { it.copy(explanation = null) }
    }

    /** Clear the blinking proximity alert (auto-dismiss, or once its reason is opened). */
    fun dismissAlert() {
        _uiState.update { it.copy(activeAlert = null) }
    }

    /**
     * Open the full reason for the active proximity alert — the exact score, factors and
     * on-device explanation for that risk zone (tapping the blinking Why? pill).
     */
    fun explainActiveAlert() {
        val alert = _uiState.value.activeAlert ?: return
        _uiState.update { it.copy(activeAlert = null) }
        explainPoint(alert.center, alert.cell)
    }

    // --- "Ask AI": free-form voice question ----------------------------------

    /**
     * Start hands-free "Ask AI": listen for a question, answer it with Gemma over the
     * current risk context, and speak the answer. Requires `RECORD_AUDIO` (checked by the
     * UI before calling). Falls back to a template answer if the model is unavailable.
     */
    fun startAskAi() {
        if (!voice.isRecognitionAvailable()) {
            _uiState.update { it.copy(voiceStatus = "Speech recognition isn't available.") }
            return
        }
        voice.stopSpeaking()
        _uiState.update { it.copy(isListening = true, voiceStatus = "Listening…") }
        voice.startListening(
            onResult = { question ->
                _uiState.update { it.copy(isListening = false, voiceStatus = "Thinking…") }
                answerQuestion(question)
            },
            onError = { message ->
                _uiState.update { it.copy(isListening = false, voiceStatus = message) }
            },
            onReadyForSpeech = {
                _uiState.update { it.copy(isListening = true, voiceStatus = "Listening…") }
            },
        )
    }

    private fun answerQuestion(question: String) {
        viewModelScope.launch {
            val answer = gemma.ask(question, currentContextSummary())
            _uiState.update {
                it.copy(
                    voiceStatus = null,
                    explanation = ExplanationUiState(
                        title = "\"$question\"",
                        riskLevel = it.explanation?.riskLevel ?: RiskLevel.UNKNOWN,
                        riskScore = it.explanation?.riskScore ?: 0.0,
                        factors = it.explanation?.factors ?: emptyList(),
                        explanationText = answer.text,
                        isGenerating = false,
                        fromModel = answer.source == GemmaExplainer.Source.GEMMA,
                    ),
                )
            }
            voice.speak(answer.text)
        }
    }

    /**
     * A short human string describing the current risk context, used to ground the
     * free-form "Ask AI" answer. Prefers the open explanation sheet; else summarises the
     * highest-risk cell in view; else a neutral default.
     */
    private fun currentContextSummary(): String {
        val state = _uiState.value
        state.explanation?.let { e ->
            val factors = if (e.factors.isEmpty()) "" else "; factors: ${e.factors.joinToString(", ")}"
            return "Risk level ${e.riskLevel.name.lowercase()}$factors"
        }
        val topCell = state.heatmapCells.maxByOrNull { it.riskScore }
        return if (topCell != null) {
            "Nearby risk level is ${topCell.riskLevel.name.lowercase()}"
        } else {
            "No specific risk data is loaded right now"
        }
    }

    fun clearVoiceStatus() {
        _uiState.update { it.copy(voiceStatus = null) }
    }

    // --- Safer route: set destination → POST /route/safe → draw + compare -----

    /**
     * Request safer routes from the driver's current position (fallback: last viewport
     * centre) to [destination] via `POST /api/v1/route/safe`. Stores the returned routes
     * and pre-selects the backend's recommended one. The app draws the polylines — it does
     * NO routing/scoring.
     *
     * Offline, the repository replays the last saved trip when the endpoints match it
     * (within a few hundred metres); otherwise a short offline error is shown.
     */
    fun requestRoute(
        destination: LatLng,
        label: String = "Dropped pin",
    ) {
        _uiState.update {
            it.copy(
                route = it.route.copy(
                    destination = destination,
                    destinationLabel = label,
                    selectedRouteId = null,
                    navigating = false,
                ),
            )
        }
        recomputeRoute()
    }

    /** Set the trip start explicitly (null ⇒ "Your location" / live GPS) and re-route. */
    fun setOrigin(origin: LatLng?, label: String) {
        clearSuggestions()
        _uiState.update {
            it.copy(route = it.route.copy(origin = origin, originLabel = label))
        }
        recomputeRoute()
    }

    /** Reset the start back to the live driver location. */
    fun useCurrentLocationAsOrigin() = setOrigin(null, "Your location")

    /** A picked suggestion becomes the trip start (Google-Maps two-field directions). */
    fun setOriginFromSuggestion(suggestion: SearchSuggestion) {
        clearSuggestions()
        resolveSuggestion(suggestion) { latLng -> setOrigin(latLng, suggestion.title) }
    }

    /** Swap start ⇄ destination (the ⇅ button) and re-route. */
    fun swapEndpoints() {
        val r = _uiState.value.route
        val dest = r.destination ?: return
        val newDestination = r.origin ?: _uiState.value.driverLocation
        if (newDestination == null) {
            _uiState.update {
                it.copy(
                    route = it.route.copy(
                        errorMessage = "Waiting for your location — try again in a moment.",
                    ),
                )
            }
            return
        }
        clearSuggestions()
        _uiState.update {
            it.copy(
                route = it.route.copy(
                    origin = dest,
                    originLabel = r.destinationLabel.ifBlank { "Dropped pin" },
                    destination = newDestination,
                    destinationLabel = if (r.origin != null) r.originLabel else "Your location",
                    selectedRouteId = null,
                ),
            )
        }
        recomputeRoute()
    }

    /**
     * Request candidate routes (fastest + safest) for the current origin/destination from the
     * backend. Origin falls back to the live driver location (then the map centre) when unset.
     * Offline, the repository replays the last saved trip when the endpoints match it
     * (within a few hundred metres); otherwise a short offline error is shown.
     */
    private fun recomputeRoute() {
        val destination = _uiState.value.route.destination ?: return
        val origin = _uiState.value.route.origin
            ?: _uiState.value.driverLocation
            ?: lastBounds?.center
        if (origin == null) {
            _uiState.update {
                it.copy(
                    route = it.route.copy(
                        errorMessage = "Waiting for your location — try again in a moment.",
                    ),
                )
            }
            return
        }

        routeJob?.cancel()
        _uiState.update {
            it.copy(
                route = it.route.copy(isLoading = true, errorMessage = null, fromCache = false),
                // Both endpoints are in and routing has begun — drop the demo entry hint so
                // it doesn't overlap the route sheet.
                demoStatus = null,
            )
        }
        routeJob = viewModelScope.launch {
            try {
                val result = repository.safeRoute(
                    origin = origin,
                    destination = destination,
                    preference = RoutePreference.BALANCED,
                )
                val recommended = result.routes.firstOrNull { it.recommended }
                    ?: result.routes.firstOrNull()
                _uiState.update {
                    it.copy(
                        route = it.route.copy(
                            routes = result.routes,
                            selectedRouteId = recommended?.id,
                            isLoading = false,
                            fromCache = result.fromCache,
                            errorMessage = if (result.routes.isEmpty()) {
                                "No routes found for this destination."
                            } else {
                                null
                            },
                        ),
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        route = it.route.copy(
                            isLoading = false,
                            // Never surface raw exception text to the driver.
                            errorMessage = if (e is IOException) {
                                "Offline — no saved route for this trip yet."
                            } else {
                                "Couldn't get a route. Try again in a moment."
                            },
                        ),
                    )
                }
            }
        }
    }

    /**
     * Debounced type-ahead for the search fields: turn [query] into up to [MAX_SUGGESTIONS]
     * Bengaluru-area matches shown under the active field. Prefers Google Places autocomplete
     * (ranked named places, like the Maps search box) and falls back to the platform Geocoder.
     * Either way it's a place lookup, not business logic — routing and risk scoring stay in the
     * backend; a picked suggestion still funnels into the exact same [requestRoute] flow.
     */
    fun onSearchQueryChanged(query: String) {
        suggestJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(searchSuggestions = emptyList()) }
            return
        }
        suggestJob = viewModelScope.launch {
            delay(SUGGEST_DEBOUNCE_MS)
            val suggestions = if (placesAvailable) {
                autocomplete(query)
            } else {
                // Geocoder fallback. Ask for extra candidates because we hard-filter to the
                // Bengaluru box below (the box passed to the Geocoder is only a *bias*).
                geocode(query, MAX_SUGGESTIONS * 3)
                    .filter { it.isWithinBengaluru() }
                    .map { it.toSearchSuggestion() }
                    .distinctBy { it.title to it.subtitle }
                    .take(MAX_SUGGESTIONS)
            }
            _uiState.update { it.copy(searchSuggestions = suggestions) }
        }
    }

    /**
     * Google Places autocomplete for [query], biased to the greater-Bengaluru box and the `IN`
     * country (same local intent as the old Geocoder bounding-box filter). Returns ranked NAMED
     * places rather than postal-address rows. Predictions carry NO coordinates — [placeId] is
     * resolved to a lat/lng on demand via [fetchPlaceLatLng] when the driver picks one. Reuses
     * [sessionToken] across keystrokes so Google bills the whole search as one session. Any
     * failure yields an empty list (the dropdown just stays empty). Runs on the caller's coroutine.
     */
    private suspend fun autocomplete(query: String): List<SearchSuggestion> {
        val client = placesClient ?: return emptyList()
        // A fresh search starts a new billing session; keystrokes within it reuse the token.
        if (sessionToken == null) sessionToken = AutocompleteSessionToken.newInstance()
        val request = FindAutocompletePredictionsRequest.builder()
            .setQuery(query)
            .setSessionToken(sessionToken)
            .setLocationBias(
                RectangularBounds.newInstance(
                    LatLng(BLR_SOUTH_LAT, BLR_WEST_LNG), // southwest
                    LatLng(BLR_NORTH_LAT, BLR_EAST_LNG), // northeast
                ),
            )
            .setCountries("IN")
            .build()
        return runCatching {
            client.findAutocompletePredictions(request).await().autocompletePredictions
                .take(MAX_SUGGESTIONS)
                .map { prediction ->
                    SearchSuggestion(
                        title = prediction.getPrimaryText(null).toString(),
                        subtitle = prediction.getSecondaryText(null).toString(),
                        latLng = null, // resolved lazily on pick (see fetchPlaceLatLng)
                        placeId = prediction.placeId,
                    )
                }
        }.getOrDefault(emptyList())
    }

    /**
     * Resolve a Google [placeId] to its coordinates via Place Details, passing the current
     * [sessionToken] (this "closes" the billing session started by [autocomplete]) and then
     * clearing it so the next search opens a fresh session. Requests only LAT_LNG + NAME to keep
     * the call cheap. Returns null on any failure. Runs on the caller's coroutine.
     */
    private suspend fun fetchPlaceLatLng(placeId: String): LatLng? {
        val client = placesClient ?: return null
        val request = FetchPlaceRequest.builder(placeId, listOf(Place.Field.LAT_LNG, Place.Field.NAME))
            .setSessionToken(sessionToken)
            .build()
        val latLng = runCatching {
            client.fetchPlace(request).await().place.latLng
        }.getOrNull()
        // A place has been picked → end the session so the next search is billed separately.
        sessionToken = null
        return latLng
    }

    /** A tapped suggestion becomes the destination — same flow as a long-press. */
    fun setDestinationFromSuggestion(suggestion: SearchSuggestion) {
        clearSuggestions()
        resolveSuggestion(suggestion) { latLng -> requestRoute(latLng, suggestion.title) }
    }

    /**
     * Resolve a picked [suggestion] to coordinates, then hand them to [onResolved] (which sets
     * the origin or requests a route). A Geocoder fallback row already carries its [latLng]; a
     * Places prediction has none, so we [fetchPlaceLatLng] its [SearchSuggestion.placeId] (async,
     * closing the autocomplete session). Unresolvable places surface a calm one-line error rather
     * than crashing — routing/scoring downstream is unchanged.
     */
    private fun resolveSuggestion(suggestion: SearchSuggestion, onResolved: (LatLng) -> Unit) {
        // Fallback path: coordinates already in hand (Geocoder row), so route immediately.
        suggestion.latLng?.let { onResolved(it); return }
        val placeId = suggestion.placeId ?: return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val latLng = fetchPlaceLatLng(placeId)
            if (latLng != null) {
                onResolved(latLng)
            } else {
                _uiState.update {
                    it.copy(route = it.route.copy(errorMessage = "Couldn't open that place — try another."))
                }
            }
        }
    }

    /** Cancel any in-flight type-ahead and clear the suggestion dropdown. */
    private fun clearSuggestions() {
        suggestJob?.cancel()
        _uiState.update { it.copy(searchSuggestions = emptyList()) }
    }

    fun searchDestination(query: String) {
        if (query.isBlank()) return
        searchJob?.cancel()
        suggestJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(searchSuggestions = emptyList()) }
            _uiState.update {
                it.copy(route = it.route.copy(isLoading = true, errorMessage = null))
            }
            // Resolve the query to a destination (label + coordinates) via Places when available,
            // else the Geocoder. Either way it flows into the exact same requestRoute path.
            val resolved: Pair<LatLng, String>? = if (placesAvailable) {
                // Take the top-ranked autocomplete prediction, then fetch its coordinates.
                autocomplete(query).firstOrNull()?.let { top ->
                    val latLng = top.latLng ?: top.placeId?.let { fetchPlaceLatLng(it) }
                    latLng?.let { it to top.title }
                }
            } else {
                // Prefer a match inside Bengaluru; fall back to the first result only if the box
                // turns up nothing (rather than silently routing to a wrong-city namesake).
                val candidates = geocode(query, MAX_SUGGESTIONS * 3)
                val match = candidates.firstOrNull { it.isWithinBengaluru() } ?: candidates.firstOrNull()
                match?.let { LatLng(it.latitude, it.longitude) to it.toSearchSuggestion().title }
            }
            if (resolved == null) {
                _uiState.update {
                    it.copy(
                        route = it.route.copy(
                            isLoading = false,
                            errorMessage = "Couldn't find \"$query\" — try a nearby landmark.",
                        ),
                    )
                }
            } else {
                requestRoute(resolved.first, resolved.second)
            }
        }
    }

    /**
     * Geocode [query] biased to Bengaluru. Local area names ("HSR", "Koramangala") are
     * ambiguous worldwide, so we append the city/state/country unless the query already
     * names them — this is what stops "HSR" resolving to some far-off namesake. The
     * lat/lng box is passed too, but Android treats it only as a hint, so callers still
     * hard-filter with [isWithinBengaluru]. Runs off the main thread.
     */
    private suspend fun geocode(query: String, max: Int): List<android.location.Address> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val biased = if (BLR_CITY_TOKENS.any { q.contains(it, ignoreCase = true) }) {
            q
        } else {
            "$q, Bengaluru, Karnataka, India"
        }
        return withContext(Dispatchers.IO) {
            runCatching {
                @Suppress("DEPRECATION") // sync Geocoder is fine off the main thread
                Geocoder(getApplication<Application>()).getFromLocationName(
                    biased, max,
                    BLR_SOUTH_LAT, BLR_WEST_LNG, BLR_NORTH_LAT, BLR_EAST_LNG,
                ).orEmpty()
            }.getOrDefault(emptyList())
        }
    }

    /** True when this geocoded result falls inside the greater-Bengaluru bounding box. */
    private fun android.location.Address.isWithinBengaluru(): Boolean =
        latitude in BLR_SOUTH_LAT..BLR_NORTH_LAT && longitude in BLR_WEST_LNG..BLR_EAST_LNG

    /**
     * Turn a geocoded [Address] into a Google-Maps-style suggestion: a short primary name
     * (the locality/road, e.g. "HSR Layout") on top, and the full address as the greyed
     * subtitle. Falls back gracefully when the platform omits the structured fields.
     */
    private fun android.location.Address.toSearchSuggestion(): SearchSuggestion {
        val fullAddress = getAddressLine(0)
        val parts = fullAddress?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()
        val primary = subLocality
            ?: thoroughfare
            ?: featureName?.takeIf { name -> name.any(Char::isLetter) } // skip bare house numbers
            ?: locality
            ?: parts.firstOrNull()
            ?: "Unnamed place"
        // Subtitle = the rest of the address after the primary name (Maps' grey line).
        val subtitle = parts.filterNot { it.equals(primary, ignoreCase = true) }
            .joinToString(", ")
            .ifBlank { fullAddress }
            ?.takeIf { it != primary }
        return SearchSuggestion(
            title = primary,
            subtitle = subtitle,
            latLng = LatLng(latitude, longitude),
        )
    }

    /** Select which candidate route is drawn on the map (from the comparison card). */
    fun selectRoute(route: RouteOption) {
        _uiState.update { it.copy(route = it.route.copy(selectedRouteId = route.id)) }
    }

    /**
     * Enter navigation mode: keep the selected route drawn, collapse the planning UI into the
     * follow-me nav bar, and let the map camera track the live GPS driver marker. The existing
     * proximity voice-warnings keep firing along the way. No-op without a selected route.
     */
    fun startNavigation() {
        val selected = _uiState.value.route.selectedRoute ?: return
        clearSuggestions()
        if (_uiState.value.demoMode) {
            // Demo: replay the chosen route as a scripted drive instead of following GPS.
            startSimulation(selected)
        } else {
            _uiState.update { it.copy(route = it.route.copy(navigating = true)) }
        }
    }

    /** Leave navigation mode and return to the search screen. */
    fun endNavigation() = clearRoute()

    /**
     * Clear the current destination + routes (removes the polylines and the card) and exit
     * demo mode if active. Stops any scripted drive. The UI restarts real GPS after this.
     */
    fun clearRoute() {
        routeJob?.cancel()
        demoJob?.cancel()
        demoJob = null
        lastDemoFix = null
        _uiState.update {
            it.copy(route = RouteUiState(), demoMode = false, demoStatus = null, activeAlert = null)
        }
    }

    // --- Report a hazard: dialog → POST /hazards (or offline outbox) ----------

    /** Show the "Report a hazard" dialog. */
    fun showReportDialog() {
        _uiState.update { it.copy(report = it.report.copy(dialogVisible = true, resultMessage = null)) }
    }

    /** Dismiss the report dialog (no submit). */
    fun dismissReportDialog() {
        if (_uiState.value.report.isSubmitting) return
        _uiState.update { it.copy(report = it.report.copy(dialogVisible = false)) }
    }

    fun clearReportMessage() {
        _uiState.update { it.copy(report = it.report.copy(resultMessage = null)) }
    }

    /**
     * Submit a hazard [type] (+ optional [note]) at the driver's current location via
     * `POST /api/v1/hazards`, then refresh the hazard markers for the current viewport so
     * the new report appears. Requires a location fix.
     *
     * Offline, the repository parks the report in the Room outbox (keyed by the device
     * [clientId] for backend dedupe); it syncs automatically on reconnect / app resume.
     */
    fun reportHazard(type: HazardType, note: String) {
        val location = _uiState.value.driverLocation
        if (location == null) {
            _uiState.update {
                it.copy(
                    report = it.report.copy(
                        dialogVisible = false,
                        resultMessage = "Need your location to report a hazard.",
                    ),
                )
            }
            return
        }

        reportJob?.cancel()
        _uiState.update { it.copy(report = it.report.copy(isSubmitting = true)) }
        reportJob = viewModelScope.launch {
            try {
                val outcome = repository.reportHazard(
                    location = location,
                    type = type,
                    description = note,
                    reportedAt = nowIso(),
                    clientId = clientId,
                )
                _uiState.update {
                    it.copy(
                        report = ReportUiState(
                            dialogVisible = false,
                            isSubmitting = false,
                            resultMessage = when (outcome) {
                                is RiskRepository.ReportOutcome.Submitted -> "${type.label} reported. Thanks!"
                                RiskRepository.ReportOutcome.Queued ->
                                    "Offline — report saved. Will sync when online."
                            },
                        ),
                    )
                }
                if (outcome is RiskRepository.ReportOutcome.Submitted) {
                    // Refresh markers so the new hazard shows up for this client too.
                    lastBounds?.let { loadViewport(it) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        report = it.report.copy(
                            isSubmitting = false,
                            dialogVisible = false,
                            // Never surface raw exception text to the driver.
                            resultMessage = "Couldn't send the report. Try again.",
                        ),
                    )
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        voice.shutdown()
        gemma.close()
    }

    /** Current instant as an ISO-8601 string for `reportedAt` (minSdk 26 has java.time). */
    private fun nowIso(): String = java.time.OffsetDateTime.now().toString()

    companion object {
        /** Warn when within this many metres of a medium/high-risk cell centre. */
        private const val PROXIMITY_METERS = 350.0

        /** Geocoder bias box roughly covering greater Bengaluru (search stays local). */
        private const val BLR_SOUTH_LAT = 12.75
        private const val BLR_WEST_LNG = 77.40
        private const val BLR_NORTH_LAT = 13.15
        private const val BLR_EAST_LNG = 77.85

        /** If the query already names the city/state we don't re-append the region context. */
        private val BLR_CITY_TOKENS = listOf("bengaluru", "bangalore", "karnataka")

        /** Ignore GPS jitter below this (metres) when deriving the nav arrow's heading. */
        private const val MIN_BEARING_MOVE_METERS = 4.0

        /** Type-ahead pacing: wait for a typing pause, cap the dropdown size. */
        private const val SUGGEST_DEBOUNCE_MS = 350L
        private const val MAX_SUGGESTIONS = 5

        /**
         * While the demo camera follows the arrow it re-idles every second; without a
         * throttle that reloads the viewport (heatmap + hazards) at 2 requests/second.
         */
        private const val DEMO_VIEWPORT_THROTTLE_MS = 5_000L
    }
}
