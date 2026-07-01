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
 * `ttlSeconds` tells the app how long to trust a cached tile offline
 * (TODO(Phase 1): honour this once the Room cache lands).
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
 */
data class HeatmapCell(
    @SerializedName("h3") val h3: String,
    @SerializedName("riskScore") val riskScore: Double = 0.0,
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
