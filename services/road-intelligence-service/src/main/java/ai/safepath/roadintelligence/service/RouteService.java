package ai.safepath.roadintelligence.service;

import ai.safepath.roadintelligence.domain.RiskLevel;
import ai.safepath.roadintelligence.dto.RiskSegment;
import ai.safepath.roadintelligence.dto.RouteOption;
import ai.safepath.roadintelligence.dto.SafeRouteRequest;
import ai.safepath.roadintelligence.dto.SafeRouteResponse;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Business logic for the safer-route endpoint. See 04-api-spec.md §3.
 *
 * <p><b>Phase 0 MOCK:</b> returns a "Fastest" candidate and a recommended "Safest" candidate
 * with canned polylines/scores matching the contract.</p>
 */
@Service
public class RouteService {

    /**
     * Candidate routes with cumulative risk + a recommendation.
     *
     * <p>TODO Phase 1: call Google Directions (alternatives=true) for candidate routes, score
     * each polyline via AiServiceClient.predict, aggregate per-route risk, and flag the
     * recommendation based on the requested preference — instead of canned routes.</p>
     */
    public SafeRouteResponse safe(SafeRouteRequest request) {
        RouteOption fastest = new RouteOption(
                "route_fast",
                "Fastest",
                "encoded_polyline_string_fast",
                24,
                11.2,
                6.8,
                List.of(new RiskSegment("encoded_polyline_segment_high", RiskLevel.HIGH)),
                null
        );
        RouteOption safest = new RouteOption(
                "route_safe",
                "Safest",
                "encoded_polyline_string_safe",
                29,
                12.9,
                3.1,
                null,
                true
        );
        return new SafeRouteResponse(List.of(fastest, safest));
    }
}
