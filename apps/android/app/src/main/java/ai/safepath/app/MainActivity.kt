package ai.safepath.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import ai.safepath.app.ui.map.MapScreen
import ai.safepath.app.ui.theme.SafePathAITheme

/**
 * Single launcher Activity.
 *
 * Phase 1 (tasks 13–14): shows the map screen — a Google Map centred on Bengaluru with
 * the live risk heatmap (🟢🟡🔴 overlay) from GET /api/v1/risk/heatmap and community
 * hazard markers from GET /api/v1/hazards, driven by [MapViewModel] (MVVM).
 *
 * Phase 2: the map hosts the voice-first "Ask AI" mic + "⚠ Why?" affordance backed by
 *   on-device Gemma (see [ai.safepath.app.ui.map.MapViewModel]); Gemma explains the
 *   backend's score + factors and speaks warnings — it never predicts. Location + mic
 *   runtime permissions are requested from within [ai.safepath.app.ui.map.MapScreen].
 * Phase 3: long-press to set a destination → `POST /route/safe` → a "Fastest vs Safest"
 *   comparison + the selected route drawn as a polyline (red high-risk sub-segments); a
 *   "Report hazard" FAB → `POST /hazards` at the current location.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SafePathAITheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    MapScreen(modifier = Modifier.padding(innerPadding))
                }
            }
        }
    }
}
