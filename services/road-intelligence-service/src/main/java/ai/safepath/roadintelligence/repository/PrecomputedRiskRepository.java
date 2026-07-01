package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.dto.HeatmapCell;

import java.util.List;

/**
 * Data-access contract for precomputed risk tiles (the heatmap grid). See 04-api-spec.md
 * §2, §5.
 *
 * <p>Backed by Postgres via {@code JpaPrecomputedRiskRepository} (Spring Data JPA over the
 * {@code precomputed_risk} table), collapsing the segment × time-bucket grid to one cell per H3.</p>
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

    /**
     * Mean base risk across the precomputed grid (0–10), used as the dashboard trend anchor.
     * Returns 0.0 when there is no precomputed data.
     */
    double averageRiskScore();
}
