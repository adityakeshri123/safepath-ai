package ai.safepath.roadintelligence.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Wire response from the ai-service {@code POST /predict} endpoint. See 07-risk-engine.md.
 *
 * <p>Uses raw {@link String} risk levels / factor codes (rather than the public enums) so an
 * unexpected value from the model never fails deserialization — the {@code RiskService} maps
 * known values onto the public enums and drops anything outside the fixed vocabulary.</p>
 *
 * @param results one entry per requested point
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AiPredictResponse(
        List<AiRiskResult> results
) {

    /**
     * One scored point from the ai-service.
     *
     * @param id           echoed point/segment id
     * @param riskScore    0–10
     * @param riskLevel    {@code low | medium | high} (raw string)
     * @param factors      ordered top-N factor codes (raw strings, from SHAP)
     * @param factorDetail detailed factor entries (code + weight + label)
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AiRiskResult(
            String id,
            double riskScore,
            String riskLevel,
            List<String> factors,
            List<AiFactorDetail> factorDetail
    ) {
    }

    /**
     * Detailed SHAP factor entry from the ai-service.
     *
     * @param code   factor code (raw string)
     * @param weight factor contribution
     * @param label  human-readable label
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AiFactorDetail(
            String code,
            double weight,
            String label
    ) {
    }
}
