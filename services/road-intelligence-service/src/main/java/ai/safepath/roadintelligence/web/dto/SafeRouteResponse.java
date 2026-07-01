package ai.safepath.roadintelligence.web.dto;

import java.util.List;

/**
 * Response for {@code POST /api/v1/route/safe}. See 04-api-spec.md §3.
 */
public record SafeRouteResponse(
        List<RouteOption> routes
) {
}
