package ai.safepath.roadintelligence.web.dto;

import ai.safepath.roadintelligence.domain.RiskLevel;

/**
 * A risky stretch along a route, for highlighting on the map. See 04-api-spec.md §3.
 */
public record RiskSegment(
        String polyline,
        RiskLevel riskLevel
) {
}
