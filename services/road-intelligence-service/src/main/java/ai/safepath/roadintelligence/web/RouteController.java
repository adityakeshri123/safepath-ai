package ai.safepath.roadintelligence.web;

import ai.safepath.roadintelligence.domain.RiskLevel;
import ai.safepath.roadintelligence.web.dto.RiskSegment;
import ai.safepath.roadintelligence.web.dto.RouteOption;
import ai.safepath.roadintelligence.web.dto.SafeRouteRequest;
import ai.safepath.roadintelligence.web.dto.SafeRouteResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Safer-route endpoint. See 04-api-spec.md §3.
 *
 * <p><b>Phase 0 MOCK:</b> returns a "Fastest" candidate and a recommended "Safest"
 * candidate with canned polylines/scores matching the contract.</p>
 */
@RestController
@RequestMapping("/api/v1/route")
public class RouteController {

    /**
     * {@code POST /api/v1/route/safe} — candidate routes with cumulative risk + a
     * recommendation.
     *
     * <p>TODO Phase 1: call Google Directions (alternatives=true) for candidate routes,
     * score each polyline via AiServiceClient.predict, aggregate per-route risk, and flag
     * the recommendation based on the requested preference — instead of canned routes.</p>
     */
    @PostMapping("/safe")
    public SafeRouteResponse safe(@Valid @RequestBody SafeRouteRequest request) {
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
