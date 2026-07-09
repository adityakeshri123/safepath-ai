package ai.safepath.roadintelligence.service;

import ai.safepath.roadintelligence.client.AiPredictRequest;
import ai.safepath.roadintelligence.client.AiPredictResponse;
import ai.safepath.roadintelligence.client.AiServiceClient;
import ai.safepath.roadintelligence.domain.FactorCode;
import ai.safepath.roadintelligence.domain.RiskLevel;
import ai.safepath.roadintelligence.dto.FactorDetail;
import ai.safepath.roadintelligence.dto.Hazard;
import ai.safepath.roadintelligence.dto.HeatmapResponse;
import ai.safepath.roadintelligence.dto.Point;
import ai.safepath.roadintelligence.dto.RequestContext;
import ai.safepath.roadintelligence.dto.RiskResult;
import ai.safepath.roadintelligence.dto.RiskScoreRequest;
import ai.safepath.roadintelligence.dto.RiskScoreResponse;
import ai.safepath.roadintelligence.repository.HazardRepository;
import ai.safepath.roadintelligence.repository.PrecomputedRiskRepository;
import ai.safepath.roadintelligence.util.GeoUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Business logic for risk scoring + heatmap. See 04-api-spec.md §1, §2 and 07-risk-engine.md.
 *
 * <p><b>/risk/score</b> = ai-service {@code /predict} ({@link AiServiceClient}) + merge active
 * community hazards from {@link HazardRepository}. <b>/risk/heatmap</b> = precomputed tiles from
 * {@link PrecomputedRiskRepository}. The public response shapes stay exactly as in the contract.</p>
 */
@Service
public class RiskService {

    private static final Logger log = LoggerFactory.getLogger(RiskService.class);

    private static final int HEATMAP_TTL_SECONDS = 900;

    /** Max distance (metres) between a scored point and an active hazard to count as "on it". */
    private static final double HAZARD_MERGE_RADIUS_METERS = 150.0;
    /** Risk-score bump applied when an active hazard is nearby. */
    private static final double HAZARD_RISK_BUMP = 2.0;
    /** Maximum risk score on the 0–10 scale. */
    private static final double MAX_RISK_SCORE = 10.0;
    /** At/above this score a result is classified {@code high}. */
    private static final double HIGH_RISK_THRESHOLD = 7.0;
    /** At/above this score a result is classified {@code medium}. */
    private static final double MEDIUM_RISK_THRESHOLD = 4.0;

    private final PrecomputedRiskRepository precomputedRiskRepository;
    private final HazardRepository hazardRepository;
    private final AiServiceClient aiServiceClient;
    private final WeatherEnricher weatherEnricher;

    public RiskService(PrecomputedRiskRepository precomputedRiskRepository,
                       HazardRepository hazardRepository,
                       AiServiceClient aiServiceClient,
                       WeatherEnricher weatherEnricher) {
        this.precomputedRiskRepository = precomputedRiskRepository;
        this.hazardRepository = hazardRepository;
        this.aiServiceClient = aiServiceClient;
        this.weatherEnricher = weatherEnricher;
    }

    /**
     * Score one or more points/segments with live context: delegate the numeric prediction to
     * the ai-service, then merge active community hazards into each result.
     *
     * <p>For any scored point within {@value #HAZARD_MERGE_RADIUS_METERS}m of an active hazard we
     * bump {@code riskScore} (capped at {@value #MAX_RISK_SCORE}), re-derive {@code riskLevel},
     * and append the {@code active_hazard} factor. If the ai-service is down the client returns a
     * safe fallback per point, so this method still produces a {@code 200} response.</p>
     */
    public RiskScoreResponse score(RiskScoreRequest request) {
        List<Point> points = request.points();

        // Enrich the context with REAL current weather (Bengaluru only) unless the caller supplied
        // one — parallel to merging active hazards below. Never fails the request (see WeatherEnricher).
        RequestContext context = weatherEnricher.enrichForPoints(request.context(), points);

        AiPredictResponse prediction = aiServiceClient.predict(
                new AiPredictRequest(points, context));

        List<Hazard> activeHazards = hazardRepository.findByStatus("active");

        List<AiPredictResponse.AiRiskResult> aiResults =
                prediction.results() != null ? prediction.results() : List.of();

        List<RiskResult> results = new ArrayList<>();
        for (int i = 0; i < aiResults.size(); i++) {
            AiPredictResponse.AiRiskResult aiResult = aiResults.get(i);
            // The ai-service echoes only ids; recover coordinates from the request (by position,
            // which the ai-service preserves) to run the proximity check.
            Point point = i < points.size() ? points.get(i) : null;
            results.add(mergeHazards(aiResult, point, activeHazards));
        }
        return new RiskScoreResponse(results);
    }

    /**
     * Map an ai-service result onto the public {@link RiskResult}, merging in any active hazard
     * close to the point.
     */
    private RiskResult mergeHazards(AiPredictResponse.AiRiskResult aiResult,
                                    Point point,
                                    List<Hazard> activeHazards) {
        String id = aiResult.id() != null ? aiResult.id()
                : (point != null && point.id() != null ? point.id() : "seg_unknown");

        double riskScore = clampScore(aiResult.riskScore());
        List<FactorCode> factors = mapFactors(aiResult.factors());
        List<FactorDetail> factorDetail = mapFactorDetail(aiResult.factorDetail());

        boolean hazardNearby = point != null && isNearActiveHazard(point, activeHazards);
        if (hazardNearby) {
            riskScore = clampScore(riskScore + HAZARD_RISK_BUMP);
            if (!factors.contains(FactorCode.ACTIVE_HAZARD)) {
                factors = new ArrayList<>(factors);
                factors.add(FactorCode.ACTIVE_HAZARD);
                factorDetail = new ArrayList<>(factorDetail);
                factorDetail.add(new FactorDetail(
                        FactorCode.ACTIVE_HAZARD,
                        0.0,
                        FactorCode.ACTIVE_HAZARD.label()));
            }
        }

        // Derive level from the (possibly bumped) score so a hazard can raise it across a threshold,
        // but never downgrade below what the model reported.
        RiskLevel modelLevel = parseRiskLevel(aiResult.riskLevel());
        RiskLevel level = maxLevel(modelLevel, levelForScore(riskScore));

        return new RiskResult(id, riskScore, level, factors, factorDetail);
    }

    /** True if any active hazard is within {@value #HAZARD_MERGE_RADIUS_METERS}m of the point. */
    private boolean isNearActiveHazard(Point point, List<Hazard> activeHazards) {
        if (point.lat() == null || point.lng() == null) {
            return false;
        }
        for (Hazard hazard : activeHazards) {
            double distance = GeoUtils.haversineMeters(
                    point.lat(), point.lng(), hazard.lat(), hazard.lng());
            if (distance <= HAZARD_MERGE_RADIUS_METERS) {
                return true;
            }
        }
        return false;
    }

    private List<FactorCode> mapFactors(List<String> raw) {
        List<FactorCode> factors = new ArrayList<>();
        if (raw != null) {
            for (String code : raw) {
                FactorCode mapped = parseFactor(code);
                if (mapped != null && !factors.contains(mapped)) {
                    factors.add(mapped);
                }
            }
        }
        return factors;
    }

    private List<FactorDetail> mapFactorDetail(List<AiPredictResponse.AiFactorDetail> raw) {
        List<FactorDetail> details = new ArrayList<>();
        if (raw != null) {
            for (AiPredictResponse.AiFactorDetail detail : raw) {
                FactorCode code = parseFactor(detail.code());
                if (code != null) {
                    String label = detail.label() != null ? detail.label() : code.label();
                    details.add(new FactorDetail(code, detail.weight(), label));
                }
            }
        }
        return details;
    }

    /** Parse a raw factor code onto the fixed vocabulary; unknown/blank values are dropped. */
    private FactorCode parseFactor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return FactorCode.fromJson(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Parse a raw risk level; unknown/blank values default to {@link RiskLevel#MEDIUM}. */
    private RiskLevel parseRiskLevel(String raw) {
        if (raw != null && !raw.isBlank()) {
            try {
                return RiskLevel.valueOf(raw.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                log.debug("Unknown riskLevel '{}' from ai-service; defaulting to medium", raw);
            }
        }
        return RiskLevel.MEDIUM;
    }

    private RiskLevel levelForScore(double score) {
        if (score >= HIGH_RISK_THRESHOLD) {
            return RiskLevel.HIGH;
        }
        if (score >= MEDIUM_RISK_THRESHOLD) {
            return RiskLevel.MEDIUM;
        }
        return RiskLevel.LOW;
    }

    private RiskLevel maxLevel(RiskLevel a, RiskLevel b) {
        return a.ordinal() >= b.ordinal() ? a : b;
    }

    private double clampScore(double score) {
        if (score < 0) {
            return 0.0;
        }
        return Math.min(score, MAX_RISK_SCORE);
    }

    /**
     * Risk grid for the current map viewport, served from precomputed tiles.
     *
     * <p>A malformed bbox is rejected with a {@code 400} (via {@link GeoUtils#parseBboxStrict})
     * rather than silently returning the whole grid; an absent bbox still means "everything".</p>
     *
     * @param bbox {minLng},{minLat},{maxLng},{maxLat}
     * @param time ISO timestamp of the viewport (optional)
     */
    public HeatmapResponse heatmap(String bbox, String time) {
        GeoUtils.parseBboxStrict(bbox); // validate up front: present-but-malformed → 400
        return new HeatmapResponse(
                precomputedRiskRepository.findViewportCells(bbox, time),
                OffsetDateTime.now().toString(),
                HEATMAP_TTL_SECONDS
        );
    }
}
