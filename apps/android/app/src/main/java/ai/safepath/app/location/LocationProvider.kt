package ai.safepath.app.location

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * Streams the driver's position via the **Fused Location Provider** as a cold [Flow].
 *
 * Used for two things on the map: a live driver-position marker and the **proximity
 * trigger** (speak a warning before the driver reaches a high-risk cell). The flow stops
 * requesting updates automatically when the collector is cancelled (lifecycle-scoped).
 *
 * The caller MUST hold a location permission (`ACCESS_FINE_LOCATION` /
 * `ACCESS_COARSE_LOCATION`) before collecting; [locationUpdates] is annotated
 * `@SuppressLint("MissingPermission")` because the runtime check lives in the UI layer.
 */
class LocationProvider(private val appContext: Context) {

    private val fusedClient by lazy {
        LocationServices.getFusedLocationProviderClient(appContext)
    }

    /**
     * Cold flow of driver positions. Emits roughly every [intervalMs] (best-effort; the
     * OS may batch). Requires location permission to be granted by the caller.
     */
    @SuppressLint("MissingPermission")
    fun locationUpdates(intervalMs: Long = DEFAULT_INTERVAL_MS): Flow<LatLng> = callbackFlow {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(intervalMs / 2)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { loc ->
                    trySend(LatLng(loc.latitude, loc.longitude))
                }
            }
        }

        val result = runCatching {
            fusedClient.requestLocationUpdates(request, callback, null)
        }
        result.onFailure {
            Log.e(TAG, "requestLocationUpdates failed (permission or Play services?)", it)
            close(it)
        }

        awaitClose { fusedClient.removeLocationUpdates(callback) }
    }

    companion object {
        private const val TAG = "LocationProvider"
        private const val DEFAULT_INTERVAL_MS = 5_000L
    }
}
