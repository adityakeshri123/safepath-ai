package ai.safepath.roadintelligence.service;

import ai.safepath.roadintelligence.client.AiServiceClient;
import ai.safepath.roadintelligence.domain.FactorCode;
import ai.safepath.roadintelligence.domain.RiskLevel;
import ai.safepath.roadintelligence.dto.FactorDetail;
import ai.safepath.roadintelligence.dto.HeatmapResponse;
import ai.safepath.roadintelligence.dto.Point;
import ai.safepath.roadintelligence.dto.RiskResult;
import ai.safepath.roadintelligence.dto.RiskScoreRequest;
import ai.safepath.roadintelligence.dto.RiskScoreResponse;
import ai.safepath.roadintelligence.repository.PrecomputedRiskRepository;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Business logic for risk scoring + heatmap. See 04-api-spec.md §1, §2.
 *
 * <p><b>Phase 0 MOCK:</b> {@code /risk/score} returns realistic canned data; {@code /risk/heatmap}
 * reads precomputed tiles from {@link PrecomputedRiskRepository}. The {@link AiServiceClient}
 * is injected (as a field) ready to be wired in Phase 1.</p>
 */
@Service
public class RiskService {

    private static final int HEATMAP_TTL_SECONDS = 900;

    private final PrecomputedRiskRepository precomputedRiskRepository;
    private final AiServiceClient aiServiceClient;

    public RiskService(PrecomputedRiskRepository precomputedRiskRepository,
                       AiServiceClient aiServiceClient) {
        this.precomputedRiskRepository = precomputedRiskRepository;
        this.aiServiceClient = aiServiceClient;
    }

    /**
     * Score one or more points/segments with live context.
     *
     * <p>TODO Phase 1: call aiServiceClient.predict(request) + merge active community hazards
     * from the DB into the score/factors instead of returning canned data.</p>
     */
    public RiskScoreResponse score(RiskScoreRequest request) {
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
     * Risk grid for the current map viewport, served from precomputed tiles.
     *
     * @param bbox {minLng},{minLat},{maxLng},{maxLat}
     * @param time ISO timestamp of the viewport (optional)
     */
    public HeatmapResponse heatmap(String bbox, String time) {
        return new HeatmapResponse(
                precomputedRiskRepository.findViewportCells(bbox, time),
                OffsetDateTime.now().toString(),
                HEATMAP_TTL_SECONDS
        );
    }
}
