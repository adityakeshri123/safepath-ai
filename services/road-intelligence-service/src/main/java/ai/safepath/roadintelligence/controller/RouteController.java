package ai.safepath.roadintelligence.controller;

import ai.safepath.roadintelligence.dto.SafeRouteRequest;
import ai.safepath.roadintelligence.dto.SafeRouteResponse;
import ai.safepath.roadintelligence.service.RouteService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Safer-route endpoint. See 04-api-spec.md §3.
 *
 * <p>Thin controller: delegates to {@link RouteService}. All business logic lives there.</p>
 */
@RestController
@RequestMapping("/api/v1/route")
public class RouteController {

    private final RouteService routeService;

    public RouteController(RouteService routeService) {
        this.routeService = routeService;
    }

    /** {@code POST /api/v1/route/safe} — candidate routes with cumulative risk + a recommendation. */
    @PostMapping("/safe")
    public SafeRouteResponse safe(@Valid @RequestBody SafeRouteRequest request) {
        return routeService.safe(request);
    }
}
