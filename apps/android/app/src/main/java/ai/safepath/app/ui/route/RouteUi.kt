package ai.safepath.app.ui.route

import ai.safepath.app.data.HazardType
import ai.safepath.app.data.RiskLevel
import ai.safepath.app.data.RouteOption
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/**
 * "Fastest vs Safest" comparison card. Renders exactly what `POST /route/safe` returned —
 * one selectable row per [RouteOption] with ETA, distance, cumulative risk, and a
 * "Recommended" badge on the backend-flagged route. Tapping a row selects it (the map
 * redraws that route's polyline). Colour is always paired with a text risk label.
 *
 * @param offlineNotice short caption shown when the routes were replayed from the offline
 *   cache (Phase 5) instead of computed live; null when the response is fresh.
 */
@Composable
fun RouteComparisonCard(
    routes: List<RouteOption>,
    selectedRouteId: String?,
    isLoading: Boolean,
    onSelect: (RouteOption) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    offlineNotice: String? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Choose a route",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (isLoading) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    TextButton(onClick = onClear) { Text("Clear") }
                }
            }

            if (offlineNotice != null) {
                Text(
                    text = offlineNotice,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (routes.isEmpty() && !isLoading) {
                Text(
                    text = "No routes found for this destination.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            routes.forEach { route ->
                RouteRow(
                    route = route,
                    selected = route.id == selectedRouteId,
                    onClick = { onSelect(route) },
                )
            }
        }
    }
}

/** One tappable route option row. */
@Composable
private fun RouteRow(
    route: RouteOption,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val riskColor = RouteRendering.riskColor(route.riskLevel)
    val borderColor =
        if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = route.label ?: "Route",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (route.recommended) RecommendedBadge()
        }

        Text(
            text = "${formatEta(route.etaMinutes)} · ${formatDistance(route.distanceKm)}",
            style = MaterialTheme.typography.bodyMedium,
        )

        // Risk: colour dot + text label + numeric score (never colour alone).
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).background(riskColor, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(
                text = "${riskLevelLabel(route.riskLevel)} risk · ${"%.1f".format(route.riskScore)}/10",
                style = MaterialTheme.typography.labelLarge,
                color = riskColor,
            )
        }
    }
}

@Composable
private fun RecommendedBadge() {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Text(
            text = "Recommended",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/**
 * "Report a hazard" dialog: a hazard-type dropdown (fixed vocabulary) + an optional note.
 * Purely local UI state; on submit it hands the chosen type + note back to the caller,
 * which reports it at the driver's current location and refreshes the markers.
 */
@Composable
fun ReportHazardDialog(
    isSubmitting: Boolean,
    onSubmit: (type: HazardType, note: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedType by remember { mutableStateOf(HazardType.WATERLOGGING) }
    var note by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        properties = DialogProperties(dismissOnClickOutside = !isSubmitting),
        title = { Text("Report a hazard") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Reported at your current location.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HazardTypeDropdown(
                    selected = selectedType,
                    expanded = expanded,
                    onExpandedChange = { expanded = it },
                    onSelect = { selectedType = it; expanded = false },
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note (optional)") },
                    singleLine = false,
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(selectedType, note) },
                enabled = !isSubmitting,
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text("Report")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSubmitting) { Text("Cancel") }
        },
    )
}

@Composable
private fun HazardTypeDropdown(
    selected: HazardType,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelect: (HazardType) -> Unit,
) {
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = selected.label,
            onValueChange = {},
            readOnly = true,
            label = { Text("Hazard type") },
            modifier = Modifier.fillMaxWidth(),
        )
        // Transparent overlay captures taps (a read-only text field won't).
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable { onExpandedChange(true) },
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            HazardType.entries.forEach { type ->
                DropdownMenuItem(
                    text = { Text(type.label) },
                    onClick = { onSelect(type) },
                )
            }
        }
    }
}

// --- shared little formatters ------------------------------------------------

private fun riskLevelLabel(level: RiskLevel): String = when (level) {
    RiskLevel.LOW -> "Low"
    RiskLevel.MEDIUM -> "Medium"
    RiskLevel.HIGH -> "High"
    RiskLevel.UNKNOWN -> "Unknown"
}

private fun formatEta(minutes: Double): String {
    val total = minutes.toInt().coerceAtLeast(0)
    return if (total >= 60) {
        val h = total / 60
        val m = total % 60
        if (m == 0) "${h}h" else "${h}h ${m}m"
    } else {
        "${total} min"
    }
}

private fun formatDistance(km: Double): String = "%.1f km".format(km)
