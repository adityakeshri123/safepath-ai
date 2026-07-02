package ai.safepath.app.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * The last successful `POST /api/v1/route/safe` response, cached for offline reuse
 * (Phase 5). A deliberate single-row table: the driver only ever needs their *last*
 * planned trip in airplane mode, and one row keeps the cache trivially correct.
 *
 * The response is stored as its raw JSON ([responseJson]) — the backend computed the
 * routes/risk; the app just replays them verbatim, so serialising the whole DTO keeps
 * every field intact with zero mapping code.
 */
@Entity(tableName = "cached_route")
data class CachedRouteEntity(
    /** Always [SINGLETON_ID] — there is exactly one cached trip. */
    @PrimaryKey val id: Int = SINGLETON_ID,
    val originLat: Double,
    val originLng: Double,
    val destLat: Double,
    val destLng: Double,
    /** Wire preference the routes were computed for (fastest | safest | balanced). */
    val preference: String,
    /** The full `SafeRouteResponse` as JSON (Gson), replayed as-is when offline. */
    val responseJson: String,
    val savedAtEpochMs: Long,
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}

/** Room DAO for the single-row last-route cache. */
@Dao
interface RouteCacheDao {

    /** Save (replace) the last successful route response. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(route: CachedRouteEntity)

    /** The cached trip, or null if no route has ever succeeded. */
    @Query("SELECT * FROM cached_route WHERE id = 1")
    suspend fun get(): CachedRouteEntity?
}
