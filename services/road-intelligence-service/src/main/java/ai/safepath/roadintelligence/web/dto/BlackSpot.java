package ai.safepath.roadintelligence.web.dto;

/**
 * A high-risk "black spot" in the dashboard summary. See 04-api-spec.md §5.
 *
 * @param riskScore 0–10
 * @param accidents historical accident count for the spot
 */
public record BlackSpot(
        String id,
        String name,
        double riskScore,
        int accidents
) {
}
