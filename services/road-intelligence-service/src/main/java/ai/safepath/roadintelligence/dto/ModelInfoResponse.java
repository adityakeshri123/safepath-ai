package ai.safepath.roadintelligence.dto;

/**
 * Response for {@code GET /api/v1/model/info}. Model transparency for the dashboard / demo:
 * the risk model's version and how well it validated. See 04-api-spec.md.
 */
public record ModelInfoResponse(
        String version,
        String trainedAt,
        ModelMetrics metrics
) {

    /**
     * Validation metrics, all measured on a corridor held out of training (honest generalization).
     *
     * @param mae          mean absolute error on the 0–10 score (lower is better)
     * @param rmse         root-mean-square error on the 0–10 score
     * @param bandAccuracy fraction of segments put in the correct low/med/high band (0–1)
     * @param rocAucHigh   ROC-AUC for the "High-risk" class (0–1)
     * @param holdoutArea  the held-out corridor the metrics were measured on
     */
    public record ModelMetrics(
            double mae,
            double rmse,
            double bandAccuracy,
            double rocAucHigh,
            String holdoutArea
    ) {
    }
}
