package ai.safepath.app.data.local

import ai.safepath.app.data.HeatmapCell
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * One cached heatmap cell from `GET /api/v1/risk/heatmap` (offline-first, Phase 5).
 *
 * The cache is written on every successful fetch and read only when the network fails, so
 * the map keeps its 🟢🟡🔴 overlay in airplane mode. Freshness follows the contract: the
 * response's `ttlSeconds` says how long a tile may be trusted offline, anchored at
 * [fetchedAtEpochMs] (the response's `generatedAt` when parseable, else receive time).
 * The app still does NO scoring — these are the backend's numbers, stored verbatim.
 */
@Entity(tableName = "heatmap_cells")
data class HeatmapCellEntity(
    /** H3 cell index — the natural key; a re-fetch of the same cell replaces the row. */
    @PrimaryKey val h3: String,
    val riskScore: Double,
    /** Wire risk level string (low | medium | high) exactly as the backend sent it. */
    val riskLevel: String?,
    /**
     * The cell's top-N factor codes, `;`-joined into one string (Room can't store a
     * `List<String>` directly, and `;` matches the backend's own join). Null/blank when the
     * backend sent no factors. Kept so on-device Gemma can EXPLAIN this cell OFFLINE — see
     * [toCell] which splits it back to the DTO's `factors` list.
     */
    val factors: String? = null,
    /** Epoch millis the cell's data was generated/fetched (anchor for the TTL). */
    val fetchedAtEpochMs: Long,
    /** The response's `ttlSeconds` — how long to trust this cell offline. */
    val ttlSeconds: Long,
) {
    /** True once the backend-declared TTL has elapsed (cached data is stale). */
    fun isExpired(nowEpochMs: Long): Boolean =
        nowEpochMs > fetchedAtEpochMs + ttlSeconds * 1000

    /** Back to the wire DTO the rest of the app renders (splitting `factors` back to a list). */
    fun toCell(): HeatmapCell = HeatmapCell(
        h3 = h3,
        riskScore = riskScore,
        riskLevelRaw = riskLevel,
        factors = factors?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
    )
}

/** Room DAO for the offline heatmap-cell cache. */
@Dao
interface HeatmapCellDao {

    /** Insert-or-replace the freshly fetched cells (keyed by H3 index). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(cells: List<HeatmapCellEntity>)

    /**
     * Every cached cell. Deliberately NOT filtered by bbox: offline we'd rather draw
     * everything we know (the map clips off-screen geometry) than miss the corridor the
     * driver is on. City-scale cell counts stay small.
     */
    @Query("SELECT * FROM heatmap_cells")
    suspend fun getAll(): List<HeatmapCellEntity>

    /** Housekeeping: drop cells fetched before [beforeEpochMs] so the cache can't grow forever. */
    @Query("DELETE FROM heatmap_cells WHERE fetchedAtEpochMs < :beforeEpochMs")
    suspend fun purgeOlderThan(beforeEpochMs: Long)
}
