package ai.safepath.app.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ai.safepath.app.data.Hazard
import ai.safepath.app.data.HeatmapCell
import ai.safepath.app.data.RiskRepository
import com.google.android.gms.maps.model.LatLngBounds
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
)

/**
 * MVVM ViewModel backing [MapScreen]. Holds the heatmap cells + hazards as a [StateFlow]
 * and loads them for the current map viewport via coroutines.
 *
 * The app renders only what the backend returns; it performs no scoring, routing, or
 * hazard validation (all server-side per the architecture docs).
 */
class MapViewModel(
    private val repository: RiskRepository = RiskRepository(),
) : ViewModel() {

    private val _uiState = MutableStateFlow(MapUiState())
    val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

    // Track the in-flight load so rapid viewport changes cancel the stale request.
    private var loadJob: Job? = null

    /**
     * Fetch the heatmap + hazards for the currently visible [bounds]. Safe to call on
     * every camera-idle: it cancels any previous in-flight load first.
     *
     * @param time optional ISO-8601 instant to score for; `null` => backend uses "now".
     */
    fun loadViewport(bounds: LatLngBounds, time: String? = null) {
        val sw = bounds.southwest
        val ne = bounds.northeast

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                // Both reads hit the same viewport; run sequentially for simplicity —
                // payloads are small and this keeps error handling straightforward.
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
                        // Keep the last-good overlay on screen; just surface the error.
                        errorMessage = e.message ?: "Failed to load risk data. Is the backend running?",
                    )
                }
            }
        }
    }
}
