package ai.safepath.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Room database for the Phase 5 offline-first behaviour. Three small tables:
 *
 *  - [HeatmapCellEntity] — risk tiles from `GET /risk/heatmap`, trusted for the
 *    response's `ttlSeconds` when offline;
 *  - [CachedRouteEntity] — the last successful `POST /route/safe` response (one row);
 *  - [PendingHazardEntity] — an outbox of hazard reports made offline, flushed on
 *    reconnect (deduped server-side via `clientId`).
 *
 * It is a **cache**, never a source of truth — the backend owns all scoring, routing and
 * hazard validation; the app only replays what the backend previously said. That's why
 * migrations are destructive: losing the cache costs one re-fetch, nothing more.
 */
@Database(
    entities = [
        HeatmapCellEntity::class,
        CachedRouteEntity::class,
        PendingHazardEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class SafePathDatabase : RoomDatabase() {

    abstract fun heatmapCellDao(): HeatmapCellDao
    abstract fun routeCacheDao(): RouteCacheDao
    abstract fun pendingHazardDao(): PendingHazardDao

    companion object {
        private const val DB_NAME = "safepath.db"

        @Volatile
        private var instance: SafePathDatabase? = null

        /** Process-wide singleton (Room instances are expensive; one is plenty). */
        fun getInstance(context: Context): SafePathDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SafePathDatabase::class.java,
                    DB_NAME,
                )
                    // Cache-only data: on a schema bump just rebuild instead of migrating.
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { instance = it }
            }
    }
}
