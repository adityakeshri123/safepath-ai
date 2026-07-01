package ai.safepath.roadintelligence.controller;

import ai.safepath.roadintelligence.dto.HeatmapResponse;
import ai.safepath.roadintelligence.dto.RiskScoreRequest;
import ai.safepath.roadintelligence.dto.RiskScoreResponse;
import ai.safepath.roadintelligence.service.RiskService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Risk scoring + heatmap endpoints. See 04-api-spec.md §1, §2.
 *
 * <p>Thin controller: delegates to {@link RiskService}. All business logic lives there.</p>
 */
@RestController
@RequestMapping("/api/v1/risk")
public class RiskController {

    private final RiskService riskService;

    public RiskController(RiskService riskService) {
        this.riskService = riskService;
    }

    /** {@code POST /api/v1/risk/score} — score one or more points/segments. */
    @PostMapping("/score")
    public RiskScoreResponse score(@Valid @RequestBody RiskScoreRequest request) {
        return riskService.score(request);
    }

    /**
     * {@code GET /api/v1/risk/heatmap} — risk grid for the current map viewport.
     *
     * @param bbox {minLng},{minLat},{maxLng},{maxLat}
     * @param time ISO timestamp of the viewport (optional)
     */
    @GetMapping("/heatmap")
    public HeatmapResponse heatmap(
            @RequestParam(required = false) String bbox,
            @RequestParam(required = false) String time) {
        return riskService.heatmap(bbox, time);
    }
}
