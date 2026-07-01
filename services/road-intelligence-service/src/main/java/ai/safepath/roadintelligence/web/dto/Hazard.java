package ai.safepath.roadintelligence.web.dto;

import ai.safepath.roadintelligence.domain.HazardType;

/**
 * An active community hazard, as returned by the hazard-listing endpoints.
 * See 04-api-spec.md §4, §5.
 *
 * @param status typically "active"
 */
public record Hazard(
        String id,
        double lat,
        double lng,
        HazardType type,
        int votes,
        String status
) {
}
