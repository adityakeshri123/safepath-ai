package ai.safepath.app.ai

import ai.safepath.app.data.local.CachedExplanationEntity
import ai.safepath.app.data.local.ExplanationCacheDao
import ai.safepath.app.data.local.SafePathDatabase
import ai.safepath.app.ui.map.H3Decoder
import android.content.Context

/**
 * Room-backed store of the last **Gemma-generated wording** per H3 cell, plus one
 * built-in canned entry for the Silk Board demo zone (Phase 6, demo prep).
 *
 * ## What is (and is not) cached
 * ONLY natural-language wording. The numeric `riskScore` / `riskLevel` / factors always
 * come live from the backend (`POST /api/v1/risk/score`) — this store never fakes, stores
 * or replays a score. Its single job is stage-latency insurance: when an explanation is
 * requested for a cell that already has one, the saved sentence shows on the sheet (and
 * is spoken) instantly, while live scoring + Gemma still run and take over when ready.
 *
 * ## The canned Silk Board entry — a clearly-scoped DEMO FALLBACK
 * [SILK_BOARD_CANNED_TEXT] ships in the APK so a totally fresh install (no Gemma bundle
 * pushed, no prior runs) still shows/speaks a polished explanation for the demo segment
 * with zero latency. It is keyed to the Silk Board junction's H3 cell + immediate
 * neighbours only; every other cell always goes through the live path. Live Gemma output
 * replaces it the moment it is available (and is then persisted, superseding the canned
 * text on the next request).
 */
class ExplanationStore(private val dao: ExplanationCacheDao) {

    /** Convenience wiring used by the app: the shared Room database's DAO. */
    constructor(context: Context) : this(
        SafePathDatabase.getInstance(context).explanationCacheDao(),
    )

    /** A saved wording. [fromGemma] restores the "explained by Gemma" badge on the sheet. */
    data class CachedExplanation(val text: String, val fromGemma: Boolean)

    /**
     * Saved wording for [h3]: previously generated Gemma text first, else the built-in
     * canned demo entry, else null (the caller then has only the live path).
     */
    suspend fun get(h3: String?): CachedExplanation? {
        if (h3.isNullOrBlank()) return null
        val raw = dao.get(h3)?.let { CachedExplanation(text = it.text, fromGemma = it.fromGemma) }
            ?: cannedByCell[h3]
            ?: return null
        // Re-apply the spoken-length ceiling so wording cached before the cap was added
        // (or any over-long canned entry) is still shortened for the sheet + TTS.
        return raw.copy(text = GemmaExplainer.clampWords(raw.text, GemmaExplainer.MAX_WORDS))
    }

    /**
     * Persist [explanation] as the cell's wording for instant replay next time. Only real
     * GEMMA output is saved — template sentences are recomputable in microseconds and
     * would only evict better text.
     */
    suspend fun save(h3: String?, explanation: GemmaExplainer.Explanation) {
        if (h3.isNullOrBlank() || explanation.source != GemmaExplainer.Source.GEMMA) return
        dao.upsert(
            CachedExplanationEntity(
                h3 = h3,
                text = explanation.text,
                fromGemma = true,
                savedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }

    /**
     * The canned demo wording keyed by the Silk Board junction's H3 cell + its immediate
     * neighbours (so whichever corridor cell trips the proximity trigger first still hits
     * it). Computed lazily — keying needs the native H3 lib.
     */
    private val cannedByCell: Map<String, CachedExplanation> by lazy {
        H3Decoder.cellsAround(SILK_BOARD_LAT, SILK_BOARD_LNG, HEATMAP_H3_RESOLUTION)
            .associateWith { CachedExplanation(text = SILK_BOARD_CANNED_TEXT, fromGemma = false) }
    }

    companion object {
        /** Silk Board Junction — the locked demo red zone (docs/06-demo-and-pitch.md). */
        private const val SILK_BOARD_LAT = 12.9172
        private const val SILK_BOARD_LNG = 77.6238

        /**
         * H3 resolution of the backend heatmap — mirrors `H3_RESOLUTION = 8` in
         * `services/ai-service/training/precompute.py`. Used ONLY to key the canned demo
         * entry; the app still never buckets points into cells for scoring.
         */
        private const val HEATMAP_H3_RESOLUTION = 8

        /**
         * DEMO FALLBACK, clearly scoped: built-in wording for the Silk Board zone only.
         * Live scoring still runs and live Gemma text takes over when available — the
         * score itself is NEVER faked; only this wording is pre-cached. The sentence
         * matches the zone's real top factors in the seeded dataset
         * (`accident_blackspot`, `junction`, `heavy_truck_traffic`).
         */
        const val SILK_BOARD_CANNED_TEXT =
            "High-risk zone ahead — Silk Board Junction, a known accident black spot " +
                "with heavy truck traffic. Slow down and stay alert."
    }
}
