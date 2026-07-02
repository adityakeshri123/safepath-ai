package ai.safepath.app.data.local

import ai.safepath.app.data.ReportHazardRequest
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * One hazard report the driver made while offline, queued for later sync (Phase 5).
 *
 * This is a plain outbox: the row is the exact `POST /api/v1/hazards` body (including the
 * original `reportedAt` and the device's stable `clientId`, which the backend uses for
 * offline-sync dedupe). Rows are deleted only after the backend accepts them; a network
 * failure keeps them queued for the next attempt.
 */
@Entity(tableName = "pending_hazards")
data class PendingHazardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Wire hazard type from the fixed vocabulary (waterlogging | pothole | ...). */
    val type: String,
    val description: String?,
    val lat: Double,
    val lng: Double,
    /** ISO-8601 instant the driver made the report (NOT when it finally synced). */
    val reportedAt: String?,
    /** Stable per-device UUID for backend dedupe (contract `clientId`). */
    val clientId: String?,
) {
    /** The exact request body to replay on sync. */
    fun toRequest(): ReportHazardRequest = ReportHazardRequest(
        lat = lat,
        lng = lng,
        type = type,
        description = description,
        reportedAt = reportedAt,
        clientId = clientId,
    )
}

/** Room DAO for the offline hazard-report outbox. */
@Dao
interface PendingHazardDao {

    @Insert
    suspend fun insert(report: PendingHazardEntity)

    /** All queued reports, oldest first (sync replays them in the order they were made). */
    @Query("SELECT * FROM pending_hazards ORDER BY id")
    suspend fun getAll(): List<PendingHazardEntity>

    @Query("DELETE FROM pending_hazards WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** Live queue size for the subtle "N reports queued" indicator in the UI. */
    @Query("SELECT COUNT(*) FROM pending_hazards")
    fun observeCount(): Flow<Int>
}
