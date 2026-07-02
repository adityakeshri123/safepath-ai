package ai.safepath.roadintelligence.dto;

import ai.safepath.roadintelligence.domain.HazardType;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Request body for {@code POST /api/v1/hazards}. See 04-api-spec.md §4.
 *
 * @param type       waterlogging | pothole | accident | construction | poor_visibility | other
 * @param reportedAt ISO timestamp the report was made
 * @param clientId   device UUID, used for offline-sync dedupe — a retried POST with the same
 *                   (clientId, reportedAt, type) is treated as the same report (no duplicate)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HazardReportRequest(
        @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double lat,
        @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double lng,
        @NotNull HazardType type,
        String description,
        String reportedAt,
        String clientId
) {
}
