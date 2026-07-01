package ai.safepath.roadintelligence.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Live context for scoring / routing. {@code weather} and {@code trafficDensity} are
 * optional — the backend fills them from a weather/traffic API when absent.
 * See 04-api-spec.md §1, §3.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RequestContext(
        String timestamp,
        String weather,
        String trafficDensity
) {
}
