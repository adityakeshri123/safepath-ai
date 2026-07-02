@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ai.safepath.app.ui.map

import ai.safepath.app.BuildConfig
import ai.safepath.app.data.Hazard
import ai.safepath.app.data.HeatmapCell
import ai.safepath.app.data.RiskLevel
import ai.safepath.app.data.RouteOption
import ai.safepath.app.ui.route.ReportHazardDialog
import ai.safepath.app.ui.route.RouteComparisonCard
import ai.safepath.app.ui.route.RouteRendering
import ai.safepath.app.ui.theme.RiskAmber
import ai.safepath.app.ui.theme.RiskGreen
import ai.safepath.app.ui.theme.RiskRed
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberMarkerState

/**
 * Bengaluru — centred on the Silk Board junction corridor (a real black spot),
 * matching the risk-engine demo area. Zoom ~12 shows the corridor + neighbours.
 */
private val SILK_BOARD = LatLng(12.9172, 77.6228)
private const val DEFAULT_ZOOM = 12f

/**
 * Radius (metres) of each heatmap cell circle. The backend heatmap is an H3 grid; we
 * approximate each cell with a translucent circle at its decoded centre. Visual only.
 * TODO(Phase 1): switch to true H3 hexagon polygons (cellToBoundary) for a tighter fit.
 */
private const val CELL_RADIUS_METERS = 220.0

private val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

/**
 * Map screen: a Google Map centred on Bengaluru with the live 🟢🟡🔴 risk heatmap
 * (H3 cells → coloured circles), community hazard markers, a labelled legend, and the
 * Phase 2 AI experience:
 *
 *  - a **⚠ Why?** button and tap-a-cell → backend `/risk/score` → on-device Gemma
 *    explanation shown in a bottom sheet AND spoken,
 *  - a **mic** button for hands-free "Ask AI",
 *  - a **driver-position marker** + **proximity trigger** that speaks a warning before a
 *    high-risk cell (once per zone).
 *
 * Renders only what the backend `/api/v1` returns; Gemma only explains — it never scores.
 */
@Composable
fun MapScreen(
    modifier: Modifier = Modifier,
    viewModel: MapViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(SILK_BOARD, DEFAULT_ZOOM)
    }

    // --- Location permission → start driver updates + proximity trigger ------
    val hasLocationPermission = remember {
        LOCATION_PERMISSIONS.any {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
    }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (grants.values.any { it }) viewModel.startLocationUpdates()
    }
    LaunchedEffect(Unit) {
        if (hasLocationPermission) viewModel.startLocationUpdates()
        else locationPermissionLauncher.launch(LOCATION_PERMISSIONS)
    }

    // Stop location updates when the screen goes to the background (battery + privacy).
    // On resume, also flush any hazard reports queued while offline (Phase 5).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> viewModel.stopLocationUpdates()
                Lifecycle.Event.ON_START -> {
                    if (hasLocationPermission) viewModel.startLocationUpdates()
                    viewModel.syncPendingReports()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // --- Mic permission → start "Ask AI" -------------------------------------
    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) viewModel.startAskAi()
        else viewModel.clearVoiceStatus()
    }
    fun onMicTap() {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) viewModel.startAskAi()
        else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    // Load risk data for the visible viewport whenever the camera settles.
    LaunchedEffect(cameraPositionState.isMoving) {
        if (!cameraPositionState.isMoving) {
            val bounds = cameraPositionState.projection?.visibleRegion?.latLngBounds
            if (bounds != null) viewModel.loadViewport(bounds)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = cameraPositionState,
            properties = MapProperties(isMyLocationEnabled = hasLocationPermission),
            // Long-press anywhere to set a destination → request safer routes.
            onMapLongClick = { latLng -> viewModel.requestRoute(latLng) },
        ) {
            // Risk heatmap: one translucent circle per H3 cell. Tapping a HIGH-risk cell
            // triggers the score → Gemma explanation flow.
            uiState.heatmapCells.forEach { cell ->
                RiskCell(cell, onClick = { center -> viewModel.explainPoint(center, cell) })
            }

            uiState.hazards.forEach { hazard -> HazardMarker(hazard) }

            // Selected safer route: base line + red high-risk sub-segments on top.
            uiState.route.selectedRoute?.let { route -> RouteOverlay(route) }

            // Destination marker for the requested route.
            uiState.route.destination?.let { dest ->
                Marker(
                    state = rememberMarkerState(position = dest),
                    title = "Destination",
                    snippet = "Long-press the map to change",
                )
            }

            // Driver-position marker (blue dot is also drawn by isMyLocationEnabled; this
            // adds an explicit labelled marker used by the proximity + "Why?" features).
            uiState.driverLocation?.let { loc ->
                Marker(
                    state = rememberMarkerState(position = loc),
                    title = "You",
                    snippet = "Driver position",
                )
            }
        }

        RiskLegendOverlay(
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
        )

        if (uiState.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).size(28.dp),
            )
        }

        // DEBUG-only demo drive toggle (Phase 6): one tap replays the scripted route
        // (Sony World Junction → Silk Board → beyond) instead of real GPS so the spoken
        // proximity warning fires on cue on stage; one tap stops. Never built into the
        // release UI.
        if (BuildConfig.DEBUG) {
            DemoModeChip(
                active = uiState.isDemoMode,
                onToggle = {
                    if (uiState.isDemoMode) {
                        viewModel.setDemoMode(false)
                        // Back to real GPS — the UI owns the permission check.
                        if (hasLocationPermission) viewModel.startLocationUpdates()
                    } else {
                        viewModel.setDemoMode(true)
                    }
                },
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 56.dp, end = 12.dp),
            )
        }

        // --- Offline banner + queued-report indicator (Phase 5) ------------------
        // Persistent while offline; also flags data replayed from an expired cache.
        // Short, glanceable copy — the driver only needs "offline" and "saved data".
        Column(
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val offlineText = when {
                uiState.isOffline && uiState.showingStaleCache -> "Offline — showing saved data"
                uiState.isOffline -> "Offline"
                uiState.showingStaleCache -> "Showing saved data"
                else -> null
            }
            offlineText?.let { OfflineBanner(text = it) }

            if (uiState.pendingReportCount > 0) {
                val count = uiState.pendingReportCount
                StatusBanner(
                    message = if (count == 1) "1 report queued — will sync when online"
                    else "$count reports queued — will sync when online",
                )
            }
        }

        // --- Action buttons: report hazard + "⚠ Why?" (score position) + mic ("Ask AI") ---
        Column(
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FloatingActionButton(onClick = { onMicTap() }) {
                Icon(
                    imageVector = Icons.Filled.Mic,
                    contentDescription = "Ask AI — voice question (needs mic permission)",
                )
            }
            // Report a community hazard at the current location.
            FloatingActionButton(onClick = { viewModel.showReportDialog() }) {
                Icon(
                    imageVector = Icons.Filled.ReportProblem,
                    contentDescription = "Report a hazard at your current location",
                )
            }
            ExtendedFloatingActionButton(
                onClick = {
                    // Explain the driver's current position; fall back to the map centre.
                    val point = uiState.driverLocation ?: SILK_BOARD
                    val hint = nearestCell(uiState.heatmapCells, point)
                    viewModel.explainPoint(point, hint)
                },
                icon = { Icon(Icons.Filled.Warning, contentDescription = null) },
                text = { Text("Why?") },
            )
        }

        // --- Safer-route comparison card ("Fastest vs Safest") -------------------
        // Shown once a destination is set (long-press). Anchored bottom-start so it doesn't
        // collide with the action FABs on the bottom-end.
        if (uiState.route.destination != null) {
            RouteComparisonCard(
                routes = uiState.route.routes,
                selectedRouteId = uiState.route.selectedRoute?.id,
                isLoading = uiState.route.isLoading,
                onSelect = { viewModel.selectRoute(it) },
                onClear = { viewModel.clearRoute() },
                offlineNotice = if (uiState.route.fromCache) {
                    "Offline — saved route from your last search"
                } else {
                    null
                },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, end = 92.dp, bottom = 16.dp),
            )
        }

        // Transient voice/mic status (listening / errors) + report result.
        val transientStatus = uiState.voiceStatus ?: uiState.report.resultMessage
        transientStatus?.let { status ->
            StatusBanner(
                message = status,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp),
            )
        }

        // Empty state: the load finished fine but this viewport has no risk data at all.
        if (uiState.hasLoadedViewport && !uiState.isLoading &&
            uiState.heatmapCells.isEmpty() && uiState.errorMessage == null &&
            transientStatus == null
        ) {
            StatusBanner(
                message = "No risk data for this area yet.",
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp),
            )
        }

        // Errors: viewport load, then route errors (whichever is present).
        (uiState.errorMessage ?: uiState.route.errorMessage)?.let { message ->
            ErrorBanner(
                message = message,
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
            )
        }
    }

    // Auto-clear the report result banner after a moment.
    LaunchedEffect(uiState.report.resultMessage) {
        if (uiState.report.resultMessage != null) {
            kotlinx.coroutines.delay(3000)
            viewModel.clearReportMessage()
        }
    }

    // --- Explanation bottom sheet -------------------------------------------
    uiState.explanation?.let { explanation ->
        ExplanationBottomSheet(
            state = explanation,
            onDismiss = { viewModel.dismissExplanation() },
        )
    }

    // --- Report-a-hazard dialog ---------------------------------------------
    if (uiState.report.dialogVisible) {
        ReportHazardDialog(
            isSubmitting = uiState.report.isSubmitting,
            onSubmit = { type, note -> viewModel.reportHazard(type, note) },
            onDismiss = { viewModel.dismissReportDialog() },
        )
    }
}

/**
 * Draws the selected route as a base [Polyline] coloured by its overall risk level, then
 * overlays each high-risk sub-segment in red on top (wider) so danger stands out. The app
 * only decodes the backend's encoded polylines — it computes no geometry or risk itself.
 */
@Composable
private fun RouteOverlay(route: RouteOption) {
    val points = RouteRendering.routePoints(route)
    if (points.size >= 2) {
        Polyline(
            points = points,
            color = RouteRendering.riskColor(route.riskLevel),
            width = RouteRendering.ROUTE_WIDTH,
        )
    }
    // High-risk sub-segments in red, drawn over the base line.
    route.riskSegments.forEach { segment ->
        val segPoints = RouteRendering.segmentPoints(segment)
        if (segPoints.size >= 2) {
            Polyline(
                points = segPoints,
                color = RiskRed,
                width = RouteRendering.RISK_SEGMENT_WIDTH,
                zIndex = 1f,
            )
        }
    }
}

/**
 * Translucent circle for one heatmap cell, positioned at its decoded H3 centre. Tapping a
 * high-risk cell fires [onClick] with the cell's centre so the ViewModel can score it.
 */
@Composable
private fun RiskCell(cell: HeatmapCell, onClick: (LatLng) -> Unit) {
    val center = H3Decoder.cellCenter(cell.h3) ?: return
    val color = riskColor(cell.riskLevel)
    Circle(
        center = center,
        radius = CELL_RADIUS_METERS,
        fillColor = color.copy(alpha = 0.35f),
        strokeColor = color.copy(alpha = 0.6f),
        strokeWidth = 2f,
        clickable = true,
        onClick = { onClick(center) },
    )
}

/** Marker for one community hazard. Title/snippet describe it in words (not color-only). */
@Composable
private fun HazardMarker(hazard: Hazard) {
    Marker(
        state = rememberMarkerState(position = LatLng(hazard.lat, hazard.lng)),
        title = hazardTitle(hazard.type),
        snippet = "Reported hazard · ${hazard.votes} confirmations",
    )
}

/** Bottom sheet showing the on-device Gemma explanation (spoken too) + backend facts. */
@Composable
private fun ExplanationBottomSheet(
    state: ExplanationUiState,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(
                    Modifier.size(14.dp)
                        .background(riskColor(state.riskLevel), CircleShape),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = state.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            // Backend numbers — display only (Gemma never produces these).
            Text(
                text = "Risk: ${riskLevelLabel(state.riskLevel)}" +
                    if (state.riskScore > 0) " · score ${"%.1f".format(state.riskScore)}/10" else "",
                style = MaterialTheme.typography.labelLarge,
                color = riskColor(state.riskLevel),
            )

            if (state.isGenerating) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(state.explanationText, style = MaterialTheme.typography.bodyLarge)
                }
            } else {
                Text(state.explanationText, style = MaterialTheme.typography.bodyLarge)
            }

            if (state.factors.isNotEmpty()) {
                Text(
                    text = "Factors: ${state.factors.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (!state.isGenerating) {
                Text(
                    text = if (state.fromModel) "Explained on-device by Gemma"
                    else "Offline template (Gemma model not loaded)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(8.dp))
        }
    }
}

/** Maps the shared riskLevel enum to the theme's risk color tokens. */
private fun riskColor(level: RiskLevel): Color = when (level) {
    RiskLevel.LOW -> RiskGreen
    RiskLevel.MEDIUM -> RiskAmber
    RiskLevel.HIGH -> RiskRed
    RiskLevel.UNKNOWN -> RiskAmber // treat unknown conservatively as caution
}

private fun riskLevelLabel(level: RiskLevel): String = when (level) {
    RiskLevel.LOW -> "Low"
    RiskLevel.MEDIUM -> "Medium"
    RiskLevel.HIGH -> "High"
    RiskLevel.UNKNOWN -> "Unknown"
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

/** Nearest heatmap cell to [point] (used to pre-fill the sheet for the "Why?" button). */
private fun nearestCell(cells: List<HeatmapCell>, point: LatLng): HeatmapCell? =
    cells.minByOrNull { cell ->
        val c = H3Decoder.cellCenter(cell.h3) ?: return@minByOrNull Double.MAX_VALUE
        val dLat = c.latitude - point.latitude
        val dLng = c.longitude - point.longitude
        dLat * dLat + dLng * dLng // squared degrees is fine for a nearest-of comparison
    }

/**
 * DEBUG-only "Demo" toggle chip (Phase 6). Selected = the scripted demo drive is feeding
 * positions. State is conveyed by the label ("Demo" / "Demo on") + the chip's selected
 * shape, never colour alone. The caller gates rendering on `BuildConfig.DEBUG`.
 */
@Composable
private fun DemoModeChip(
    active: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = active,
        onClick = onToggle,
        label = { Text(if (active) "Demo on" else "Demo") },
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.DirectionsCar,
                contentDescription = null, // the label next to it names the control
                modifier = Modifier.size(16.dp),
            )
        },
        modifier = modifier,
    )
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
        Text(text = "Road risk", style = MaterialTheme.typography.labelLarge)
        LegendItem(color = RiskGreen, label = "Low")
        LegendItem(color = RiskAmber, label = "Medium")
        LegendItem(color = RiskRed, label = "High")
    }
}

@Composable
private fun LegendItem(color: Color, label: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(14.dp).background(color = color, shape = CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * High-contrast persistent offline banner (icon + words, never colour alone). Shown while
 * the device has no validated connectivity and/or the map is drawn from an expired cache.
 */
@Composable
private fun OfflineBanner(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.inverseSurface,
                shape = RoundedCornerShape(8.dp),
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.CloudOff,
            contentDescription = null, // the text next to it says "Offline"
            tint = MaterialTheme.colorScheme.inverseOnSurface,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            color = MaterialTheme.colorScheme.inverseOnSurface,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun StatusBanner(message: String, modifier: Modifier = Modifier) {
    Text(
        text = message,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(8.dp),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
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

// Phase 3 (implemented): "Report a hazard" FAB → POST /api/v1/hazards, and the safer-route
// flow (long-press → POST /api/v1/route/safe) drawing route polylines coloured by risk with
// red high-risk sub-segments.
// Phase 5 (implemented): offline resilience — Room-cached heatmap/routes replayed when the
// network fails (offline banner + "saved data" indicators), hazard reports queued offline
// and synced on reconnect/resume, and loading/empty/error states for every flow above.
// Phase 6 (implemented): demo prep — a DEBUG-only "Demo" chip replays the scripted demo
// drive (Sony World → Silk Board → beyond) through the normal proximity path, and cached/
// canned explanation wording makes the "Why?" sheet + spoken warning instant on stage.
