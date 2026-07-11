package ai.safepath.roadintelligence.dto;

import ai.safepath.roadintelligence.domain.FactorCode;
import ai.safepath.roadintelligence.domain.RiskLevel;

import java.util.List;

/**
 * One H3 cell in a heatmap tile. See 04-api-spec.md §2.
 *
 * @param h3        H3 cell index
 * @param riskScore 0–10
 * @param riskLevel low | medium | high
 * @param factors   top-N factor codes for this cell (same fixed vocabulary as
 *                  {@link RiskResult#factors()}); optional — may be empty. Lets the app
 *                  explain a cached cell offline with on-device Gemma, without a live
 *                  {@code /risk/score} call.
 */
public record HeatmapCell(
        String h3,
        double riskScore,
        RiskLevel riskLevel,
        List<FactorCode> factors
) {
}
