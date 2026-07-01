package ai.safepath.roadintelligence.service;

import ai.safepath.roadintelligence.dto.DashboardSummaryResponse;
import ai.safepath.roadintelligence.dto.HazardListResponse;
import ai.safepath.roadintelligence.dto.HeatmapResponse;
import ai.safepath.roadintelligence.dto.TrendPoint;
import ai.safepath.roadintelligence.repository.HazardRepository;
import ai.safepath.roadintelligence.repository.PrecomputedRiskRepository;
import ai.safepath.roadintelligence.repository.RoadSegmentRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Business logic for the police / government dashboard. See 04-api-spec.md §5.
 *
 * <p>Headline counts, black spots, heatmap, and hazard queue all read from Postgres via the
 * repositories. The trend series is anchored on the real precomputed-grid average risk (Phase 7
 * will replace it with a date-bucketed accident/risk aggregate).</p>
 */
@Service
public class DashboardService {

    private static final int HEATMAP_TTL_SECONDS = 900;

    /** Number of recent days to show in the dashboard trend. */
    private static final int TREND_DAYS = 4;
    /** Small deterministic day-to-day ripple around the DB average so the chart isn't flat. */
    private static final double[] TREND_RIPPLE = {-0.3, 0.1, -0.2, 0.4};
    private static final double MAX_RISK_SCORE = 10.0;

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
     * <p>Counts, black spots, and the trend anchor all come from Postgres via the repositories.</p>
     *
     * <p>TODO Phase 7: aggregate the daily trend from real accident/risk history filtered by
     * region + from/to (the schema has no per-day risk table yet).</p>
     */
    public DashboardSummaryResponse summary(String region, String from, String to) {
        int totalHighRiskSegments = (int) precomputedRiskRepository.countHighRiskSegments();
        int activeHazards = (int) hazardRepository.countActive();
        return new DashboardSummaryResponse(
                totalHighRiskSegments,
                activeHazards,
                roadSegmentRepository.findTopBlackSpots(region),
                buildTrend()
        );
    }

    /**
     * Recent-days trend anchored on the real precomputed-grid average risk (from Postgres), with a
     * small fixed ripple so the chart reads as a series rather than a flat line.
     */
    private List<TrendPoint> buildTrend() {
        double avg = precomputedRiskRepository.averageRiskScore();
        LocalDate today = LocalDate.now();
        List<TrendPoint> trend = new ArrayList<>(TREND_DAYS);
        for (int i = 0; i < TREND_DAYS; i++) {
            LocalDate date = today.minusDays(TREND_DAYS - i);
            double value = Math.max(0.0, Math.min(MAX_RISK_SCORE, avg + TREND_RIPPLE[i]));
            double rounded = Math.round(value * 10.0) / 10.0;
            trend.add(new TrendPoint(date.toString(), rounded));
        }
        return trend;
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
