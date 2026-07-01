package ai.safepath.roadintelligence.client;

import ai.safepath.roadintelligence.config.AiServiceProperties;
import ai.safepath.roadintelligence.web.dto.RiskScoreRequest;
import ai.safepath.roadintelligence.web.dto.RiskScoreResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Client for the Python AI service (FastAPI) — the numeric risk predictor.
 * See 07-risk-engine.md. Base URL comes from {@code safepath.ai-service.url}
 * (env {@code AI_SERVICE_URL}, default {@code http://localhost:8000}).
 *
 * <p><b>Phase 0:</b> this is a stub. It is a real Spring bean and compiles, but it is
 * intentionally NOT wired into the controllers yet — those still return canned data.
 * <b>Wired in Phase 1:</b> {@code RiskController} will call {@link #predict} and merge in
 * active community hazards before shaping the public response.</p>
 *
 * <p>The AI service {@code POST /predict} request/response shapes mirror the public
 * {@code /risk/score} shapes (see 04-api-spec.md §1 and 07-risk-engine.md), so we can
 * reuse the same DTOs here.</p>
 */
@Component
public class AiServiceClient {

    private final RestClient restClient;

    public AiServiceClient(AiServiceProperties properties) {
        this.restClient = RestClient.builder()
                .baseUrl(properties.url())
                .build();
    }

    /**
     * Call the AI service to score one or more points/segments with live context.
     * Maps to the ai-service {@code POST /predict} endpoint.
     *
     * <p>TODO Phase 1: wire this into {@code RiskController#score}, then merge active
     * hazards from the DB and apply caching for the heatmap path.</p>
     *
     * @param request points + context to score
     * @return per-point risk scores + SHAP factors
     */
    public RiskScoreResponse predict(RiskScoreRequest request) {
        // TODO Phase 1: add timeouts, retries, and graceful degradation
        //               (return a neutral score if the ai-service is down).
        return restClient.post()
                .uri("/predict")
                .body(request)
                .retrieve()
                .body(RiskScoreResponse.class);
    }
}
