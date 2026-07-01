package ai.safepath.roadintelligence.client;

import ai.safepath.roadintelligence.dto.Point;
import ai.safepath.roadintelligence.dto.RequestContext;

import java.util.List;

/**
 * Wire request for the ai-service {@code POST /predict} endpoint. See 07-risk-engine.md.
 *
 * <p>Deliberately a dedicated client DTO (not the public {@code RiskScoreRequest}) so the
 * internal ai-service contract can evolve independently of the public {@code /api/v1} contract.
 * The body shape — {@code points} + {@code context} — matches doc 07. We reuse {@link Point}
 * and {@link RequestContext} because their JSON field names already match what the ai-service
 * expects ({@code id/lat/lng} and {@code timestamp/weather/trafficDensity}).</p>
 *
 * @param points  points/segments to score
 * @param context live scoring context (may be null)
 */
public record AiPredictRequest(
        List<Point> points,
        RequestContext context
) {
}
