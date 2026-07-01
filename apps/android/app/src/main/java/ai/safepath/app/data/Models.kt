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
