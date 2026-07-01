package ai.safepath.roadintelligence.domain;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Shared risk-level vocabulary (single source of truth — see 04-api-spec.md).
 * Serialized as lowercase JSON: {@code low | medium | high}.
 */
public enum RiskLevel {
    LOW,
    MEDIUM,
    HIGH;

    @JsonValue
    public String json() {
        return name().toLowerCase();
    }
}
