package ai.safepath.roadintelligence.service;

import ai.safepath.roadintelligence.client.AiModelInfoResponse;
import ai.safepath.roadintelligence.client.AiServiceClient;
import ai.safepath.roadintelligence.dto.ModelInfoResponse;
import org.springframework.stereotype.Service;

/**
 * Surfaces the risk model's metadata + validation metrics for the dashboard (transparency /
 * demo). Proxies the ai-service {@code GET /model/info} and adapts it to the public DTO.
 * See 04-api-spec.md.
 */
@Service
public class ModelService {

    private final AiServiceClient aiServiceClient;

    public ModelService(AiServiceClient aiServiceClient) {
        this.aiServiceClient = aiServiceClient;
    }

    /**
     * Fetch model info from the ai-service and adapt it to the public DTO. If the ai-service is
     * unavailable, returns a safe placeholder (zeros) so the dashboard still renders — model
     * transparency being down must never break the dashboard.
     */
    public ModelInfoResponse modelInfo() {
        AiModelInfoResponse ai = aiServiceClient.getModelInfo();
        if (ai == null || ai.metrics() == null) {
            return new ModelInfoResponse(
                    "unknown",
                    "unknown",
                    new ModelInfoResponse.ModelMetrics(0.0, 0.0, 0.0, 0.0, "unknown"));
        }
        AiModelInfoResponse.AiMetrics m = ai.metrics();
        return new ModelInfoResponse(
                ai.version(),
                ai.trainedAt(),
                new ModelInfoResponse.ModelMetrics(
                        m.mae(), m.rmse(), m.bandAccuracy(), m.rocAucHigh(), m.holdoutArea()));
    }
}
