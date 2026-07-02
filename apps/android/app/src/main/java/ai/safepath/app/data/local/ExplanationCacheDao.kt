package ai.safepath.app.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * The last **Gemma-generated wording** for one H3 cell (Phase 6, demo prep).
 *
 * Cached so a repeat "Why?" on a known cell shows + speaks instantly (Gemma can take a
 * few seconds cold — never acceptable on stage). ONLY the sentence is stored: the numeric
 * `riskScore`/`riskLevel`/factors always come live from the backend, and live Gemma output
 * replaces this row whenever it finishes. See [ai.safepath.app.ai.ExplanationStore].
 */
@Entity(tableName = "cached_explanations")
data class CachedExplanationEntity(
    /** H3 cell index the wording was generated for — the natural key. */
    @PrimaryKey val h3: String,
    /** The generated sentence, verbatim (shown on the sheet and spoken via TTS). */
    val text: String,
    /** True when Gemma produced [text] (restores the "explained by Gemma" badge). */
    val fromGemma: Boolean,
    val savedAtEpochMs: Long,
)

/** Room DAO for the per-cell explanation-wording cache. */
@Dao
interface ExplanationCacheDao {

    /** Insert-or-replace the cell's wording (a newer generation wins). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CachedExplanationEntity)

    /** The saved wording for [h3], or null if this cell was never explained. */
    @Query("SELECT * FROM cached_explanations WHERE h3 = :h3")
    suspend fun get(h3: String): CachedExplanationEntity?
}
