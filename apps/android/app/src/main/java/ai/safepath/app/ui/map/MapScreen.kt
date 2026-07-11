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
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SmallFloatingActionButton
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
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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

    // Navigation ("Start") — real GPS or the demo simulation: keep the camera on the moving
    // driver so the route unspools ahead of them. Both feed the same marker + proximity path.
    LaunchedEffect(uiState.route.navigating, uiState.driverLocation) {
        if (uiState.route.navigating) {
            uiState.driverLocation?.let { loc ->
                cameraPositionState.animate(
                    CameraUpdateFactory.newLatLngZoom(loc, DEMO_FOLLOW_ZOOM),
                    DEMO_FOLLOW_ANIMATION_MS,
                )
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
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
            // First load: the camera never "moves" on a fresh launch, so fetch the
            // viewport's risk data as soon as the map is actually laid out.
            onMapLoaded = {
                cameraPositionState.projection?.visibleRegion?.latLngBounds
                    ?.let(viewModel::loadViewport)
            },
        ) {
            // Risk heatmap: one translucent circle per H3 cell. Tapping a HIGH-risk cell
            // triggers the score → Gemma explanation flow.
            uiState.heatmapCells.forEach { cell ->
                RiskCell(cell, onClick = { center -> viewModel.explainPoint(center, cell) })
            }

            uiState.hazards.forEach { hazard -> HazardMarker(hazard) }

            // Candidate routes. While planning, draw every option — the selected one bold and
            // risk-coloured, the others faded grey underneath — so it's obvious which path is
            // picked. While navigating, only the chosen route is drawn.
            if (uiState.route.navigating) {
                uiState.route.selectedRoute?.let { RouteOverlay(it, selected = true) }
            } else {
                uiState.route.routes.forEach { route ->
                    RouteOverlay(route, selected = route.id == uiState.route.selectedRoute?.id)
                }
            }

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
                // Show the rotating navigation arrow while navigating (real GPS or the demo
                // simulation); the plain "You" pin is only for the idle/planning map.
                if (uiState.route.navigating) {
                    val arrowIcon = remember { demoArrowIcon() }
                    Marker(
                        state = driverMarkerState,
                        icon = arrowIcon,
                        rotation = uiState.driverBearing,
                        flat = true, // rotate with the map, like a navigation arrow
                        anchor = Offset(0.5f, 0.5f),
                        title = if (uiState.isDemoMode) "Demo drive" else "You",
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

        // Top slot: single "Where to?" bar (idle) → two-field directions panel once a
        // destination is chosen → the compact nav bar while navigating. Wrapped in a
        // measured Box so the risk legend below can auto-park under whatever height it
        // takes (short search bar vs. tall directions panel + route card vs. nav bar).
        var topSlotBottomPx by remember { mutableStateOf(0) }
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .onGloballyPositioned { topSlotBottomPx = it.size.height },
        ) {
        val topSlotModifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
        when {
            // Navigating: compact follow-me bar (route summary + End); camera tracks GPS.
            uiState.route.navigating -> NavBar(
                route = uiState.route.selectedRoute,
                fromCache = uiState.route.fromCache,
                onEnd = {
                    viewModel.endNavigation()
                    // Exiting a demo stopped GPS; resume it (no-op during real navigation).
                    if (hasLocationPermission) viewModel.startLocationUpdates()
                },
                modifier = topSlotModifier,
            )
            // Planning: two-field directions panel up top; the route choices live in a
            // compact bottom sheet (below) so the map + route lines stay visible.
            uiState.planningUi -> DirectionsPanel(
                originLabel = uiState.route.originLabel,
                destinationLabel = uiState.route.destinationLabel,
                suggestions = uiState.searchSuggestions,
                onQueryChange = { viewModel.onSearchQueryChanged(it) },
                onPickOrigin = { viewModel.setOriginFromSuggestion(it) },
                onPickDestination = { viewModel.setDestinationFromSuggestion(it) },
                onUseCurrentLocation = { viewModel.useCurrentLocationAsOrigin() },
                onSwap = { viewModel.swapEndpoints() },
                onClose = {
                    viewModel.clearRoute()
                    if (hasLocationPermission) viewModel.startLocationUpdates()
                },
                modifier = topSlotModifier,
            )
            // Idle: single "Where to?" search bar.
            else -> DestinationSearchBar(
                suggestions = uiState.searchSuggestions,
                onQueryChange = { viewModel.onSearchQueryChanged(it) },
                onSearch = { viewModel.searchDestination(it) },
                onPick = { viewModel.setDestinationFromSuggestion(it) },
                modifier = topSlotModifier,
            )
        }
        }

        // Movable + collapsible risk legend. It auto-parks just below whatever occupies the
        // top slot (search bar / directions panel + route card / nav bar / suggestion list),
        // so it slides DOWN as that grows and back UP as it shrinks — never overlapping it.
        // If the top slot grows so tall the legend would land in the lower half of the
        // screen (near the action buttons), it HIDES instead. Drag still nudges it manually.
        var legendOffset by remember { mutableStateOf(Offset.Zero) }
        var legendExpanded by rememberSaveable { mutableStateOf(true) }
        val legendStartPx = with(LocalDensity.current) { 12.dp.roundToPx() }
        val legendMarginPx = with(LocalDensity.current) { 8.dp.toPx() }
        val legendTopPx = topSlotBottomPx + legendMarginPx
        val legendFits = topSlotBottomPx > 0 && legendTopPx < constraints.maxHeight * 0.5f
        if (legendFits) {
            RiskLegendOverlay(
                expanded = legendExpanded,
                onToggle = { legendExpanded = !legendExpanded },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset {
                        IntOffset(
                            legendStartPx + legendOffset.x.roundToInt(),
                            (legendTopPx + legendOffset.y).roundToInt(),
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            legendOffset += dragAmount
                        }
                    },
            )
        }

        if (uiState.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(top = 84.dp, end = 16.dp).size(28.dp),
            )
        }

        // DEBUG-only demo (Phase 6): tap to open the directions search, enter a start + end,
        // pick the safest route, then Start replays it as a real-world drive simulation with
        // live proximity alerts. Only shown on the idle map; draggable; never in release.
        if (BuildConfig.DEBUG && !uiState.planningUi && !uiState.route.navigating) {
            var demoChipOffset by remember { mutableStateOf(Offset.Zero) }
            DemoModeChip(
                onClick = { viewModel.enterDemoMode() },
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

        // --- Planning: compact route options as a bottom sheet -------------------
        // Anchored to the bottom so the map + route lines above it stay visible (you can see
        // which path is selected). The bottom-left action buttons hide while it's up so
        // nothing overlaps; bottom padding keeps the required Google logo visible beneath it.
        if (uiState.planningUi && (uiState.route.routes.isNotEmpty() || uiState.route.isLoading)) {
            RouteComparisonCard(
                routes = uiState.route.routes,
                selectedRouteId = uiState.route.selectedRoute?.id,
                isLoading = uiState.route.isLoading,
                onSelect = { viewModel.selectRoute(it) },
                onClear = { viewModel.clearRoute() },
                onStart = { viewModel.startNavigation() },
                offlineNotice = if (uiState.route.fromCache) {
                    "Offline — saved route from your last search"
                } else {
                    null
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 24.dp),
            )
        }

        // --- Action buttons: mic ("Ask AI") + report hazard + "⚠ Why?" (score position) ---
        // Small so they stay out of the map's way; hidden while the route sheet owns the
        // bottom (planning), shown otherwise — including start/navigation mode. Bottom-START
        // so they never cover Google's zoom controls; bottom padding keeps the logo visible.
        if (!uiState.planningUi) {
            Column(
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 44.dp),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SmallFloatingActionButton(onClick = { onMicTap() }) {
                    Icon(
                        imageVector = Icons.Filled.Mic,
                        contentDescription = "Ask AI — voice question (needs mic permission)",
                        modifier = Modifier.size(20.dp),
                    )
                }
                // Report a community hazard at the current location.
                SmallFloatingActionButton(onClick = { viewModel.showReportDialog() }) {
                    Icon(
                        imageVector = Icons.Filled.ReportProblem,
                        contentDescription = "Report a hazard at your current location",
                        modifier = Modifier.size(20.dp),
                    )
                }
                // Compact "Why?" pill — explains the driver's position via Gemma. When a risk
                // zone is near it BLINKS in that zone's risk colour and shows the level;
                // tapping it then opens that zone's exact reason (score + factors) instead of
                // the current position.
                val alert = uiState.activeAlert
                val pulse by rememberInfiniteTransition(label = "why-alert").animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
                    label = "why-pulse",
                )
                // Pulse in the zone's risk colour so severity reads at a glance while driving:
                // yellow/amber for MEDIUM, red for HIGH (same tokens as the map legend). The
                // pulse brightens the colour toward white; text colour is fixed per level so it
                // stays legible across the whole pulse.
                val alertBase = alert?.let { riskColor(it.riskLevel) }
                val container = if (alertBase != null) {
                    lerp(alertBase, lerp(alertBase, Color.White, 0.30f), pulse)
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                }
                val onContainer = when (alert?.riskLevel) {
                    null -> MaterialTheme.colorScheme.onPrimaryContainer
                    RiskLevel.MEDIUM, RiskLevel.UNKNOWN -> Color(0xFF3D2E00) // dark text on amber
                    else -> Color.White // red (and green) are dark enough for white text
                }
                Surface(
                    onClick = {
                        if (alert != null) {
                            viewModel.explainActiveAlert()
                        } else {
                            val point = uiState.driverLocation ?: SILK_BOARD
                            val hint = nearestCell(uiState.heatmapCells, point)
                            viewModel.explainPoint(point, hint)
                        }
                    },
                    shape = RoundedCornerShape(16.dp),
                    color = container,
                    contentColor = onContainer,
                    shadowElevation = if (alert != null) 8.dp else 4.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (alert != null) "${riskLevelLabel(alert.riskLevel)} risk" else "Why?",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        // (The "Fastest vs Safest" comparison card now lives inline under the directions
        //  panel in the top slot's `planning` branch above — no separate anchored card.)

        // Transient demo instructions + voice/mic status (listening / errors) + report result.
        val transientStatus =
            uiState.demoStatus ?: uiState.voiceStatus ?: uiState.report.resultMessage
        transientStatus?.let { status ->
            StatusBanner(
                message = status,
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

    // Auto-dismiss the transient voice status (e.g. "I didn't catch that. Please try again.")
    // after 5s. Skips the live "Listening…" indicator, which clears itself when recognition ends.
    LaunchedEffect(uiState.voiceStatus, uiState.isListening) {
        if (uiState.voiceStatus != null && !uiState.isListening) {
            kotlinx.coroutines.delay(5000)
            viewModel.clearVoiceStatus()
        }
    }

    // A proximity alert blinks the Why? pill; auto-dismiss it after a while if not tapped.
    LaunchedEffect(uiState.activeAlert) {
        if (uiState.activeAlert != null) {
            kotlinx.coroutines.delay(12000)
            viewModel.dismissAlert()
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
 * Draws the selected route as a base [Polyline] in navigation blue, then overlays each
 * high-risk sub-segment in red on top (wider) so danger stands out. The app only decodes
 * the backend's encoded polylines — it computes no geometry or risk itself.
 */
@Composable
private fun RouteOverlay(route: RouteOption, selected: Boolean) {
    val points = RouteRendering.routePoints(route)
    if (points.size >= 2) {
        Polyline(
            points = points,
            // Selected: Google-Maps navigation blue + full width, drawn on top (the red
            // high-risk sub-segments below still overlay it). Unselected: quiet grey,
            // thinner, underneath — a visible alternative the driver can tap to pick.
            color = if (selected) SelectedRouteBlue else UnselectedRouteGrey,
            width = if (selected) RouteRendering.ROUTE_WIDTH else RouteRendering.ROUTE_WIDTH * 0.6f,
            zIndex = if (selected) 2f else 0f,
        )
    }
    // High-risk sub-segments in red, only on the selected route (keeps alternatives quiet).
    if (selected) {
        route.riskSegments.forEach { segment ->
            val segPoints = RouteRendering.segmentPoints(segment)
            if (segPoints.size >= 2) {
                Polyline(
                    points = segPoints,
                    color = RiskRed,
                    width = RouteRendering.RISK_SEGMENT_WIDTH,
                    zIndex = 3f,
                )
            }
        }
    }
}

/** Muted grey for unselected candidate routes (Google-Maps "alternative" line colour). */
private val UnselectedRouteGrey = Color(0xFF9AA0A6)

/** Google-Maps navigation blue for the selected route's base line (hazards still overlay red). */
private val SelectedRouteBlue = Color(0xFF1A73E8)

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
 * DEBUG-only "Demo" chip (Phase 6). Tapping it opens the directions search to set up a
 * simulated drive (search start + end → pick a route → Start). Only shown on the idle map,
 * so it's always in its off state. Amber so it stands out from the app's blue controls.
 */
@Composable
private fun DemoModeChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = false,
        onClick = onClick,
        label = { Text("Demo") },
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
        ),
        modifier = modifier,
    )
}

/** Demo-chip highlight colour — deliberately loud so the control is easy to spot. */
private val DemoChipAmber = Color(0xFFFFC107)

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

/** Which of the two directions fields the shared suggestion list currently belongs to. */
private enum class DirectionsField { ORIGIN, DESTINATION }

/**
 * Google-Maps-style two-field directions panel shown once a destination is set: a start
 * ("From") field over an end ("To") field, a swap (⇅) button, and a close (✕). Typing in
 * either field drives the shared type-ahead ([onQueryChange]); the suggestion list is
 * routed to the focused field so a pick updates the right endpoint. A "use my location"
 * button resets the start to live GPS. All routing/scoring stays in the backend — this only
 * collects the two endpoints.
 */
@Composable
private fun DirectionsPanel(
    originLabel: String,
    destinationLabel: String,
    suggestions: List<SearchSuggestion>,
    onQueryChange: (String) -> Unit,
    onPickOrigin: (SearchSuggestion) -> Unit,
    onPickDestination: (SearchSuggestion) -> Unit,
    onUseCurrentLocation: () -> Unit,
    onSwap: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Start focused on the destination (the field the user just came from the search bar for).
    var activeField by remember { mutableStateOf(DirectionsField.DESTINATION) }
    // Editable text per field, re-seeded from the VM labels whenever they change (after a
    // pick, a swap, or "use my location"); local typing persists until the label updates.
    var originQuery by remember(originLabel) { mutableStateOf(originLabel) }
    var destinationQuery by remember(destinationLabel) { mutableStateOf(destinationLabel) }
    val keyboard = LocalSoftwareKeyboardController.current

    Column(modifier = modifier) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 3.dp,
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CompactDirectionsField(
                        value = originQuery,
                        onValueChange = {
                            originQuery = it
                            activeField = DirectionsField.ORIGIN
                            onQueryChange(it)
                        },
                        onFocused = { activeField = DirectionsField.ORIGIN },
                        placeholder = "Starting point",
                        leadingIcon = {
                            // Tap the location dot to reset the start to live GPS.
                            Icon(
                                Icons.Filled.MyLocation,
                                contentDescription = "Use my current location as the start",
                                modifier = Modifier
                                    .size(20.dp)
                                    .clickable(onClick = onUseCurrentLocation),
                            )
                        },
                    )
                    CompactDirectionsField(
                        value = destinationQuery,
                        onValueChange = {
                            destinationQuery = it
                            activeField = DirectionsField.DESTINATION
                            onQueryChange(it)
                        },
                        onFocused = { activeField = DirectionsField.DESTINATION },
                        placeholder = "Destination",
                        leadingIcon = {
                            Icon(
                                Icons.Filled.Search,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(onClick = onSwap) {
                        Icon(
                            Icons.Filled.SwapVert,
                            contentDescription = "Swap start and destination",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onClose) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Cancel directions",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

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
                                    keyboard?.hide()
                                    if (activeField == DirectionsField.ORIGIN) {
                                        originQuery = suggestion.title
                                        onPickOrigin(suggestion)
                                    } else {
                                        destinationQuery = suggestion.title
                                        onPickDestination(suggestion)
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = suggestion.title,
                                style = MaterialTheme.typography.bodyMedium,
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
 * A compact, single-line directions field: a bordered [Row] (matching the route card's
 * [RoundedCornerShape] 12.dp + `outlineVariant` border) with a leading icon and a
 * [BasicTextField]. Deliberately shorter/lighter than a Material [OutlinedTextField] so the
 * two-field panel stays glanceable. Focusing it (not just typing) reports via [onFocused] so
 * the shared suggestion list knows which endpoint a pick belongs to.
 */
@Composable
private fun CompactDirectionsField(
    value: String,
    onValueChange: (String) -> Unit,
    onFocused: () -> Unit,
    placeholder: String,
    leadingIcon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingIcon()
        Spacer(Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f)) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { if (it.isFocused) onFocused() },
            )
            // Placeholder shows only while empty (BasicTextField has none of its own).
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Compact follow-me navigation bar shown once the driver taps "Start". Summarises the
 * chosen route (name · ETA · distance · risk) and offers an "End" button; the map camera
 * tracks the live GPS arrow underneath while the proximity voice-warnings keep firing.
 */
@Composable
private fun NavBar(
    route: RouteOption?,
    fromCache: Boolean,
    onEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Navigation,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = route?.label ?: "On your way",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                route?.let {
                    val eta = it.etaMinutes.toInt().coerceAtLeast(0)
                    Text(
                        text = "$eta min · ${"%.1f".format(it.distanceKm)} km · " +
                            "${riskLevelLabel(it.riskLevel)} risk",
                        style = MaterialTheme.typography.bodyMedium,
                        color = riskColor(it.riskLevel),
                    )
                }
                if (fromCache) {
                    Text(
                        text = "Offline — saved route",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Button(onClick = onEnd) { Text("End") }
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
