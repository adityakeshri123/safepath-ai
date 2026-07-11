package ai.safepath.app

import android.app.Application
import com.google.android.libraries.places.api.Places

/**
 * Application entry point.
 *
 * Mostly empty by design: every heavyweight dependency is built lazily where it's owned —
 * the Retrofit client ([ai.safepath.app.data.RetrofitClient]) on first API call, the Room
 * offline cache ([ai.safepath.app.data.local.SafePathDatabase]) on first repository use,
 * and the on-device Gemma model ([ai.safepath.app.ai.GemmaExplainer]) on first explanation.
 * That keeps cold start fast and avoids duplicating wiring here.
 *
 * The one exception is the Google Places SDK, which must be initialized once, process-wide,
 * before any [Places.createClient]. We do it here (guarded on a present key + not-already-done)
 * so the map ViewModel can just create its client. With a blank key or a failed init, the app
 * still runs — [ai.safepath.app.ui.map.MapViewModel] falls back to the platform Geocoder for
 * the search bar's type-ahead.
 */
class SafePathApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val mapsApiKey = BuildConfig.MAPS_API_KEY
        if (mapsApiKey.isNotBlank() && !Places.isInitialized()) {
            // "New Places API" endpoints (Autocomplete + Place Details) — enable this API on
            // the key's Google Cloud project (with billing) for live suggestions.
            runCatching { Places.initializeWithNewPlacesApiEnabled(this, mapsApiKey) }
        }
    }
}
