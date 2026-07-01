package ai.safepath.app.data

/**
 * Thin repository over [SafePathApi]. Gives the ViewModel a single seam to mock in tests
 * and a home for offline caching later.
 *
 * No business logic lives here — it forwards the viewport to the backend and returns the
 * DTOs. The backend owns scoring, hazard validation, and routing.
 *
 * TODO(Phase 1): back this with a Room cache (respect heatmap `ttlSeconds`) so the last
 *   viewport renders offline, and queue offline hazard reports for later sync.
 */
class RiskRepository(
    private val api: SafePathApi = RetrofitClient.api,
) {

    /** Heatmap cells for the given viewport. `time = null` => backend uses "now". */
    suspend fun getHeatmap(
        minLng: Double,
        minLat: Double,
        maxLng: Double,
        maxLat: Double,
        time: String? = null,
    ): HeatmapResponse = api.getHeatmap(
        bbox = bboxParam(minLng, minLat, maxLng, maxLat),
        time = time,
    )

    /** Active community hazards for the given viewport. */
    suspend fun getHazards(
        minLng: Double,
        minLat: Double,
        maxLng: Double,
        maxLat: Double,
        since: String? = null,
    ): HazardsResponse = api.getHazards(
        bbox = bboxParam(minLng, minLat, maxLng, maxLat),
        since = since,
    )
}
