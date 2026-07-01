package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.domain.RiskLevel;
import ai.safepath.roadintelligence.dto.HeatmapCell;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * In-memory {@link PrecomputedRiskRepository} returning the same canned Bengaluru-corridor
 * tiles the mock served before (Silk Board / Marathahalli neighbourhood).
 *
 * <p>TODO Phase 1/3: replace with Spring Data JPA over PostGIS — serve precomputed H3 tiles
 * (ai-service POST /predict/heatmap) filtered by bbox+time and cached.</p>
 */
@Repository
public class InMemoryPrecomputedRiskRepository implements PrecomputedRiskRepository {

    // Canned Bengaluru-corridor cells (Silk Board / Marathahalli neighbourhood).
    private static final List<HeatmapCell> VIEWPORT_CELLS = List.of(
            new HeatmapCell("8c2a100d2a3ff", 7.2, RiskLevel.HIGH),
            new HeatmapCell("8c2a100d2a1ff", 4.6, RiskLevel.MEDIUM),
            new HeatmapCell("8c2a100d2b5ff", 2.3, RiskLevel.LOW)
    );

    // Wider-area cells for the dashboard heatmap.
    private static final List<HeatmapCell> REGION_CELLS = List.of(
            new HeatmapCell("8c2a100d2a3ff", 9.4, RiskLevel.HIGH),
            new HeatmapCell("8c2a100d2a1ff", 6.7, RiskLevel.MEDIUM),
            new HeatmapCell("8c2a100d2b5ff", 3.0, RiskLevel.LOW),
            new HeatmapCell("8c2a100d2c7ff", 5.5, RiskLevel.MEDIUM)
    );

    @Override
    public List<HeatmapCell> findViewportCells(String bbox, String time) {
        // Phase 0: bbox/time are accepted but ignored; return the canned viewport tiles.
        return VIEWPORT_CELLS;
    }

    @Override
    public List<HeatmapCell> findRegionCells(String region) {
        // Phase 0: region is accepted but ignored; return the canned wide-area tiles.
        return REGION_CELLS;
    }

    @Override
    public long countHighRiskSegments() {
        // TODO Phase 1/3: real count from PostGIS. Keep the canned headline figure for now.
        return 128;
    }
}
