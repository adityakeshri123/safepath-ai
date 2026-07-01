package ai.safepath.roadintelligence.web.dto;

/**
 * Response for {@code POST /api/v1/hazards/{id}/vote}. Returns the updated vote tally.
 * See 04-api-spec.md §4.
 *
 * @param status typically "active"
 */
public record HazardVoteResponse(
        String id,
        int votes,
        String status
) {
}
