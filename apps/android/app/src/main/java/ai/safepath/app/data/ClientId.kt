package ai.safepath.app.data

import android.content.Context
import java.util.UUID

/**
 * Stable per-device client id for the contract's `clientId` field on hazard reports
 * (`POST /api/v1/hazards`), which the backend uses to dedupe offline-synced reports.
 *
 * A random UUID is generated on first use and persisted in SharedPreferences, so the same
 * id is sent whether a report goes out live or is replayed later from the offline outbox.
 * A random app-scoped UUID is preferred over `ANDROID_ID`: it needs no hardware-id
 * permission story and can't be correlated across apps.
 */
object ClientId {

    private const val PREFS_NAME = "safepath_prefs"
    private const val KEY_CLIENT_ID = "client_id"

    /** The device's stable client id, creating + persisting it on first call. */
    fun get(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_CLIENT_ID, null)?.let { return it }
        val id = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_CLIENT_ID, id).apply()
        return id
    }
}
