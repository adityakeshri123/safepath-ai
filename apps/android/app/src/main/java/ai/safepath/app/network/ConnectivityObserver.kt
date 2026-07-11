package ai.safepath.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Watches device connectivity via a [ConnectivityManager.NetworkCallback] (Phase 5).
 *
 * Two consumers on the map screen:
 *  - the persistent **offline banner** (driver must know the risk data may be saved/old);
 *  - the hazard-report **sync queue** — a transition back online flushes queued reports.
 *
 * "Online" means the device has a default network advertising INTERNET capability. We
 * deliberately do NOT require `NET_CAPABILITY_VALIDATED`: the platform validates a network
 * by probing a Google endpoint, and that probe is routinely absent or slow on emulators,
 * behind VPNs/corporate proxies, and on tunneled dev backends — all of which would flash a
 * false "Offline" banner even while the app reaches its own backend fine. Airplane mode / no
 * active network still reads offline (no default network). A network that is up but genuinely
 * can't reach OUR backend is caught separately by [ai.safepath.app.data.RiskRepository]
 * (the "showing saved data" / stale-cache path), so relaxing this is safe. Requires
 * `ACCESS_NETWORK_STATE` (declared in the manifest; not a runtime permission).
 */
class ConnectivityObserver(appContext: Context) {

    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    /** Synchronous snapshot — true when a default network with INTERNET capability exists now. */
    fun isOnline(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Cold flow of online/offline transitions. Emits the current state immediately, then
     * on every change; duplicates are dropped. The callback is unregistered when the
     * collector is cancelled (lifecycle-scoped, same pattern as [ai.safepath.app.location.LocationProvider]).
     */
    fun observe(): Flow<Boolean> = callbackFlow {
        // Default-network callback only: with registerNetworkCallback(INTERNET) every
        // network reports here, so an unvalidated secondary network (e.g. the emulator's
        // fake cellular) would keep overwriting the state while Wi-Fi is fine.
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(isOnline())
            }

            override fun onLost(network: Network) {
                // Another network may still be up (Wi-Fi → cellular handover): re-check.
                trySend(isOnline())
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                // INTERNET only — see the class doc on why we don't gate on VALIDATED.
                trySend(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
            }
        }

        connectivityManager.registerDefaultNetworkCallback(callback)

        trySend(isOnline()) // seed with the current state so collectors start correct

        awaitClose { connectivityManager.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()
}
