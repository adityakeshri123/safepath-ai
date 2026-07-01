package ai.safepath.roadintelligence.web.dto;

import ai.safepath.roadintelligence.domain.FactorCode;

/**
 * Detailed SHAP factor entry for a scored point. See 04-api-spec.md §1.
 * {@code weight} is the factor's contribution; {@code label} is the human-readable name.
 */
public record FactorDetail(
        FactorCode code,
        double weight,
        String label
) {
}
