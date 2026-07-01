package ai.safepath.roadintelligence.web.dto;

import java.util.List;

/**
 * Response body for {@code POST /api/v1/risk/score}. See 04-api-spec.md §1.
 */
public record RiskScoreResponse(
        List<RiskResult> results
) {
}
