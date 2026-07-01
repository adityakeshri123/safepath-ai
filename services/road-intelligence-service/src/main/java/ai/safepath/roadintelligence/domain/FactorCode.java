package ai.safepath.roadintelligence.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Fixed factor-code vocabulary for risk explainability (SHAP top-N).
 * Single source of truth shared with the AI service and Gemma prompts — see
 * 04-api-spec.md and 03-data-and-model.md. Serialized as lowercase JSON.
 *
 * <p>The 11 codes: {@code poor_lighting, heavy_truck_traffic, sharp_curve, junction,
 * high_speed_zone, rain, low_visibility, high_traffic, accident_blackspot, narrow_road,
 * active_hazard}.</p>
 */
public enum FactorCode {
    POOR_LIGHTING,
    HEAVY_TRUCK_TRAFFIC,
    SHARP_CURVE,
    JUNCTION,
    HIGH_SPEED_ZONE,
    RAIN,
    LOW_VISIBILITY,
    HIGH_TRAFFIC,
    ACCIDENT_BLACKSPOT,
    NARROW_ROAD,
    ACTIVE_HAZARD;

    @JsonValue
    public String json() {
        return name().toLowerCase();
    }

    @JsonCreator
    public static FactorCode fromJson(String value) {
        return FactorCode.valueOf(value.trim().toUpperCase());
    }

    /** Human-readable label (used by the Gemma bridge / dashboard tooltips). */
    public String label() {
        String[] parts = name().toLowerCase().split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(parts[i].charAt(0)))
              .append(parts[i].substring(1));
        }
        return sb.toString();
    }
}
