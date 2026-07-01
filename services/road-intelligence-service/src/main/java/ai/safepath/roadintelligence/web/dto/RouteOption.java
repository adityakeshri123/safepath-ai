package ai.safepath.roadintelligence.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * One candidate route in a {@link SafeRouteResponse}. See 04-api-spec.md §3.
 *
 * <p>{@code riskSegments} and {@code recommended} are optional per route: the "Fastest"
 * route carries its risky-segment breakdown; the "Safest" route is flagged
 * {@code recommended: true}.</p>
 *
 * @param label     human label, e.g. "Fastest" / "Safest"
 * @param polyline  encoded polyline string
 * @param riskScore aggregated 0–10 risk along the route
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RouteOption(
        String id,
        String label,
        String polyline,
        int etaMinutes,
        double distanceKm,
        double riskScore,
        List<RiskSegment> riskSegments,
        Boolean recommended
) {
}
