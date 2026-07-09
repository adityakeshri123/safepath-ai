package ai.safepath.app.ui.map

import android.util.Log
import com.google.android.gms.maps.model.LatLng
import com.uber.h3core.H3Core

/**
 * Decodes H3 cell indexes (from the backend heatmap) to their lat/lng centres so each
 * cell can be drawn on the map. The app only decodes + renders — it never buckets points
 * into cells or scores them (that is the backend/model's job).
 *
 * The Uber H3 Java binding's `cellToLatLng` returns a [com.uber.h3core.util.LatLng] in
 * DEGREES (the binding converts from radians internally), which maps directly onto the
 * Maps `LatLng`.
 */
object H3Decoder {

    private const val TAG = "H3Decoder"

    // On Android the JNI blob lives in jniLibs/ (AGP strips jar-resource *.so files, so
    // newInstance()'s classpath lookup fails) → load via System.loadLibrary first, and
    // fall back to the classpath natives for plain-JVM use (unit tests).
    private val h3: H3Core? by lazy {
        runCatching { H3Core.newSystemInstance() }
            .onFailure { Log.w(TAG, "newSystemInstance failed; trying classpath natives", it) }
            .recoverCatching { H3Core.newInstance() }
            .onFailure { Log.e(TAG, "Failed to init H3Core", it) }
            .getOrNull()
    }

    /**
     * Centre of the H3 cell, or `null` if the index is invalid / H3 failed to load.
     * Bad cells are skipped rather than crashing the map. Successful decodes are memoised
     * (ConcurrentHashMap can't hold nulls, so only hits are cached) since the proximity
     * trigger decodes the same cells repeatedly on every location update.
     */
    fun cellCenter(h3Index: String): LatLng? {
        centerCache[h3Index]?.let { return it }
        val core = h3 ?: return null
        return runCatching {
            val center = core.cellToLatLng(h3Index) // degrees
            LatLng(center.lat, center.lng)
        }.onFailure { Log.w(TAG, "Could not decode H3 cell '$h3Index'", it) }
            .getOrNull()
            ?.also { centerCache[h3Index] = it }
    }

    /**
     * The H3 cell containing ([lat], [lng]) at resolution [res], plus its ring of
     * immediate neighbours (k=1 grid disk). Empty if H3 failed to load. Used ONLY to key
     * the canned demo explanation (Phase 6) — the app still never buckets points into
     * cells for scoring (that stays the backend's job).
     */
    fun cellsAround(lat: Double, lng: Double, res: Int): List<String> {
        val core = h3 ?: return emptyList()
        return runCatching {
            core.gridDisk(core.latLngToCellAddress(lat, lng, res), 1)
        }.onFailure { Log.w(TAG, "Could not compute cells around ($lat, $lng)", it) }
            .getOrDefault(emptyList())
    }

    // Small memo cache — the same viewport cells are decoded on every location tick.
    private val centerCache = java.util.concurrent.ConcurrentHashMap<String, LatLng>()
}
