package ai.safepath.roadintelligence.web.dto;

/**
 * One day in the dashboard risk trend series. See 04-api-spec.md §5.
 *
 * @param date    ISO date (yyyy-MM-dd)
 * @param avgRisk average risk 0–10 for that day
 */
public record TrendPoint(
        String date,
        double avgRisk
) {
}
