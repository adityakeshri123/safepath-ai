package ai.safepath.roadintelligence.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Encoder/decoder for the <a href="https://developers.google.com/maps/documentation/utilities/polylinealgorithm">
 * Google Encoded Polyline Algorithm Format</a> (precision 5).
 *
 * <p>Used to (a) decode candidate route polylines returned by Google Directions into a list of
 * lat/lng points we can sample for risk, and (b) encode the deterministic fallback routes we
 * synthesise when no Google key is available — so the app receives the same wire format either
 * way. Coordinates are decimal degrees; the standard algorithm rounds to 1e-5 (≈1.1m).</p>
 */
public final class PolylineCodec {

    /** Standard Google polyline precision: 5 decimal places. */
    private static final double PRECISION = 1e5;

    private PolylineCodec() {
        // Utility class — no instances.
    }

    /** A decoded lat/lng vertex from a polyline. */
    public record LatLng(double lat, double lng) {
    }

    /**
     * Encode a sequence of lat/lng points into a Google-format polyline string.
     *
     * @param points ordered vertices (decimal degrees); null/empty yields an empty string
     * @return the encoded polyline (ASCII), never {@code null}
     */
    public static String encode(List<LatLng> points) {
        StringBuilder sb = new StringBuilder();
        if (points == null || points.isEmpty()) {
            return sb.toString();
        }
        long prevLat = 0;
        long prevLng = 0;
        for (LatLng p : points) {
            long lat = Math.round(p.lat() * PRECISION);
            long lng = Math.round(p.lng() * PRECISION);
            encodeValue(lat - prevLat, sb);
            encodeValue(lng - prevLng, sb);
            prevLat = lat;
            prevLng = lng;
        }
        return sb.toString();
    }

    /**
     * Decode a Google-format polyline string into its lat/lng vertices.
     *
     * <p>Lenient: a null/blank/malformed string yields an empty list rather than throwing, so a
     * surprising body from Google can never {@code 500} the route request.</p>
     *
     * @param encoded the encoded polyline (may be null)
     * @return decoded vertices in order (never {@code null})
     */
    public static List<LatLng> decode(String encoded) {
        List<LatLng> points = new ArrayList<>();
        if (encoded == null || encoded.isBlank()) {
            return points;
        }
        int index = 0;
        int len = encoded.length();
        long lat = 0;
        long lng = 0;
        try {
            while (index < len) {
                long[] latResult = decodeValue(encoded, index);
                lat += latResult[0];
                index = (int) latResult[1];

                long[] lngResult = decodeValue(encoded, index);
                lng += lngResult[0];
                index = (int) lngResult[1];

                points.add(new LatLng(lat / PRECISION, lng / PRECISION));
            }
        } catch (RuntimeException e) {
            // Truncated/corrupt input: return whatever decoded cleanly so far.
            return points;
        }
        return points;
    }

    /** Encode one signed integer coordinate delta into {@code sb}. */
    private static void encodeValue(long value, StringBuilder sb) {
        long v = value < 0 ? ~(value << 1) : (value << 1);
        while (v >= 0x20) {
            sb.append((char) ((int) ((0x20 | (v & 0x1f)) + 63)));
            v >>= 5;
        }
        sb.append((char) ((int) (v + 63)));
    }

    /**
     * Decode one value starting at {@code startIndex}.
     *
     * @return {@code [decodedDelta, nextIndex]}
     */
    private static long[] decodeValue(String encoded, int startIndex) {
        int index = startIndex;
        long result = 0;
        int shift = 0;
        int b;
        do {
            b = encoded.charAt(index++) - 63;
            result |= (long) (b & 0x1f) << shift;
            shift += 5;
        } while (b >= 0x20);
        long delta = ((result & 1) != 0) ? ~(result >> 1) : (result >> 1);
        return new long[]{delta, index};
    }
}
