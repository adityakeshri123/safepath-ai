package ai.safepath.roadintelligence.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotNull;

/**
 * A geographic point. {@code id} is optional (used to identify a segment on scoring input).
 * See 04-api-spec.md §1, §3.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Point(
        String id,
        @NotNull Double lat,
        @NotNull Double lng
) {
}
