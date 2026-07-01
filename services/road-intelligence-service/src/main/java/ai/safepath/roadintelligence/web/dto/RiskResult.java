package ai.safepath.roadintelligence.web.dto;

import ai.safepath.roadintelligence.domain.FactorCode;
import ai.safepath.roadintelligence.domain.RiskLevel;

import java.util.List;

/**
 * One scored point in a {@link RiskScoreResponse}. See 04-api-spec.md §1.
 *
 * @param riskScore   0–10
 * @param riskLevel   low | medium | high
 * @param factors     ordered top-N factor codes (from SHAP) fed to Gemma
 * @param factorDetail detailed factor entries (code + weight + label)
 */
public record RiskResult(
        String id,
        double riskScore,
        RiskLevel riskLevel,
        List<FactorCode> factors,
        List<FactorDetail> factorDetail
) {
}
