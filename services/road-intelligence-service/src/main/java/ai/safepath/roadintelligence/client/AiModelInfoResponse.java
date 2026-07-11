package ai.safepath.roadintelligence.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Wire response from the ai-service {@code GET /model/info} endpoint. See 07-risk-engine.md.
 *
 * <p>Only the fields the dashboard needs (version + validation metrics) are modelled; the
 * ai-service also returns {@code features} / {@code factorVocabulary}, which are ignored here.
 * The ai-service uses snake_case metric keys, mapped onto camelCase via {@link JsonProperty}.</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AiModelInfoResponse(
        String version,
        String trainedAt,
        AiMetrics metrics
) {

    /**
     * Validation metrics from the ai-service (all measured on a held-out corridor).
     *
     * @param mae          mean absolute error on the 0–10 score
     * @param rmse         root-mean-square error on the 0–10 score
     * @param bandAccuracy fraction of segments put in the correct low/med/high band (0–1)
     * @param rocAucHigh   ROC-AUC for the "High-risk" class (0–1)
     * @param holdoutArea  corridor held out of training
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AiMetrics(
            double mae,
            double rmse,
            @JsonProperty("band_accuracy") double bandAccuracy,
            @JsonProperty("roc_auc_high") double rocAucHigh,
            @JsonProperty("holdout_area") String holdoutArea
    ) {
    }
}
