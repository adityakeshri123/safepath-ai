package ai.safepath.app.ui.map

import ai.safepath.app.data.Hazard
import ai.safepath.app.data.HeatmapCell
import ai.safepath.app.data.RiskLevel
import ai.safepath.app.ui.theme.RiskAmber
import ai.safepath.app.ui.theme.RiskGreen
import ai.safepath.app.ui.theme.RiskRed
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState

/**
 * Bengaluru — centred on the Silk Board junction corridor (a real black spot),
 * matching the risk-engine demo area. Zoom ~12 shows the corridor + neighbours.
 */
private val SILK_BOARD = LatLng(12.9172, 77.6228)
private const val DEFAULT_ZOOM = 12f

/**
 * Radius (metres) of each heatmap cell circle. The backend heatmap is an H3 grid; we
 * approximate each cell with a translucent circle at its decoded centre. This is a
 * visual overlay only — sizing is a display choice, not model data.
 * TODO(Phase 1): switch to true H3 hexagon polygons (cellToBoundary) for a tighter fit.
 */
private const val CELL_RADIUS_METERS = 220.0

/**
 * Map screen (Phase 1, tasks 13–14): a Google Map centred on Bengaluru with the live
 * risk heatmap (H3 cells → coloured circles) and community hazard markers, plus a
 * labelled 🟢🟡🔴 legend.
 *
 * Renders only what the backend `/api/v1` returns; no scoring/routing happens here.
 */
@Composable
fun MapScreen(
    modifier: Modifier = Modifier,
    viewModel: MapViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(SILK_BOARD, DEFAULT_ZOOM)
    }

    // Load for the visible viewport whenever the camera settles (idle). Keyed on
    // isMoving so we fetch on first layout and after every pan/zoom, not mid-gesture.
    LaunchedEffect(cameraPositionState.isMoving) {
        if (!cameraPositionState.isMoving) {
            val bounds = cameraPositionState.projection?.visibleRegion?.latLngBounds
            if (bounds != null) {
                viewModel.loadViewport(bounds)
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = cameraPositionState,
            properties = MapProperties(),
        ) {
            // Risk heatmap: one translucent circle per H3 cell, coloured by risk level.
            uiState.heatmapCells.forEach { cell ->
                RiskCell(cell)
            }

            // Community hazards: one marker each.
            uiState.hazards.forEach { hazard ->
                HazardMarker(hazard)
            }
        }

        // Labelled legend — color is ALWAYS paired with a label (accessibility +
        // driver-safety rule); never color alone.
        RiskLegendOverlay(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
        )

        if (uiState.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
                    .size(28.dp),
            )
        }

        uiState.errorMessage?.let { message ->
            ErrorBanner(
                message = message,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp),
            )
        }
    }
}

/** Translucent circle for one heatmap cell, positioned at its decoded H3 centre. */
@Composable
private fun RiskCell(cell: HeatmapCell) {
    val center = H3Decoder.cellCenter(cell.h3) ?: return
    val color = riskColor(cell.riskLevel)
    Circle(
        center = center,
        radius = CELL_RADIUS_METERS,
        fillColor = color.copy(alpha = 0.35f),
        strokeColor = color.copy(alpha = 0.6f),
        strokeWidth = 2f,
    )
}

/** Marker for one community hazard. Title/snippet describe it in words (not color-only). */
@Composable
private fun HazardMarker(hazard: Hazard) {
    Marker(
        state = rememberUpdatedMarkerState(position = LatLng(hazard.lat, hazard.lng)),
        title = hazardTitle(hazard.type),
        snippet = "Reported hazard · ${hazard.votes} confirmations",
    )
}

/** Maps the shared riskLevel enum to the theme's risk color tokens. */
private fun riskColor(level: RiskLevel): Color = when (level) {
    RiskLevel.LOW -> RiskGreen
    RiskLevel.MEDIUM -> RiskAmber
    RiskLevel.HIGH -> RiskRed
    RiskLevel.UNKNOWN -> RiskAmber // treat unknown conservatively as caution
}

/** Human-readable label for a hazard type from the shared hazard-type vocabulary. */
private fun hazardTitle(type: String?): String = when (type?.trim()?.lowercase()) {
    "waterlogging" -> "Waterlogging"
    "pothole" -> "Pothole"
    "accident" -> "Accident"
    "construction" -> "Construction"
    "poor_visibility" -> "Poor visibility"
    else -> "Hazard"
}

@Composable
private fun RiskLegendOverlay(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                shape = RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "Road risk",
            style = MaterialTheme.typography.labelLarge,
        )
        LegendItem(color = RiskGreen, label = "Low")
        LegendItem(color = RiskAmber, label = "Medium")
        LegendItem(color = RiskRed, label = "High")
    }
}

@Composable
private fun LegendItem(color: Color, label: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(
            modifier = Modifier
                .size(14.dp)
                .background(color = color, shape = CircleShape),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ErrorBanner(message: String, modifier: Modifier = Modifier) {
    Text(
        text = message,
        color = MaterialTheme.colorScheme.onErrorContainer,
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(8.dp),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

// TODO(Phase 2): a voice-first "Ask AI / Why?" affordance — feed the backend's riskScore
//   + factor codes to on-device Gemma 3 1B for a spoken explanation (Gemma explains,
//   never predicts). Add a proximity trigger so the warning speaks BEFORE the high-risk
//   segment. Add location permission handling + the driver's-position marker.
// TODO(Phase 3): "Report a hazard" FAB (POST /api/v1/hazards, offline-queued) and the
//   safer-route flow (POST /api/v1/route/safe) drawing route polylines coloured by risk.
