package ai.safepath.roadintelligence.web;

import ai.safepath.roadintelligence.domain.HazardType;
import ai.safepath.roadintelligence.domain.RiskLevel;
import ai.safepath.roadintelligence.web.dto.BlackSpot;
import ai.safepath.roadintelligence.web.dto.DashboardSummaryResponse;
import ai.safepath.roadintelligence.web.dto.Hazard;
import ai.safepath.roadintelligence.web.dto.HazardListResponse;
import ai.safepath.roadintelligence.web.dto.HeatmapCell;
import ai.safepath.roadintelligence.web.dto.HeatmapResponse;
import ai.safepath.roadintelligence.web.dto.TrendPoint;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Police / government dashboard endpoints. See 04-api-spec.md §5.
 *
 * <p><b>Phase 0 MOCK:</b> returns canned summary/heatmap/hazard-queue data matching the
 * contract.</p>
 */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

    /**
     * {@code GET /api/v1/dashboard/summary} — headline stats + black spots + trend.
     *
     * <p>TODO Phase 1/3: aggregate from the DB (segments, hazards, precomputed tiles)
     * filtered by region + from/to instead of returning canned figures.</p>
     */
    @GetMapping("/summary")
    public DashboardSummaryResponse summary(
            @RequestParam(required = false) String region,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return new DashboardSummaryResponse(
                128,
                17,
                List.of(
                        new BlackSpot("seg_9", "Silk Board Junction", 9.4, 212),
                        new BlackSpot("seg_14", "Marathahalli Bridge", 8.9, 176),
                        new BlackSpot("seg_21", "Bellandur ORR", 8.1, 143)
                ),
                List.of(
                        new TrendPoint("2026-06-25", 5.2),
                        new TrendPoint("2026-06-26", 5.6),
                        new TrendPoint("2026-06-27", 5.1),
                        new TrendPoint("2026-06-28", 6.0)
                )
        );
    }

    /**
     * {@code GET /api/v1/dashboard/heatmap} — same shape as risk heatmap, wider area.
     *
     * <p>TODO Phase 1/3: serve wide-area precomputed tiles for the region instead of canned
     * cells.</p>
     */
    @GetMapping("/heatmap")
    public HeatmapResponse heatmap(@RequestParam(required = false) String region) {
        List<HeatmapCell> cells = List.of(
                new HeatmapCell("8c2a100d2a3ff", 9.4, RiskLevel.HIGH),
                new HeatmapCell("8c2a100d2a1ff", 6.7, RiskLevel.MEDIUM),
                new HeatmapCell("8c2a100d2b5ff", 3.0, RiskLevel.LOW),
                new HeatmapCell("8c2a100d2c7ff", 5.5, RiskLevel.MEDIUM)
        );
        return new HeatmapResponse(cells, OffsetDateTime.now().toString(), 900);
    }

    /**
     * {@code GET /api/v1/dashboard/hazards} — hazard queue for triage.
     *
     * @param status filter, defaults to "active"
     *
     * <p>TODO Phase 1: query the hazards table filtered by status instead of canned data.</p>
     */
    @GetMapping("/hazards")
    public HazardListResponse hazards(
            @RequestParam(required = false, defaultValue = "active") String status) {
        List<Hazard> hazards = List.of(
                new Hazard("hz_1", 12.97, 77.59, HazardType.WATERLOGGING, 4, "active"),
                new Hazard("hz_2", 12.9352, 77.6245, HazardType.POTHOLE, 2, "active"),
                new Hazard("hz_3", 12.9121, 77.6446, HazardType.CONSTRUCTION, 7, "active")
        );
        return new HazardListResponse(hazards);
    }
}
