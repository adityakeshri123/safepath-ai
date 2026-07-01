package ai.safepath.app.data

import com.google.android.gms.maps.model.LatLng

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

    /**
     * Score a single point via `POST /api/v1/risk/score`. Returns the first [ScoreResult]
     * (the app scores one point at a time — the tapped cell or the driver's position) so
     * the UI has a `riskScore` + factor codes for Gemma to EXPLAIN.
     *
     * @param context optional live context (timestamp/weather/traffic); the backend fills
     *   gaps. Returns `null` if the backend returns no results.
     */
    suspend fun score(
        lat: Double,
        lng: Double,
        context: ScoreContext? = null,
        id: String? = null,
    ): ScoreResult? = api.score(
        ScoreRequest(
            points = listOf(ScorePoint(id = id, lat = lat, lng = lng)),
            context = context,
        ),
    ).results.firstOrNull()

    /**
     * Ask the backend for candidate routes between [origin] and [destination] via
     * `POST /api/v1/route/safe`. The backend returns fastest + safest with per-route risk
     * and a recommendation; the app only forwards the driver's [preference] and renders the
     * result — it does NO route scoring.
     *
     * @param context optional live context (timestamp/weather); the backend fills gaps.
     */
    suspend fun safeRoute(
        origin: LatLng,
        destination: LatLng,
        preference: RoutePreference = RoutePreference.BALANCED,
        context: ScoreContext? = null,
    ): SafeRouteResponse = api.safeRoute(
        SafeRouteRequest(
            origin = LatLngDto(origin.latitude, origin.longitude),
            destination = LatLngDto(destination.latitude, destination.longitude),
            context = context,
            preference = preference.wire,
        ),
    )

    /**
     * Report a community hazard at [location] via `POST /api/v1/hazards`. The backend
     * validates the report and merges active hazards into nearby risk. Returns the created
     * hazard's id + status so the ViewModel can refresh the map markers.
     *
     * TODO(Phase 3): when offline, enqueue this in a Room outbox keyed by [clientId] and
     *   flush it on reconnect (contract's `clientId` exists for dedupe). Online-only for now.
     */
    suspend fun reportHazard(
        location: LatLng,
        type: HazardType,
        description: String? = null,
        reportedAt: String? = null,
        clientId: String? = null,
    ): ReportHazardResponse = api.postHazard(
        ReportHazardRequest(
            lat = location.latitude,
            lng = location.longitude,
            type = type.wire,
            description = description?.trim()?.takeIf { it.isNotEmpty() },
            reportedAt = reportedAt,
            clientId = clientId,
        ),
    )
}
