package ai.safepath.app.data

import com.google.gson.annotations.SerializedName

/**
 * Wire models for the SafePath backend `/api/v1` contract (see .claude/docs/04-api-spec.md).
 *
 * These are DTOs — plain shapes of what the API returns. The app does NO scoring or
 * business logic; it only renders what the backend sends. `riskLevel` uses the shared
 * enum vocabulary (low | medium | high).
 */

/** Shared risk-level vocabulary. Kept as an enum so the UI maps colour/label safely. */
enum class RiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    UNKNOWN;

    companion object {
        /** Tolerant parse of the wire string (`"low" | "medium" | "high"`). */
        fun fromWire(raw: String?): RiskLevel = when (raw?.trim()?.lowercase()) {
            "low" -> LOW
            "medium" -> MEDIUM
            "high" -> HIGH
            else -> UNKNOWN
        }
    }
}

// --- POST /api/v1/risk/score -------------------------------------------------

/**
 * Request body for `POST /api/v1/risk/score`. Scores one or more points given live
 * [context]. The app sends a single point (the tapped cell / the driver's position) so
 * Gemma has a fresh `riskScore` + factor codes to EXPLAIN. The app never scores itself.
 */
data class ScoreRequest(
    @SerializedName("points") val points: List<ScorePoint>,
    @SerializedName("context") val context: ScoreContext? = null,
)

/** One point to score. `id` is optional/opaque; the backend echoes it back in the result. */
data class ScorePoint(
    @SerializedName("id") val id: String? = null,
    @SerializedName("lat") val lat: Double,
    @SerializedName("lng") val lng: Double,
)

/**
 * Live context for scoring. All fields optional — the backend fills `weather` from a
 * weather API and uses "now" when `timestamp` is absent (per doc 04).
 */
data class ScoreContext(
    @SerializedName("timestamp") val timestamp: String? = null,
    @SerializedName("weather") val weather: String? = null,
    @SerializedName("trafficDensity") val trafficDensity: String? = null,
)

/** Response of `POST /api/v1/risk/score`. */
data class ScoreResponse(
    @SerializedName("results") val results: List<ScoreResult> = emptyList(),
)

/**
 * Score for one point.
 *
 * @param riskScore 0–10 continuous score from the model (display only).
 * @param riskLevelRaw wire string; use [riskLevel] for the parsed enum.
 * @param factors ordered top-N factor codes (fixed vocabulary) — fed to on-device Gemma.
 * @param factorDetail optional richer factor info (code + weight + human label).
 */
data class ScoreResult(
    @SerializedName("id") val id: String? = null,
    @SerializedName("riskScore") val riskScore: Double = 0.0,
    @SerializedName("riskLevel") val riskLevelRaw: String? = null,
    @SerializedName("factors") val factors: List<String> = emptyList(),
    @SerializedName("factorDetail") val factorDetail: List<FactorDetail> = emptyList(),
) {
    val riskLevel: RiskLevel get() = RiskLevel.fromWire(riskLevelRaw)

    /**
     * Human-readable factor labels for Gemma/UI. Prefers [factorDetail] labels when the
     * backend supplies them, else maps the raw [factors] codes via [factorLabel].
     */
    fun factorLabels(): List<String> =
        if (factorDetail.isNotEmpty()) factorDetail.map { it.label ?: factorLabel(it.code) }
        else factors.map(::factorLabel)
}

/** One SHAP factor: a fixed-vocabulary [code], its [weight], and a display [label]. */
data class FactorDetail(
    @SerializedName("code") val code: String,
    @SerializedName("weight") val weight: Double = 0.0,
    @SerializedName("label") val label: String? = null,
)

/**
 * Maps a fixed-vocabulary factor code (doc 04 "Shared enums") to a driver-friendly label.
 * Falls back to a humanised version of the code for any future/unknown code, so the app
 * (and Gemma's prompt) never shows a raw snake_case token.
 */
fun factorLabel(code: String?): String = when (code?.trim()?.lowercase()) {
    "poor_lighting" -> "Poor lighting"
    "heavy_truck_traffic" -> "Heavy truck traffic"
    "sharp_curve" -> "Sharp curve"
    "junction" -> "Busy junction"
    "high_speed_zone" -> "High-speed zone"
    "rain" -> "Rain"
    "low_visibility" -> "Low visibility"
    "high_traffic" -> "Heavy traffic"
    "accident_blackspot" -> "Accident black spot"
    "narrow_road" -> "Narrow road"
    "active_hazard" -> "Active hazard nearby"
    null, "" -> "Unknown factor"
    else -> code.trim().replace('_', ' ').replaceFirstChar { it.uppercase() }
}

// --- GET /api/v1/risk/heatmap ------------------------------------------------

/**
 * Response of `GET /api/v1/risk/heatmap?bbox=...&time=...`.
 *
 * `ttlSeconds` tells the app how long to trust a cached tile offline — honoured by the
 * Phase 5 Room cache (see `data/local/HeatmapCellDao.kt`), anchored at `generatedAt`.
 */
data class HeatmapResponse(
    @SerializedName("cells") val cells: List<HeatmapCell> = emptyList(),
    @SerializedName("generatedAt") val generatedAt: String? = null,
    @SerializedName("ttlSeconds") val ttlSeconds: Long? = null,
)

/**
 * One H3 grid cell of the heatmap.
 *
 * @param h3 H3 cell index (string form, e.g. "8c2a100d2..."). Decoded to a lat/lng
 *   centre on-device via the Uber H3 lib to position the overlay circle.
 * @param riskScore 0–10 continuous score from the model (rendered as an info label only).
 * @param riskLevelRaw the wire string; use [riskLevel] for the parsed enum.
 * @param factors ordered top-N factor codes (same fixed vocabulary as `/risk/score`).
 *   OPTIONAL — may be empty/absent. Cached in Room so on-device Gemma can EXPLAIN a cell
 *   OFFLINE (when `/risk/score` is unreachable) with the real reasons, not a bare level.
 */
data class HeatmapCell(
    @SerializedName("h3") val h3: String,
    @SerializedName("riskScore") val riskScore: Double = 0.0,
    @SerializedName("riskLevel") val riskLevelRaw: String? = null,
    // Nullable on the wire: Gson bypasses this Kotlin default, so a backend response that
    // omits `factors` (e.g. a pre-Route-A build) deserializes to null, not emptyList().
    // Consumers use `orEmpty()` to stay null-safe.
    @SerializedName("factors") val factors: List<String>? = emptyList(),
) {
    val riskLevel: RiskLevel get() = RiskLevel.fromWire(riskLevelRaw)

    /**
     * Human-readable factor labels for Gemma/UI — the offline mirror of
     * [ScoreResult.factorLabels]. Maps the raw [factors] codes via [factorLabel] so the
     * offline explanation path feeds Gemma the same friendly labels the live score path does.
     */
    fun factorLabels(): List<String> = factors.orEmpty().map(::factorLabel)
}

// --- POST /api/v1/route/safe -------------------------------------------------

/** Latitude/longitude pair used by the route request (contract's `{ lat, lng }` shape). */
data class LatLngDto(
    @SerializedName("lat") val lat: Double,
    @SerializedName("lng") val lng: Double,
)

/**
 * Routing preference from the shared vocabulary. The backend flags the recommended route
 * based on this; the app only forwards the driver's choice — it does NO route scoring.
 */
enum class RoutePreference(val wire: String) {
    FASTEST("fastest"),
    SAFEST("safest"),
    BALANCED("balanced"),
}

/**
 * Request body for `POST /api/v1/route/safe`. Asks the backend for candidate routes
 * (fastest + safest) with cumulative risk and a recommendation.
 *
 * @param preference wire value from [RoutePreference] (fastest | safest | balanced).
 *   Defaults to "balanced" so the backend picks the recommendation.
 */
data class SafeRouteRequest(
    @SerializedName("origin") val origin: LatLngDto,
    @SerializedName("destination") val destination: LatLngDto,
    @SerializedName("context") val context: ScoreContext? = null,
    @SerializedName("preference") val preference: String = RoutePreference.BALANCED.wire,
)

/** Response of `POST /api/v1/route/safe`: candidate routes with per-route risk. */
data class SafeRouteResponse(
    @SerializedName("routes") val routes: List<RouteOption> = emptyList(),
)

/**
 * One candidate route (e.g. "Fastest" or "Safest"). All numbers are display-only — the
 * app never recomputes ETA/distance/risk; it renders exactly what the backend returns.
 *
 * @param polyline the full route as an encoded polyline (Google's algorithm). Decoded
 *   on-device with `PolyUtil.decode` and drawn as a maps-compose `Polyline`.
 * @param riskScore 0–10 cumulative risk aggregated along the route by the backend.
 * @param riskSegments high-risk sub-segments (each its own encoded polyline) drawn red.
 * @param recommendedRaw wire `recommended` flag; use [recommended] for a null-safe read.
 */
data class RouteOption(
    @SerializedName("id") val id: String? = null,
    @SerializedName("label") val label: String? = null,
    @SerializedName("polyline") val polyline: String? = null,
    @SerializedName("etaMinutes") val etaMinutes: Double = 0.0,
    @SerializedName("distanceKm") val distanceKm: Double = 0.0,
    @SerializedName("riskScore") val riskScore: Double = 0.0,
    @SerializedName("riskLevel") val riskLevelRaw: String? = null,
    @SerializedName("riskSegments") val riskSegments: List<RiskSegment> = emptyList(),
    @SerializedName("recommended") val recommendedRaw: Boolean? = null,
) {
    val recommended: Boolean get() = recommendedRaw == true

    /** Parsed overall risk level; falls back to bucketing [riskScore] if absent. */
    val riskLevel: RiskLevel
        get() = RiskLevel.fromWire(riskLevelRaw).takeIf { it != RiskLevel.UNKNOWN }
            // Bands (0–10): LOW < 2 · MEDIUM [2,4) · HIGH ≥ 4 — matches the
            // backend + ai-service level_for so a client fallback agrees with the wire value.
            ?: when {
                riskScore >= 4.0 -> RiskLevel.HIGH
                riskScore >= 2.0 -> RiskLevel.MEDIUM
                else -> RiskLevel.LOW
            }
}

/**
 * A high-risk sub-segment of a route: its own encoded [polyline] and a [riskLevel]. The app
 * decodes and overlays these (red) on top of the base route line to highlight danger.
 */
data class RiskSegment(
    @SerializedName("polyline") val polyline: String? = null,
    @SerializedName("riskLevel") val riskLevelRaw: String? = null,
) {
    val riskLevel: RiskLevel get() = RiskLevel.fromWire(riskLevelRaw)
}

// --- GET /api/v1/hazards -----------------------------------------------------

/** Response of `GET /api/v1/hazards?bbox=...&since=...`. */
data class HazardsResponse(
    @SerializedName("hazards") val hazards: List<Hazard> = emptyList(),
)

/**
 * A community-reported hazard shown as a map marker.
 *
 * `type` uses the shared hazard-type vocabulary:
 * waterlogging | pothole | accident | construction | poor_visibility | other.
 */
data class Hazard(
    @SerializedName("id") val id: String,
    @SerializedName("lat") val lat: Double,
    @SerializedName("lng") val lng: Double,
    @SerializedName("type") val type: String? = null,
    @SerializedName("votes") val votes: Int = 0,
    @SerializedName("status") val status: String? = null,
)

// --- POST /api/v1/hazards (report) -------------------------------------------

/**
 * The fixed hazard-type vocabulary (doc 04 "Shared enums"). The report dialog offers
 * exactly these; the backend validates against the same set. `label` is display-only.
 */
enum class HazardType(val wire: String, val label: String) {
    WATERLOGGING("waterlogging", "Waterlogging"),
    POTHOLE("pothole", "Pothole"),
    ACCIDENT("accident", "Accident"),
    CONSTRUCTION("construction", "Construction"),
    POOR_VISIBILITY("poor_visibility", "Poor visibility"),
    OTHER("other", "Other"),
}

/**
 * Request body for `POST /api/v1/hazards`. The app submits a hazard at the driver's
 * current location; the backend validates and merges it into nearby risk (Phase 1).
 *
 * @param type wire value from [HazardType] (fixed vocabulary).
 * @param description optional free-text note.
 * @param reportedAt ISO-8601 instant the report was created (client clock).
 * @param clientId stable per-device id for offline-sync dedupe (contract's `clientId`).
 */
data class ReportHazardRequest(
    @SerializedName("lat") val lat: Double,
    @SerializedName("lng") val lng: Double,
    @SerializedName("type") val type: String,
    @SerializedName("description") val description: String? = null,
    @SerializedName("reportedAt") val reportedAt: String? = null,
    @SerializedName("clientId") val clientId: String? = null,
)

/** Response of `POST /api/v1/hazards`: the created hazard `{ id, status }`. */
data class ReportHazardResponse(
    @SerializedName("id") val id: String? = null,
    @SerializedName("status") val status: String? = null,
)
