package ai.safepath.roadintelligence.web.dto;

import ai.safepath.roadintelligence.domain.RiskLevel;

/**
 * One H3 cell in a heatmap tile. See 04-api-spec.md §2.
 *
 * @param h3        H3 cell index
 * @param riskScore 0–10
 * @param riskLevel low | medium | high
 */
public record HeatmapCell(
        String h3,
        double riskScore,
        RiskLevel riskLevel
) {
}
