package ai.safepath.roadintelligence.web.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * Request body for {@code POST /api/v1/route/safe}. See 04-api-spec.md §3.
 *
 * @param preference fastest | safest | balanced
 */
public record SafeRouteRequest(
        @NotNull @Valid Point origin,
        @NotNull @Valid Point destination,
        @Valid RequestContext context,
        String preference
) {
}
