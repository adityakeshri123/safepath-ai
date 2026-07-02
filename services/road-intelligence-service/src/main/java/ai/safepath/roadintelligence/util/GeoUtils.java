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

    /** Mean Earth radius in metres (WGS-84 sphere approximation) — used by {@link #haversineMeters}. */
    private static final double EARTH_RADIUS_METERS = 6_371_000.0;

    private GeoUtils() {
        // Utility class — no instances.
    }

    /**
     * Great-circle distance between two lat/lng points, in metres, via the haversine formula.
     *
     * <p>Accurate enough for the short (sub-kilometre) proximity checks we use to merge active
     * community hazards into a scored point. Inputs are decimal degrees.</p>
     *
     * @param lat1 latitude of the first point (degrees)
     * @param lng1 longitude of the first point (degrees)
     * @param lat2 latitude of the second point (degrees)
     * @param lng2 longitude of the second point (degrees)
     * @return distance between the two points in metres (always &ge; 0)
     */
    public static double haversineMeters(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double sinLat = Math.sin(dLat / 2);
        double sinLng = Math.sin(dLng / 2);
        double a = sinLat * sinLat
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * sinLng * sinLng;
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return EARTH_RADIUS_METERS * c;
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

    /**
     * Strict variant of {@link #parseBbox} for request validation: an absent/blank bbox still
     * yields {@link Optional#empty()} (callers fall back to "list everything"), but a bbox that is
     * <i>present yet malformed</i> throws {@link IllegalArgumentException} — mapped to a clean
     * {@code 400} by the global exception handler — instead of being silently ignored.
     *
     * @param bbox the raw {@code minLng,minLat,maxLng,maxLat} query-string value (may be null)
     * @return the parsed {@link Bbox}, or empty when the parameter was not supplied
     * @throws IllegalArgumentException when the supplied bbox is not four comma-separated numbers
     */
    public static Optional<Bbox> parseBboxStrict(String bbox) {
        if (bbox == null || bbox.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(parseBbox(bbox).orElseThrow(() -> new IllegalArgumentException(
                "bbox must be 'minLng,minLat,maxLng,maxLat' (four comma-separated numbers), got: " + bbox)));
    }
}
