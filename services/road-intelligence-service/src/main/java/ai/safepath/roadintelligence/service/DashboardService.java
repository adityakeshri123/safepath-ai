package ai.safepath.roadintelligence.service;

import ai.safepath.roadintelligence.dto.DashboardSummaryResponse;
import ai.safepath.roadintelligence.dto.HazardListResponse;
import ai.safepath.roadintelligence.dto.HeatmapResponse;
import ai.safepath.roadintelligence.dto.TrendPoint;
import ai.safepath.roadintelligence.repository.HazardRepository;
import ai.safepath.roadintelligence.repository.PrecomputedRiskRepository;
import ai.safepath.roadintelligence.repository.RoadSegmentRepository;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Business logic for the police / government dashboard. See 04-api-spec.md §5.
 *
 * <p><b>Phase 0 MOCK:</b> headline counts and heatmap read from the repositories where
 * natural; the trend series stays canned with a TODO.</p>
 */
@Service
public class DashboardService {

    private static final int HEATMAP_TTL_SECONDS = 900;

    private final RoadSegmentRepository roadSegmentRepository;
    private final PrecomputedRiskRepository precomputedRiskRepository;
    private final HazardRepository hazardRepository;

    public DashboardService(RoadSegmentRepository roadSegmentRepository,
                            PrecomputedRiskRepository precomputedRiskRepository,
                            HazardRepository hazardRepository) {
        this.roadSegmentRepository = roadSegmentRepository;
        this.precomputedRiskRepository = precomputedRiskRepository;
        this.hazardRepository = hazardRepository;
    }

    /**
     * Headline stats + black spots + trend for a region/time window.
     *
     * <p>Counts and black spots come from the repositories; the trend series stays canned.</p>
     *
     * <p>TODO Phase 1/3: aggregate the trend from the DB filtered by region + from/to.</p>
     */
    public DashboardSummaryResponse summary(String region, String from, String to) {
        int totalHighRiskSegments = (int) precomputedRiskRepository.countHighRiskSegments();
        int activeHazards = (int) hazardRepository.countActive();
        return new DashboardSummaryResponse(
                totalHighRiskSegments,
                activeHazards,
                roadSegmentRepository.findTopBlackSpots(region),
                // TODO Phase 1/3: aggregate the daily trend from the DB instead of canned points.
                List.of(
                        new TrendPoint("2026-06-25", 5.2),
                        new TrendPoint("2026-06-26", 5.6),
                        new TrendPoint("2026-06-27", 5.1),
                        new TrendPoint("2026-06-28", 6.0)
                )
        );
    }

    /**
     * Wide-area heatmap for a region — same shape as the risk heatmap.
     *
     * <p>TODO Phase 1/3: serve wide-area precomputed tiles for the region.</p>
     */
    public HeatmapResponse heatmap(String region) {
        return new HeatmapResponse(
                precomputedRiskRepository.findRegionCells(region),
                OffsetDateTime.now().toString(),
                HEATMAP_TTL_SECONDS
        );
    }

    /**
     * Hazard triage queue filtered by status.
     *
     * <p>TODO Phase 1: paginate the queue for large regions.</p>
     */
    public HazardListResponse hazards(String status) {
        return new HazardListResponse(hazardRepository.findByStatus(status));
    }
}
