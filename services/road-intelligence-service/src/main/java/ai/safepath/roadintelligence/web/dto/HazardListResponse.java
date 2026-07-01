package ai.safepath.roadintelligence.web.dto;

import java.util.List;

/**
 * Response for {@code GET /api/v1/hazards} and {@code GET /api/v1/dashboard/hazards}.
 * See 04-api-spec.md §4, §5.
 */
public record HazardListResponse(
        List<Hazard> hazards
) {
}
