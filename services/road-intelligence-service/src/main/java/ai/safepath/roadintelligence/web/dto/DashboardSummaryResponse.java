package ai.safepath.roadintelligence.web.dto;

import java.util.List;

/**
 * Response for {@code GET /api/v1/dashboard/summary}. See 04-api-spec.md §5.
 */
public record DashboardSummaryResponse(
        int totalHighRiskSegments,
        int activeHazards,
        List<BlackSpot> topBlackSpots,
        List<TrendPoint> trend
) {
}
