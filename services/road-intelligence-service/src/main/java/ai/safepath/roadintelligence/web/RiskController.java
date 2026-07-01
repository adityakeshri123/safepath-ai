package ai.safepath.roadintelligence.web;

import ai.safepath.roadintelligence.domain.FactorCode;
import ai.safepath.roadintelligence.domain.RiskLevel;
import ai.safepath.roadintelligence.web.dto.FactorDetail;
import ai.safepath.roadintelligence.web.dto.HeatmapCell;
import ai.safepath.roadintelligence.web.dto.HeatmapResponse;
import ai.safepath.roadintelligence.web.dto.Point;
import ai.safepath.roadintelligence.web.dto.RiskResult;
import ai.safepath.roadintelligence.web.dto.RiskScoreRequest;
import ai.safepath.roadintelligence.web.dto.RiskScoreResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Risk scoring + heatmap endpoints. See 04-api-spec.md §1, §2.
 *
 * <p><b>Phase 0 MOCK:</b> returns realistic canned data matching the contract.</p>
 */
@RestController
@RequestMapping("/api/v1/risk")
public class RiskController {

    /**
     * {@code POST /api/v1/risk/score} — score one or more points/segments.
     *
     * <p>TODO Phase 1: call AiServiceClient.predict(request), then merge active community
     * hazards from the DB into the score/factors instead of returning canned data.</p>
     */
    @PostMapping("/score")
    public RiskScoreResponse score(@Valid @RequestBody RiskScoreRequest request) {
        List<RiskResult> results = new ArrayList<>();
        for (Point point : request.points()) {
            String id = point.id() != null ? point.id() : "seg_unknown";
            results.add(new RiskResult(
                    id,
                    8.7,
                    RiskLevel.HIGH,
                    List.of(FactorCode.POOR_LIGHTING, FactorCode.HEAVY_TRUCK_TRAFFIC, FactorCode.RAIN),
                    List.of(
                            new FactorDetail(FactorCode.POOR_LIGHTING, 0.34, FactorCode.POOR_LIGHTING.label()),
                            new FactorDetail(FactorCode.HEAVY_TRUCK_TRAFFIC, 0.28, FactorCode.HEAVY_TRUCK_TRAFFIC.label()),
                            new FactorDetail(FactorCode.RAIN, 0.19, FactorCode.RAIN.label())
                    )
            ));
        }
        return new RiskScoreResponse(results);
    }

    /**
     * {@code GET /api/v1/risk/heatmap} — risk grid for the current map viewport.
     *
     * @param bbox {minLng},{minLat},{maxLng},{maxLat}
     * @param time ISO timestamp of the viewport (optional)
     *
     * <p>TODO Phase 1/3: serve precomputed tiles from the DB / cache
     * (ai-service POST /predict/heatmap) filtered by bbox+time instead of canned cells.</p>
     */
    @GetMapping("/heatmap")
    public HeatmapResponse heatmap(
            @RequestParam(required = false) String bbox,
            @RequestParam(required = false) String time) {
        // Canned Bengaluru-corridor cells (Silk Board / Marathahalli neighbourhood).
        List<HeatmapCell> cells = List.of(
                new HeatmapCell("8c2a100d2a3ff", 7.2, RiskLevel.HIGH),
                new HeatmapCell("8c2a100d2a1ff", 4.6, RiskLevel.MEDIUM),
                new HeatmapCell("8c2a100d2b5ff", 2.3, RiskLevel.LOW)
        );
        return new HeatmapResponse(cells, OffsetDateTime.now().toString(), 900);
    }
}
