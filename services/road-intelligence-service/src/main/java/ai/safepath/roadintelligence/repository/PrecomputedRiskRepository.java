package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.dto.HeatmapCell;

import java.util.List;

/**
 * Data-access contract for precomputed risk tiles (the heatmap grid). See 04-api-spec.md
 * §2, §5.
 *
 * <p>Phase 0: backed by an in-memory store ({@link InMemoryPrecomputedRiskRepository})
 * returning the same canned tiles as before. Later phases replace it with precomputed H3
 * tiles served from Postgres/PostGIS + cache.</p>
 */
public interface PrecomputedRiskRepository {

    /**
     * Precomputed heatmap cells for the current map viewport.
     *
     * @param bbox {minLng},{minLat},{maxLng},{maxLat} (may be null — lenient in Phase 0)
     * @param time ISO timestamp of the viewport (may be null)
     */
    List<HeatmapCell> findViewportCells(String bbox, String time);

    /**
     * Wide-area precomputed heatmap cells for a dashboard region.
     *
     * @param region region id (may be null — lenient in Phase 0)
     */
    List<HeatmapCell> findRegionCells(String region);

    /** Number of tiles currently classified as high risk (for dashboard counts). */
    long countHighRiskSegments();
}
