package ai.safepath.app.ui.map

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ai.safepath.app.ai.GemmaExplainer
import ai.safepath.app.data.Hazard
import ai.safepath.app.data.HeatmapCell
import ai.safepath.app.data.RiskLevel
import ai.safepath.app.data.RiskRepository
import ai.safepath.app.data.ScoreResult
import ai.safepath.app.location.LocationProvider
import ai.safepath.app.voice.VoiceController
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.SphericalUtil
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Immutable UI state for the map screen. The composable renders exactly this — no
 * business logic in the view.
 */
data class MapUiState(
    val heatmapCells: List<HeatmapCell> = emptyList(),
    val hazards: List<Hazard> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    /** Live driver position for the marker + proximity trigger; null until first fix. */
    val driverLocation: LatLng? = null,
    /** The "⚠ Why?" bottom sheet — null when hidden. */
    val explanation: ExplanationUiState? = null,
    /** True while the mic is actively listening for an "Ask AI" question. */
    val isListening: Boolean = false,
    /** Transient one-line voice/mic status (e.g. errors) shown near the mic button. */
    val voiceStatus: String? = null,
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
 * The app performs no scoring/routing/validation — the backend owns those; Gemma only
 * EXPLAINS the backend's score + factors.
 */
class MapViewModel @JvmOverloads constructor(
    application: Application,
    private val repository: RiskRepository = RiskRepository(),
    private val gemma: GemmaExplainer = GemmaExplainer(application.applicationContext),
    private val voice: VoiceController = VoiceController(application.applicationContext),
    private val locationProvider: LocationProvider = LocationProvider(application.applicationContext),
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(MapUiState())
    val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

    // Track the in-flight viewport load so rapid camera changes cancel the stale request.
    private var loadJob: Job? = null
    private var locationJob: Job? = null
    private var scoreJob: Job? = null

    // Cells we've already warned about, so the proximity trigger fires once per zone.
    private val warnedCells = mutableSetOf<String>()

    /**
     * Fetch the heatmap + hazards for the currently visible [bounds]. Safe to call on
     * every camera-idle: it cancels any previous in-flight load first.
     */
    fun loadViewport(bounds: LatLngBounds, time: String? = null) {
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
                val hazards = repository.getHazards(
                    minLng = sw.longitude,
                    minLat = sw.latitude,
                    maxLng = ne.longitude,
                    maxLat = ne.latitude,
                )
                _uiState.update {
                    it.copy(
                        heatmapCells = heatmap.cells,
                        hazards = hazards.hazards,
                        isLoading = false,
                        errorMessage = null,
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // don't swallow cancellation from a superseded viewport load
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.message ?: "Failed to load risk data. Is the backend running?",
                    )
                }
            }
        }
    }

    // --- Location + proximity trigger ---------------------------------------

    /**
     * Begin observing the driver's location (call after location permission is granted).
     * Updates the marker and drives the proximity trigger. Idempotent — a second call
     * replaces the previous subscription.
     */
    fun startLocationUpdates() {
        if (locationJob?.isActive == true) return
        locationJob = viewModelScope.launch {
            locationProvider.locationUpdates().collect { latLng ->
                _uiState.update { it.copy(driverLocation = latLng) }
                checkProximity(latLng)
            }
        }
    }

    fun stopLocationUpdates() {
        locationJob?.cancel()
        locationJob = null
    }

    /**
     * Proximity trigger: if the driver is within [PROXIMITY_METERS] of a HIGH-risk cell
     * they haven't been warned about yet, score that cell, speak a warning, and remember
     * it so we warn once per zone. Only the nearest un-warned high-risk cell fires.
     */
    private fun checkProximity(driver: LatLng) {
        val nearest = _uiState.value.heatmapCells
            .asSequence()
            .filter { it.riskLevel == RiskLevel.HIGH && it.h3 !in warnedCells }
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
        // Fetch fresh factors from the backend, then speak Gemma's warning (no UI sheet —
        // the driver shouldn't look at the screen; this is the hands-free "wow").
        viewModelScope.launch {
            val result = runCatching {
                repository.score(lat = center.latitude, lng = center.longitude, id = nearest.h3)
            }.getOrNull()

            val level = result?.riskLevel ?: nearest.riskLevel
            val factors = result?.factorLabels() ?: emptyList()
            val score = result?.riskScore ?: nearest.riskScore
            val explanation = gemma.explain(score, level, factors)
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
            val result = runCatching {
                repository.score(lat = point.latitude, lng = point.longitude, id = cellHint?.h3)
            }.getOrNull()

            if (result == null) {
                // Backend unreachable — still explain from the cell hint via Gemma/template.
                val level = cellHint?.riskLevel ?: RiskLevel.UNKNOWN
                val explanation = gemma.explain(cellHint?.riskScore ?: 0.0, level, emptyList())
                publishExplanation(level, cellHint?.riskScore ?: 0.0, emptyList(), explanation)
                return@launch
            }

            val factors = result.factorLabels()
            val explanation = gemma.explain(result.riskScore, result.riskLevel, factors)
            publishExplanation(result.riskLevel, result.riskScore, factors, explanation)
        }
    }

    private fun publishExplanation(
        level: RiskLevel,
        score: Double,
        factors: List<String>,
        explanation: GemmaExplainer.Explanation,
    ) {
        _uiState.update {
            it.copy(
                explanation = ExplanationUiState(
                    title = "Why is this risky?",
                    riskLevel = level,
                    riskScore = score,
                    factors = factors,
                    explanationText = explanation.text,
                    isGenerating = false,
                    fromModel = explanation.source == GemmaExplainer.Source.GEMMA,
                ),
            )
        }
        voice.speak(explanation.text)
    }

    /** Dismiss the explanation bottom sheet and stop any active speech. */
    fun dismissExplanation() {
        voice.stopSpeaking()
        _uiState.update { it.copy(explanation = null) }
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

    override fun onCleared() {
        super.onCleared()
        voice.shutdown()
        gemma.close()
    }

    companion object {
        /** Warn when within this many metres of a high-risk cell centre. */
        private const val PROXIMITY_METERS = 350.0
    }
}
