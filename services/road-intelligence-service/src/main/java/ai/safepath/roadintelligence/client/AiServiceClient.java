package ai.safepath.roadintelligence.client;

import ai.safepath.roadintelligence.config.AiServiceProperties;
import ai.safepath.roadintelligence.dto.Point;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;

/**
 * Client for the Python AI service (FastAPI) — the numeric risk predictor.
 * See 07-risk-engine.md. Base URL comes from {@code safepath.ai-service.url}
 * (env {@code AI_SERVICE_URL}, default {@code http://localhost:8000}).
 *
 * <p>Wired in Phase 1: {@link #predict} performs a real {@code POST /predict} against the
 * ai-service and returns per-point risk scores + SHAP factors. {@code RiskService} then merges
 * active community hazards before shaping the public {@code /risk/score} response.</p>
 *
 * <p><b>Graceful degradation:</b> the ai-service is best-effort. If it is unreachable, times out,
 * or returns an error/empty body, {@link #predict} logs the failure and returns a safe
 * <em>fallback</em> result per requested point (medium risk, {@code unknown} factors) so
 * {@code /risk/score} still responds {@code 200}. ML being down must never {@code 500} the
 * whole request.</p>
 */
@Component
public class AiServiceClient {

    private static final Logger log = LoggerFactory.getLogger(AiServiceClient.class);

    /** Neutral score used for the fallback result when the ai-service is unavailable. */
    private static final double FALLBACK_RISK_SCORE = 5.0;
    /** Risk level for the fallback result (contract lowercase value). */
    private static final String FALLBACK_RISK_LEVEL = "medium";
    /** Placeholder factor code for the fallback result. */
    private static final String FALLBACK_FACTOR = "unknown";

    private final RestClient restClient;

    public AiServiceClient(AiServiceProperties properties) {
        this.restClient = RestClient.builder()
                .baseUrl(properties.url())
                .requestFactory(clientHttpRequestFactory(properties))
                .build();
    }

    private static ClientHttpRequestFactory clientHttpRequestFactory(AiServiceProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        // int-millis overloads (stable since Spring 3.x) — safe under Boot 3.3 / Spring 6.1.
        factory.setConnectTimeout(properties.connectTimeoutMs());
        factory.setReadTimeout(properties.readTimeoutMs());
        return factory;
    }

    /**
     * Call the ai-service to score one or more points/segments with live context.
     * Maps to the ai-service {@code POST /predict} endpoint (07-risk-engine.md).
     *
     * <p>Never throws: on any transport/parse error (or an empty/absent body) it logs the
     * problem and returns a fallback result per requested point so the caller can still shape a
     * {@code 200} response.</p>
     *
     * @param request points + context to score
     * @return per-point risk scores + SHAP factors, or a per-point fallback when the ai-service
     *         is unavailable (never {@code null})
     */
    public AiPredictResponse predict(AiPredictRequest request) {
        try {
            AiPredictResponse response = restClient.post()
                    .uri("/predict")
                    .body(request)
                    .retrieve()
                    .body(AiPredictResponse.class);

            if (response == null || response.results() == null) {
                log.warn("ai-service /predict returned an empty body; using fallback scores");
                return fallback(request.points());
            }
            return response;
        } catch (Exception e) {
            // Includes connect/read timeouts (ResourceAccessException), 4xx/5xx
            // (RestClientResponseException), and deserialization failures. Degrade gracefully.
            log.warn("ai-service /predict failed ({}); using fallback scores", e.toString());
            return fallback(request.points());
        }
    }

    /**
     * Fetch the risk model's metadata + validation metrics ({@code GET /model/info},
     * 07-risk-engine.md) for the dashboard's transparency panel.
     *
     * <p>Best-effort like {@link #predict}: on any transport/parse error (or an empty body) it
     * logs the problem and returns {@code null} so the caller can degrade to a placeholder rather
     * than {@code 500} the dashboard.</p>
     *
     * @return model info + metrics, or {@code null} when the ai-service is unavailable
     */
    public AiModelInfoResponse getModelInfo() {
        try {
            return restClient.get()
                    .uri("/model/info")
                    .retrieve()
                    .body(AiModelInfoResponse.class);
        } catch (Exception e) {
            log.warn("ai-service /model/info failed ({}); model metrics unavailable", e.toString());
            return null;
        }
    }

    /**
     * Build a safe fallback response — one medium-risk, {@code unknown}-factor result per
     * requested point — for when the ai-service cannot be reached.
     */
    private AiPredictResponse fallback(List<Point> points) {
        List<AiPredictResponse.AiRiskResult> results = new ArrayList<>();
        if (points != null) {
            for (Point point : points) {
                String id = point != null && point.id() != null ? point.id() : "seg_unknown";
                results.add(new AiPredictResponse.AiRiskResult(
                        id,
                        FALLBACK_RISK_SCORE,
                        FALLBACK_RISK_LEVEL,
                        List.of(FALLBACK_FACTOR),
                        List.of()
                ));
            }
        }
        return new AiPredictResponse(results);
    }
}
