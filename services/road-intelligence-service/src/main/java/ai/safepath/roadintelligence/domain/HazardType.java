package ai.safepath.roadintelligence.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Shared community-hazard type vocabulary (single source of truth — see 04-api-spec.md).
 * Serialized as lowercase JSON:
 * {@code waterlogging | pothole | accident | construction | poor_visibility | other}.
 */
public enum HazardType {
    WATERLOGGING,
    POTHOLE,
    ACCIDENT,
    CONSTRUCTION,
    POOR_VISIBILITY,
    OTHER;

    @JsonValue
    public String json() {
        return name().toLowerCase();
    }

    /** Accept lowercase (contract) values on inbound requests. */
    @JsonCreator
    public static HazardType fromJson(String value) {
        return HazardType.valueOf(value.trim().toUpperCase());
    }
}
