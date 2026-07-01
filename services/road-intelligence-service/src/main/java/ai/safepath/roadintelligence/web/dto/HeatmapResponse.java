package ai.safepath.roadintelligence.web.dto;

import java.util.List;

/**
 * Response for {@code GET /api/v1/risk/heatmap} and {@code GET /api/v1/dashboard/heatmap}.
 * See 04-api-spec.md §2, §5.
 *
 * @param cells       risk grid for the viewport
 * @param generatedAt ISO timestamp the tile was generated
 * @param ttlSeconds  how long the app may trust the cached tile offline
 */
public record HeatmapResponse(
        List<HeatmapCell> cells,
        String generatedAt,
        int ttlSeconds
) {
}
