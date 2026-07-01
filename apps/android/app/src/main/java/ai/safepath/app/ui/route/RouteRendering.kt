package ai.safepath.app.ui.route

import ai.safepath.app.data.RiskLevel
import ai.safepath.app.data.RouteOption
import ai.safepath.app.data.RiskSegment
import ai.safepath.app.ui.theme.RiskAmber
import ai.safepath.app.ui.theme.RiskGreen
import ai.safepath.app.ui.theme.RiskRed
import android.util.Log
import androidx.compose.ui.graphics.Color
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.PolyUtil

/**
 * Pure helpers for turning backend route DTOs into drawable geometry + colours.
 *
 * The app does NO routing/scoring — it only decodes the encoded polylines the backend
 * returns (`PolyUtil.decode`, from the already-present android-maps-utils) and maps the
 * shared `riskLevel` enum to the same 🟢🟡🔴 tokens used everywhere else. Colour is always
 * paired with a text label in the UI (accessibility / driver-safety rule).
 */
object RouteRendering {

    private const val TAG = "RouteRendering"

    /** Base-line width (px) for the whole selected route. */
    const val ROUTE_WIDTH = 14f

    /** Width (px) for the red high-risk sub-segments drawn on top of the base line. */
    const val RISK_SEGMENT_WIDTH = 18f

    /**
     * Decode an encoded polyline to a point list. Returns empty (never throws) for a
     * null/blank/corrupt string so a bad segment just isn't drawn.
     */
    fun decode(encoded: String?): List<LatLng> {
        if (encoded.isNullOrBlank()) return emptyList()
        return runCatching { PolyUtil.decode(encoded) }
            .onFailure { Log.w(TAG, "Could not decode polyline", it) }
            .getOrDefault(emptyList())
    }

    /** Decoded points for the whole route. */
    fun routePoints(route: RouteOption): List<LatLng> = decode(route.polyline)

    /** Decoded points for one high-risk sub-segment. */
    fun segmentPoints(segment: RiskSegment): List<LatLng> = decode(segment.polyline)

    /** Shared risk-level → theme colour mapping (identical to the map's cell colours). */
    fun riskColor(level: RiskLevel): Color = when (level) {
        RiskLevel.LOW -> RiskGreen
        RiskLevel.MEDIUM -> RiskAmber
        RiskLevel.HIGH -> RiskRed
        RiskLevel.UNKNOWN -> RiskAmber // treat unknown conservatively as caution
    }
}
