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
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberMarkerState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Bengaluru — centred on the Silk Board junction corridor (a real black spot),
 * matching the risk-engine demo area. Zoom ~12 shows the corridor + neighbours.
 */
private val SILK_BOARD = LatLng(12.9172, 77.6228)
private const val DEFAULT_ZOOM = 12f

/** Camera zoom + per-fix animation length while following the scripted demo drive. */
private const val DEMO_FOLLOW_ZOOM = 15f
private const val DEMO_FOLLOW_ANIMATION_MS = 700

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
    val scope = rememberCoroutineScope()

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

    // Bring a newly set destination (search or long-press) into view.
    LaunchedEffect(uiState.route.destination) {
        uiState.route.destination?.let { dest ->
            cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(dest, 14f))
        }
    }

    // Demo drive: keep the camera on the scripted driver so the whole run is visible.
    LaunchedEffect(uiState.isDemoMode, uiState.driverLocation) {
        if (uiState.isDemoMode) {
            uiState.driverLocation?.let { loc ->
                cameraPositionState.animate(
                    CameraUpdateFactory.newLatLngZoom(loc, DEMO_FOLLOW_ZOOM),
                    DEMO_FOLLOW_ANIMATION_MS,
                )
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = cameraPositionState,
            properties = MapProperties(isMyLocationEnabled = hasLocationPermission),
            // Keep Google's built-in controls (my-location, compass) clear of the search bar.
            contentPadding = PaddingValues(top = 72.dp),
            // No GPS fix yet → recentre on the demo corridor instead of wherever the
            // platform last thought the device was (e.g. an emulator's default US location).
            onMyLocationButtonClick = {
                if (uiState.driverLocation == null) {
                    scope.launch {
                        cameraPositionState.animate(
                            CameraUpdateFactory.newLatLngZoom(SILK_BOARD, DEFAULT_ZOOM),
                        )
                    }
                    true
                } else {
                    false // real fix available — let the map centre on it as usual
                }
            },
            // Long-press anywhere to set a destination → request safer routes.
            onMapLongClick = { latLng -> viewModel.requestRoute(latLng) },
            // Plain taps pick the demo drive's start/end while demo setup is active.
            onMapClick = { latLng -> viewModel.onMapTap(latLng) },
            // First load: the camera never "moves" on a fresh launch, so fetch the
            // viewport's risk data as soon as the map is actually laid out.
            onMapLoaded = {
                cameraPositionState.projection?.visibleRegion?.latLngBounds
                    ?.let(viewModel::loadViewport)
            },
        ) {
            // The demo drive's road (backend route between the picked start/end),
            // highlighted so the audience can see the corridor being travelled.
            if (uiState.demoPath.size >= 2) {
                Polyline(
                    points = uiState.demoPath,
                    color = Color(0xFF1A73E8), // Google-blue "current drive" line
                    width = RouteRendering.ROUTE_WIDTH,
                )
            }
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
            // During a demo run it becomes a rotating arrow that travels the route.
            // MarkerState ignores later `position =` args, so assign explicitly each frame.
            uiState.driverLocation?.let { loc ->
                val driverMarkerState = remember { MarkerState(loc) }
                driverMarkerState.position = loc
                if (uiState.isDemoMode) {
                    val arrowIcon = remember { demoArrowIcon() }
                    Marker(
                        state = driverMarkerState,
                        icon = arrowIcon,
                        rotation = uiState.driverBearing,
                        flat = true, // rotate with the map, like a navigation arrow
                        anchor = Offset(0.5f, 0.5f),
                        title = "Demo drive",
                    )
                } else {
                    Marker(
                        state = driverMarkerState,
                        title = "You",
                        snippet = "Driver position",
                    )
                }
            }
        }

        // "Where to?" — type a destination instead of long-pressing the map.
        DestinationSearchBar(
            suggestions = uiState.searchSuggestions,
            onQueryChange = { viewModel.onSearchQueryChanged(it) },
            onSearch = { viewModel.searchDestination(it) },
            onPick = { viewModel.selectSuggestion(it) },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )

        // Movable + collapsible legend: drag it anywhere, tap the header to fold it away.
        var legendOffset by remember { mutableStateOf(Offset.Zero) }
        var legendExpanded by rememberSaveable { mutableStateOf(true) }
        RiskLegendOverlay(
            expanded = legendExpanded,
            onToggle = { legendExpanded = !legendExpanded },
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset { IntOffset(legendOffset.x.roundToInt(), legendOffset.y.roundToInt()) }
                .padding(top = 80.dp, start = 12.dp)
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        legendOffset += dragAmount
                    }
                },
        )

        if (uiState.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(top = 84.dp, end = 16.dp).size(28.dp),
            )
        }

        // DEBUG-only demo drive (Phase 6): tap once, then tap the map twice (start + end)
        // to replay the backend's route between the points as scripted GPS, with a moving
        // arrow. Tap the chip again to stop. Draggable; never built into the release UI.
        if (BuildConfig.DEBUG) {
            var demoChipOffset by remember { mutableStateOf(Offset.Zero) }
            DemoModeChip(
                stage = uiState.demoStage,
                onToggle = {
                    if (uiState.demoStage == DemoStage.OFF) {
                        viewModel.beginDemoSetup()
                    } else {
                        viewModel.cancelDemo()
                        // Back to real GPS — the UI owns the permission check.
                        if (hasLocationPermission) viewModel.startLocationUpdates()
                    }
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(demoChipOffset.x.roundToInt(), demoChipOffset.y.roundToInt()) }
                    .padding(top = 124.dp, end = 12.dp)
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            demoChipOffset += dragAmount
                        }
                    },
            )
        }

        // --- Offline banner + queued-report indicator (Phase 5) ------------------
        // Persistent while offline; also flags data replayed from an expired cache.
        // Short, glanceable copy — the driver only needs "offline" and "saved data".
        Column(
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 80.dp),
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
        // Bottom-START so they never cover Google's built-in zoom controls (bottom-end);
        // extra bottom padding keeps the required Google logo visible beneath them.
        Column(
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 44.dp),
            horizontalAlignment = Alignment.Start,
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
        // Anchored top-end just below the search bar, width-capped so it stays clear of
        // the legend on the top-start.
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
                    .align(Alignment.TopEnd)
                    .padding(top = 80.dp, end = 12.dp)
                    // Narrow enough to leave a gap next to the expanded risk legend.
                    .widthIn(max = 248.dp),
            )
        }

        // Transient demo instructions + voice/mic status (listening / errors) + report result.
        val transientStatus =
            uiState.demoStatus ?: uiState.voiceStatus ?: uiState.report.resultMessage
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
 * DEBUG-only "Demo" chip (Phase 6). The label walks through the setup stages (tap start →
 * tap end → running); state is conveyed by the label + selected shape, never colour alone.
 * Amber/orange so it stands out from the app's blue controls. Draggable by the caller.
 */
@Composable
private fun DemoModeChip(
    stage: DemoStage,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = stage != DemoStage.OFF,
        onClick = onToggle,
        label = {
            Text(
                when (stage) {
                    DemoStage.OFF -> "Demo"
                    DemoStage.PICK_START -> "Tap start…"
                    DemoStage.PICK_END -> "Tap end…"
                    DemoStage.RUNNING -> "Demo on"
                },
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.DirectionsCar,
                contentDescription = null, // the label next to it names the control
                modifier = Modifier.size(16.dp),
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = DemoChipAmber,
            labelColor = Color.Black,
            iconColor = Color.Black,
            selectedContainerColor = DemoChipOrange,
            selectedLabelColor = Color.White,
            selectedLeadingIconColor = Color.White,
        ),
        modifier = modifier,
    )
}

/** Demo-chip highlight colours — deliberately loud so the control is easy to spot. */
private val DemoChipAmber = Color(0xFFFFC107)
private val DemoChipOrange = Color(0xFFE65100)

/**
 * Navigation-style arrow for the demo drive, drawn in code (no asset): a Google-blue
 * triangle with a white outline, pointing north — the Marker's `rotation` supplies the
 * live heading and `flat = true` keeps it glued to the map like a nav arrow.
 */
private fun demoArrowIcon(): BitmapDescriptor {
    val size = 96
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val arrow = android.graphics.Path().apply {
        moveTo(size / 2f, 4f) // tip
        lineTo(size - 12f, size - 12f)
        lineTo(size / 2f, size * 0.70f) // tail notch
        lineTo(12f, size - 12f)
        close()
    }
    val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1A73E8.toInt()
        style = android.graphics.Paint.Style.FILL
    }
    val outline = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 6f
    }
    canvas.drawPath(arrow, fill)
    canvas.drawPath(arrow, outline)
    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

/**
 * "Where to?" destination search with Google-Maps-style type-ahead. Typing shows geocoded
 * suggestions in a dropdown; picking one (or submitting) runs the exact same safer-route
 * flow as a long-press on the map.
 */
@Composable
private fun DestinationSearchBar(
    suggestions: List<SearchSuggestion>,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onPick: (SearchSuggestion) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    Column(modifier = modifier) {
        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                onQueryChange(it)
            },
            placeholder = { Text("Where to? Search a destination") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            query = ""
                            onQueryChange("")
                        },
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    keyboard?.hide()
                    onSearch(query.trim())
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        )

        if (suggestions.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                tonalElevation = 3.dp,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            ) {
                Column {
                    suggestions.forEachIndexed { index, suggestion ->
                        if (index > 0) HorizontalDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    query = suggestion.title
                                    keyboard?.hide()
                                    onPick(suggestion)
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = suggestion.title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                            )
                            suggestion.subtitle?.takeIf { it != suggestion.title }?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Movable, collapsible risk legend. Tapping the header folds it to just "Road risk ▾";
 * the caller adds the drag gesture so it can be repositioned anywhere on the map.
 */
@Composable
private fun RiskLegendOverlay(
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                shape = RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable(onClick = onToggle),
        ) {
            Text(text = "Road risk", style = MaterialTheme.typography.labelLarge)
            Icon(
                imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (expanded) "Collapse legend" else "Expand legend",
                modifier = Modifier.size(18.dp),
            )
        }
        if (expanded) {
            LegendItem(color = RiskGreen, label = "Low")
            LegendItem(color = RiskAmber, label = "Medium")
            LegendItem(color = RiskRed, label = "High")
        }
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
