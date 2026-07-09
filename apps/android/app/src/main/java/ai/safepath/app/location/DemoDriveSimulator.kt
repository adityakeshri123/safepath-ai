package ai.safepath.app.location

import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.SphericalUtil
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.math.max

/**
 * **DEBUG-only** scripted GPS feed for the stage demo (Phase 6).
 *
 * Replays a fixed polyline of the locked demo drive — Koramangala **Sony World Junction**
 * south down Hosur Road, straight through **Silk Board Junction** (a guaranteed red zone
 * in the seeded dataset) and ~850 m beyond — as a cold [Flow] of positions, one fix per
 * second. It slots in exactly where [LocationProvider.locationUpdates] is normally
 * collected, so everything downstream (driver marker, ≤350 m proximity trigger, spoken
 * warning) behaves precisely as it does with real GPS. Nothing is faked but the fixes.
 *
 * Pacing: fixes are ~85 m apart at 1 Hz, so the ~2.9 km corridor replays in ~33 s — a
 * 40 km/h drive time-compressed (~7×) to fit stage pacing. The warning fires naturally a
 * few fixes before the junction (the trigger measures distance to the red cell's centre).
 *
 * The demo script's full trip is Sony World → Electronic City (12.8452, 77.6602); the
 * presenter long-presses that destination manually — that interaction is part of the demo,
 * so it is deliberately NOT scripted here.
 *
 * Availability: the class is only reachable from UI gated on `BuildConfig.DEBUG`
 * (and `MapViewModel.setDemoMode` no-ops in release), so release builds never replay it.
 */
class DemoDriveSimulator(
    private val route: List<LatLng> = DEMO_ROUTE,
    private val intervalMs: Long = POINT_INTERVAL_MS,
) {

    /**
     * Cold flow that replays a drive **from the start** on every collection: first fix
     * immediately, then one per [intervalMs]. Completes after the last point. Defaults to
     * the locked Silk Board corridor; pass [path] to replay a user-chosen route instead.
     */
    fun locationUpdates(path: List<LatLng> = route): Flow<LatLng> = flow {
        for (point in path) {
            emit(point)
            delay(intervalMs)
        }
    }

    companion object {
        /** One scripted fix per second — matches the real provider's glanceable cadence. */
        const val POINT_INTERVAL_MS = 1_000L

        /** Spacing between generated fixes — ~80 m at 1 Hz reads as a fast demo drive. */
        const val STEP_METERS = 80.0

        /**
         * Expand sparse [waypoints] (e.g. a decoded route polyline) into evenly spaced
         * fixes ~[stepMeters] apart, so the replayed drive moves smoothly at 1 Hz.
         */
        fun densify(waypoints: List<LatLng>, stepMeters: Double = STEP_METERS): List<LatLng> {
            if (waypoints.size < 2) return waypoints
            val out = mutableListOf<LatLng>()
            for (i in 0 until waypoints.size - 1) {
                val a = waypoints[i]
                val b = waypoints[i + 1]
                val distance = SphericalUtil.computeDistanceBetween(a, b)
                val steps = max(1, (distance / stepMeters).toInt())
                for (s in 0 until steps) {
                    out += SphericalUtil.interpolate(a, b, s.toDouble() / steps)
                }
            }
            out += waypoints.last()
            return out
        }

        /**
         * The locked demo polyline: Sony World Junction → Hosur Road → Silk Board → beyond.
         * Hand-tuned so the ≤350 m proximity trigger fires ~4 fixes before the junction.
         */
        val DEMO_ROUTE: List<LatLng> = listOf(
            LatLng(12.9352, 77.6245), // Sony World Junction, Koramangala — demo origin
            LatLng(12.9344, 77.6245),
            LatLng(12.9336, 77.6244),
            LatLng(12.9328, 77.6244),
            LatLng(12.9320, 77.6243),
            LatLng(12.9312, 77.6243),
            LatLng(12.9304, 77.6242),
            LatLng(12.9296, 77.6242),
            LatLng(12.9288, 77.6241),
            LatLng(12.9280, 77.6241),
            LatLng(12.9272, 77.6241),
            LatLng(12.9264, 77.6240),
            LatLng(12.9256, 77.6240),
            LatLng(12.9248, 77.6240),
            LatLng(12.9240, 77.6239),
            LatLng(12.9232, 77.6239),
            LatLng(12.9224, 77.6239),
            LatLng(12.9216, 77.6239), // ~490 m out — approaching the Silk Board red zone
            LatLng(12.9208, 77.6238), // ~400 m out
            LatLng(12.9200, 77.6238), // ~310 m out — the ≤350 m spoken warning fires here
            LatLng(12.9192, 77.6238),
            LatLng(12.9184, 77.6238),
            LatLng(12.9176, 77.6238),
            LatLng(12.9172, 77.6238), // Silk Board Junction — the guaranteed red zone
            LatLng(12.9164, 77.6242), // continuing south-east down Hosur Road…
            LatLng(12.9156, 77.6246),
            LatLng(12.9148, 77.6250),
            LatLng(12.9140, 77.6254),
            LatLng(12.9132, 77.6258),
            LatLng(12.9124, 77.6262),
            LatLng(12.9116, 77.6266),
            LatLng(12.9108, 77.6270),
            LatLng(12.9100, 77.6274), // …~850 m past the junction, toward Electronic City
        )
    }
}
