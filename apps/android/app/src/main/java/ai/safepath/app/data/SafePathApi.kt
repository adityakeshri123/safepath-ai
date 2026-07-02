package ai.safepath.app.data

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Typed Retrofit client for the SafePath backend `/api/v1`.
 *
 * IMPORTANT: the app talks ONLY to Spring (`/api/v1`), never to the Python ai-service.
 * Endpoints and query shapes match .claude/docs/04-api-spec.md.
 *
 * Phase 1 (tasks 13–14) needs the two read endpoints below. Write endpoints
 * (report a hazard, vote) and routing arrive in Phase 3.
 */
interface SafePathApi {

    /**
     * `GET /api/v1/risk/heatmap?bbox={minLng},{minLat},{maxLng},{maxLat}&time={iso}`
     *
     * Returns the risk grid (H3 cells) for the current map viewport.
     *
     * @param bbox comma-joined `minLng,minLat,maxLng,maxLat` (see [ai.safepath.app.data.bboxParam]).
     * @param time optional ISO-8601 instant; omit to let the backend use "now".
     */
    @GET("risk/heatmap")
    suspend fun getHeatmap(
        @Query("bbox") bbox: String,
        @Query("time") time: String? = null,
    ): HeatmapResponse

    /**
     * `GET /api/v1/hazards?bbox={minLng},{minLat},{maxLng},{maxLat}&since={iso}`
     *
     * Active community hazards in the viewport.
     *
     * @param bbox comma-joined `minLng,minLat,maxLng,maxLat`.
     * @param since optional ISO-8601 instant to fetch only hazards updated since then.
     */
    @GET("hazards")
    suspend fun getHazards(
        @Query("bbox") bbox: String,
        @Query("since") since: String? = null,
    ): HazardsResponse

    /**
     * `POST /api/v1/risk/score`
     *
     * Scores one or more points given live context and returns `riskScore` +
     * `riskLevel` + the ordered top-N `factors` (fixed vocabulary). The app feeds those
     * factors to on-device Gemma to EXPLAIN the risk — the numeric score always comes
     * from the backend (Gemma never predicts).
     */
    @POST("risk/score")
    suspend fun score(@Body request: ScoreRequest): ScoreResponse

    /**
     * `POST /api/v1/route/safe`
     *
     * Returns candidate routes (fastest + safest) with per-route ETA, distance and
     * cumulative risk, plus a recommended flag. The backend gets alternatives from Google
     * Directions and scores each polyline — the app does NO routing/scoring, it just draws
     * the returned polylines and shows the comparison.
     */
    @POST("route/safe")
    suspend fun safeRoute(@Body request: SafeRouteRequest): SafeRouteResponse

    /**
     * `POST /api/v1/hazards`
     *
     * Submit a community hazard report at the given location. The backend validates it and
     * merges active hazards into nearby risk (Phase 1). Responds `201` with the created
     * hazard `{ id, status }`.
     */
    @POST("hazards")
    suspend fun postHazard(@Body request: ReportHazardRequest): ReportHazardResponse

    /**
     * `POST /api/v1/hazards/{id}/vote`
     *
     * Upvote / confirm an existing hazard (crowd validation). Returns the updated hazard.
     */
    @POST("hazards/{id}/vote")
    suspend fun voteHazard(@Path("id") id: String): Hazard

    // Offline behaviour (Room cache + report outbox) lives in RiskRepository — this
    // interface stays a pure mirror of the wire contract.
}

/**
 * Build the `bbox` query value in the contract's order: `minLng,minLat,maxLng,maxLat`.
 * Centralised so callers can't accidentally swap lat/lng order.
 */
fun bboxParam(minLng: Double, minLat: Double, maxLng: Double, maxLat: Double): String =
    "$minLng,$minLat,$maxLng,$maxLat"
