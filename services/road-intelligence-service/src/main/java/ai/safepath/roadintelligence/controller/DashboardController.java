package ai.safepath.roadintelligence.controller;

import ai.safepath.roadintelligence.dto.DashboardSummaryResponse;
import ai.safepath.roadintelligence.dto.HazardListResponse;
import ai.safepath.roadintelligence.dto.HeatmapResponse;
import ai.safepath.roadintelligence.service.DashboardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Police / government dashboard endpoints. See 04-api-spec.md §5.
 *
 * <p>Thin controller: delegates to {@link DashboardService}. All business logic lives there.</p>
 */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

    private final DashboardService dashboardService;

    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    /** {@code GET /api/v1/dashboard/summary} — headline stats + black spots + trend. */
    @GetMapping("/summary")
    public DashboardSummaryResponse summary(
            @RequestParam(required = false) String region,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return dashboardService.summary(region, from, to);
    }

    /** {@code GET /api/v1/dashboard/heatmap} — same shape as risk heatmap, wider area. */
    @GetMapping("/heatmap")
    public HeatmapResponse heatmap(@RequestParam(required = false) String region) {
        return dashboardService.heatmap(region);
    }

    /**
     * {@code GET /api/v1/dashboard/hazards} — hazard queue for triage.
     *
     * @param status filter, defaults to "active"
     */
    @GetMapping("/hazards")
    public HazardListResponse hazards(
            @RequestParam(required = false, defaultValue = "active") String status) {
        return dashboardService.hazards(status);
    }
}
