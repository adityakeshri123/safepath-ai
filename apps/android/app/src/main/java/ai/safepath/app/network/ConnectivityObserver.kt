package ai.safepath.app.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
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
 * "Online" means a network with INTERNET capability that the platform has VALIDATED
 * (airplane mode, and Wi-Fi with no actual internet, both count as offline). Requires
 * `ACCESS_NETWORK_STATE` (declared in the manifest; not a runtime permission).
 */
class ConnectivityObserver(appContext: Context) {

    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    /** Synchronous snapshot — true when a validated internet connection exists right now. */
    fun isOnline(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /**
     * Cold flow of online/offline transitions. Emits the current state immediately, then
     * on every change; duplicates are dropped. The callback is unregistered when the
     * collector is cancelled (lifecycle-scoped, same pattern as [ai.safepath.app.location.LocationProvider]).
     */
    fun observe(): Flow<Boolean> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(true)
            }

            override fun onLost(network: Network) {
                // Another network may still be up (Wi-Fi → cellular handover): re-check.
                trySend(isOnline())
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                trySend(
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                )
            }
        }

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        connectivityManager.registerNetworkCallback(request, callback)

        trySend(isOnline()) // seed with the current state so collectors start correct

        awaitClose { connectivityManager.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()
}
