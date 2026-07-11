package ai.safepath.roadintelligence.service;

import ai.safepath.roadintelligence.client.AiPredictRequest;
import ai.safepath.roadintelligence.client.AiPredictResponse;
import ai.safepath.roadintelligence.client.AiServiceClient;
import ai.safepath.roadintelligence.client.GoogleDirectionsClient;
import ai.safepath.roadintelligence.client.GoogleDirectionsClient.RouteCandidate;
import ai.safepath.roadintelligence.domain.RiskLevel;
import ai.safepath.roadintelligence.dto.Point;
import ai.safepath.roadintelligence.dto.RequestContext;
import ai.safepath.roadintelligence.dto.RiskSegment;
import ai.safepath.roadintelligence.dto.RouteOption;
import ai.safepath.roadintelligence.dto.SafeRouteRequest;
import ai.safepath.roadintelligence.dto.SafeRouteResponse;
import ai.safepath.roadintelligence.util.PolylineCodec;
import ai.safepath.roadintelligence.util.PolylineCodec.LatLng;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Business logic for the safer-route endpoint. See 04-api-spec.md §3.
 *
 * <p><b>Wired (Phase 3):</b> gets candidate routes from {@link GoogleDirectionsClient} (Google
 * Directions with {@code alternatives=true}, or a deterministic fallback with no key), samples
 * each candidate polyline into a handful of points, scores them in one batched
 * {@link AiServiceClient#predict} call, aggregates per-route risk (0–10) and marks high-risk
 * sub-segments, then labels a <b>Fastest</b> and a <b>Safest</b> option and flags the
 * recommendation per the requested {@code preference}. The public {@link SafeRouteResponse} shape
 * is unchanged.</p>
 *
 * <p><b>Graceful degradation:</b> both dependencies self-fallback (no Google key → synthesised
 * routes; ai-service down → per-point medium fallback), so {@code /route/safe} always responds
 * {@code 200} with two risk-scored routes — demoable in Docker with no external keys.</p>
 */
@Service
public class RouteService {

    private static final Logger log = LoggerFactory.getLogger(RouteService.class);

    /** Target number of points sampled along each candidate polyline (kept in the 8–15 band). */
    private static final int TARGET_SAMPLES = 12;
    private static final int MIN_SAMPLES = 8;
    private static final int MAX_SAMPLES = 15;

    /** Maximum risk score on the 0–10 scale. */
    private static final double MAX_RISK_SCORE = 10.0;
    /** At/above this aggregated score a sampled sub-segment is flagged {@code high}. */
    private static final double HIGH_RISK_THRESHOLD = 7.0;
    /** At/above this score a sub-segment is {@code medium}. */
    private static final double MEDIUM_RISK_THRESHOLD = 4.0;

    /**
     * For {@code balanced}: pick the safest route unless it is more than this fraction slower than
     * the fastest (then keep the fastest). 0.35 = tolerate up to 35% extra ETA for the safer path.
     */
    private static final double BALANCED_MAX_EXTRA_TIME_FRACTION = 0.35;

    private final GoogleDirectionsClient directionsClient;
    private final AiServiceClient aiServiceClient;
    private final WeatherEnricher weatherEnricher;

    public RouteService(GoogleDirectionsClient directionsClient,
                        AiServiceClient aiServiceClient,
                        WeatherEnricher weatherEnricher) {
        this.directionsClient = directionsClient;
        this.aiServiceClient = aiServiceClient;
        this.weatherEnricher = weatherEnricher;
    }

    /**
     * Candidate routes with cumulative risk + a recommendation.
     *
     * <p>Produces a "Fastest" (lowest ETA) and a "Safest" (lowest aggregated risk) option, each
     * risk-scored along its polyline, and flags {@code recommended} per {@code preference}
     * ({@code fastest} | {@code safest} | {@code balanced}; balanced favours the safest route
     * unless it is much slower than the fastest).</p>
     */
    public SafeRouteResponse safe(SafeRouteRequest request) {
        List<RouteCandidate> candidates = directionsClient.fetchRoutes(request.origin(), request.destination());

        // Enrich the context with REAL current weather once (using the origin as the representative
        // Bengaluru location) unless the caller supplied one, then reuse it for every candidate so
        // all scoring shares the single cached weather lookup. Never fails the request.
        Point origin = request.origin();
        RequestContext context = weatherEnricher.enrich(
                request.context(),
                origin != null ? origin.lat() : null,
                origin != null ? origin.lng() : null);

        // Score every candidate along its polyline in one batched ai-service call each.
        List<ScoredRoute> scored = new ArrayList<>(candidates.size());
        for (RouteCandidate candidate : candidates) {
            scored.add(scoreCandidate(candidate, context));
        }

        // Label the two options via INDEPENDENT minimisations so the result is correct by
        // construction (see 04-api-spec.md §3):
        //   • Fastest = the shortest-ETA candidate (tie-break: lower risk, then stable order).
        //   • Safest  = the lowest-RISK candidate  (tie-break: lower ETA,  then stable order).
        // Because "Safest" is the GLOBAL risk minimum, safest.riskScore() <= fastest.riskScore()
        // is guaranteed — the recommended route can never be riskier than the Fastest. Likewise
        // "Fastest" is the global ETA minimum, so safest.etaMinutes() >= fastest.etaMinutes():
        // when the two are distinct candidates the Safest is strictly lower-risk and takes at
        // least as long (the "trade a little time for safety" value prop). When a single candidate
        // wins on both dimensions it is returned as both options rather than fabricating a
        // higher-risk "Safest". With the fallback client there are always ≥2 candidates;
        // .orElse guards defensively regardless.
        ScoredRoute fastest = scored.stream()
                .min(Comparator.comparingInt((ScoredRoute r) -> r.candidate().etaMinutes())
                        .thenComparingDouble(ScoredRoute::riskScore))
                .orElse(scored.get(0));
        ScoredRoute safest = scored.stream()
                .min(Comparator.comparingDouble(ScoredRoute::riskScore)
                        .thenComparingInt(r -> r.candidate().etaMinutes()))
                .orElse(scored.get(0));

        String preference = normalizePreference(request.preference());
        boolean recommendSafest = recommendSafest(preference, fastest, safest);

        RouteOption fastestOption = new RouteOption(
                "route_fast",
                "Fastest",
                fastest.candidate().polyline(),
                fastest.candidate().etaMinutes(),
                fastest.candidate().distanceKm(),
                fastest.riskScore(),
                fastest.riskSegments().isEmpty() ? null : fastest.riskSegments(),
                recommendSafest ? null : Boolean.TRUE
        );
        RouteOption safestOption = new RouteOption(
                "route_safe",
                "Safest",
                safest.candidate().polyline(),
                safest.candidate().etaMinutes(),
                safest.candidate().distanceKm(),
                safest.riskScore(),
                safest.riskSegments().isEmpty() ? null : safest.riskSegments(),
                recommendSafest ? Boolean.TRUE : null
        );

        log.info("route/safe: preference={} fastest(eta={}min,risk={}) safest(eta={}min,risk={}) recommend={}",
                preference, fastestOption.etaMinutes(), fastestOption.riskScore(),
                safestOption.etaMinutes(), safestOption.riskScore(),
                recommendSafest ? "Safest" : "Fastest");

        return new SafeRouteResponse(List.of(fastestOption, safestOption));
    }

    /**
     * Sample a candidate polyline, score the sampled points in one batched ai-service call, then
     * aggregate to a route-level risk score and collect high-risk sub-segments.
     */
    private ScoredRoute scoreCandidate(RouteCandidate candidate, RequestContext context) {
        List<LatLng> path = PolylineCodec.decode(candidate.polyline());
        List<Integer> sampleIdx = sampleIndices(path.size());

        if (sampleIdx.isEmpty()) {
            // Empty/undecodable polyline: neutral risk, no highlighted segments.
            return new ScoredRoute(candidate, 5.0, List.of());
        }

        List<Point> points = new ArrayList<>(sampleIdx.size());
        for (int s = 0; s < sampleIdx.size(); s++) {
            LatLng p = path.get(sampleIdx.get(s));
            points.add(new Point("sample_" + s, p.lat(), p.lng()));
        }

        AiPredictResponse prediction = aiServiceClient.predict(new AiPredictRequest(points, context));
        List<AiPredictResponse.AiRiskResult> results =
                prediction.results() != null ? prediction.results() : List.of();

        double sum = 0.0;
        int counted = 0;
        List<RiskSegment> riskSegments = new ArrayList<>();
        for (int s = 0; s < sampleIdx.size(); s++) {
            double score = s < results.size() ? clampScore(results.get(s).riskScore()) : 5.0;
            sum += score;
            counted++;

            // Flag a high-risk stretch: encode the short polyline leg leading into this sample
            // point so the app can highlight exactly where the danger is.
            if (score >= HIGH_RISK_THRESHOLD) {
                riskSegments.add(new RiskSegment(subSegmentPolyline(path, sampleIdx.get(s)), RiskLevel.HIGH));
            }
        }

        double aggregated = counted > 0 ? round1(sum / counted) : 5.0;
        return new ScoredRoute(candidate, aggregated, riskSegments);
    }

    /**
     * Choose {@value #MIN_SAMPLES}–{@value #MAX_SAMPLES} evenly-spaced indices along a decoded
     * path. Always includes the first and last vertices; returns empty for an empty path.
     */
    private List<Integer> sampleIndices(int pathSize) {
        List<Integer> indices = new ArrayList<>();
        if (pathSize <= 0) {
            return indices;
        }
        if (pathSize <= MIN_SAMPLES) {
            for (int i = 0; i < pathSize; i++) {
                indices.add(i);
            }
            return indices;
        }
        int samples = Math.min(MAX_SAMPLES, Math.max(MIN_SAMPLES, TARGET_SAMPLES));
        for (int i = 0; i < samples; i++) {
            long idx = Math.round((double) i * (pathSize - 1) / (samples - 1));
            indices.add((int) idx);
        }
        return indices;
    }

    /**
     * Encode the polyline leg immediately before {@code idx} (or the first leg when {@code idx} is
     * 0) as the highlighted risky stretch for the map.
     */
    private String subSegmentPolyline(List<LatLng> path, int idx) {
        int start = Math.max(0, idx - 1);
        int end = Math.min(path.size() - 1, idx);
        if (start == end) {
            // Degenerate single-point path: highlight just that point.
            return PolylineCodec.encode(List.of(path.get(start)));
        }
        return PolylineCodec.encode(List.of(path.get(start), path.get(end)));
    }

    /** Decide whether the "Safest" route is the recommendation, given the preference. */
    private boolean recommendSafest(String preference, ScoredRoute fastest, ScoredRoute safest) {
        return switch (preference) {
            case "fastest" -> false;
            case "safest" -> true;
            // balanced: prefer safest unless it's much slower than the fastest.
            default -> {
                int fastEta = fastest.candidate().etaMinutes();
                int safeEta = safest.candidate().etaMinutes();
                if (fastEta <= 0) {
                    yield true;
                }
                double extra = (safeEta - fastEta) / (double) fastEta;
                yield extra <= BALANCED_MAX_EXTRA_TIME_FRACTION;
            }
        };
    }

    /** Normalise the requested preference; unknown/blank defaults to {@code balanced}. */
    private String normalizePreference(String preference) {
        if (preference == null || preference.isBlank()) {
            return "balanced";
        }
        String p = preference.trim().toLowerCase();
        return switch (p) {
            case "fastest", "safest", "balanced" -> p;
            default -> "balanced";
        };
    }

    private double clampScore(double score) {
        if (score < 0) {
            return 0.0;
        }
        return Math.min(score, MAX_RISK_SCORE);
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    /** Internal scoring result for a candidate route (before Fastest/Safest labelling). */
    private record ScoredRoute(RouteCandidate candidate, double riskScore, List<RiskSegment> riskSegments) {
    }
}
