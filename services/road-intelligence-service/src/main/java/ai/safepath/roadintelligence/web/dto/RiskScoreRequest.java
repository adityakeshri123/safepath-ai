package ai.safepath.roadintelligence.web.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

/**
 * Request body for {@code POST /api/v1/risk/score}. See 04-api-spec.md §1.
 */
public record RiskScoreRequest(
        @NotEmpty @Valid List<Point> points,
        @Valid RequestContext context
) {
}
