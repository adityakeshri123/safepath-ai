package ai.safepath.roadintelligence.web.dto;

/**
 * {@code 201} response for a created hazard. See 04-api-spec.md §4.
 *
 * @param status typically "active"
 */
public record HazardCreatedResponse(
        String id,
        String status
) {
}
