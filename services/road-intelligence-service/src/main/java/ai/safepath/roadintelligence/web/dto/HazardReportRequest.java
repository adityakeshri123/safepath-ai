package ai.safepath.roadintelligence.web.dto;

import ai.safepath.roadintelligence.domain.HazardType;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotNull;

/**
 * Request body for {@code POST /api/v1/hazards}. See 04-api-spec.md §4.
 *
 * @param type       waterlogging | pothole | accident | construction | poor_visibility | other
 * @param reportedAt ISO timestamp the report was made
 * @param clientId   device UUID, used for offline-sync dedupe
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HazardReportRequest(
        @NotNull Double lat,
        @NotNull Double lng,
        @NotNull HazardType type,
        String description,
        String reportedAt,
        String clientId
) {
}
