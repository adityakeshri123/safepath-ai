package ai.safepath.roadintelligence.util;

import java.util.Optional;

/**
 * Small geospatial parsing helpers shared across services.
 *
 * <p>Lives in {@code util/} rather than a service so the same lenient bbox parsing is used
 * consistently everywhere a viewport bounding box is accepted.</p>
 */
public final class GeoUtils {

    private static final int BBOX_PARTS = 4;

    private GeoUtils() {
        // Utility class — no instances.
    }

    /**
     * A parsed {@code minLng,minLat,maxLng,maxLat} bounding box.
     *
     * @param minLng minimum longitude (west edge)
     * @param minLat minimum latitude (south edge)
     * @param maxLng maximum longitude (east edge)
     * @param maxLat maximum latitude (north edge)
     */
    public record Bbox(double minLng, double minLat, double maxLng, double maxLat) {
    }

    /**
     * Parse a {@code minLng,minLat,maxLng,maxLat} bbox string.
     *
     * <p>Lenient: returns {@link Optional#empty()} when the bbox is absent, blank, has the
     * wrong number of parts, or contains a non-numeric component (callers then fall back to
     * "list everything").</p>
     *
     * @param bbox the raw {@code minLng,minLat,maxLng,maxLat} query-string value (may be null)
     * @return the parsed {@link Bbox}, or empty when missing/malformed
     */
    public static Optional<Bbox> parseBbox(String bbox) {
        if (bbox == null || bbox.isBlank()) {
            return Optional.empty();
        }
        String[] parts = bbox.split(",");
        if (parts.length != BBOX_PARTS) {
            return Optional.empty();
        }
        try {
            return Optional.of(new Bbox(
                    Double.parseDouble(parts[0].trim()),
                    Double.parseDouble(parts[1].trim()),
                    Double.parseDouble(parts[2].trim()),
                    Double.parseDouble(parts[3].trim())
            ));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
