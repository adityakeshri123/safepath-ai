package ai.safepath.roadintelligence.client;

import ai.safepath.roadintelligence.config.GoogleDirectionsProperties;
import ai.safepath.roadintelligence.dto.Point;
import ai.safepath.roadintelligence.util.GeoUtils;
import ai.safepath.roadintelligence.util.PolylineCodec;
import ai.safepath.roadintelligence.util.PolylineCodec.LatLng;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;

/**
 * Client for the <a href="https://developers.google.com/maps/documentation/directions">Google
 * Directions API</a> — the source of candidate routes for {@code /route/safe}. Calls the API with
 * {@code alternatives=true} using the {@code GOOGLE_MAPS_SERVER_API_KEY} server key.
 *
 * <p><b>Graceful degradation (no-key / failure fallback):</b> if the key is blank, or the call
 * fails / times out / returns a non-{@code OK} status or an empty body, this client synthesises
 * <em>two deterministic candidate routes</em> between origin and destination — a near-direct route
 * and a slightly offset detour — each encoded as a standard Google polyline. This keeps
 * {@code /route/safe} returning {@code 200} with two risk-scored routes in Docker with no key, and
 * lets the service transparently use Google when a key is present. The chosen path (GOOGLE vs
 * FALLBACK) is logged.</p>
 */
@Component
public class GoogleDirectionsClient {

    private static final Logger log = LoggerFactory.getLogger(GoogleDirectionsClient.class);

    /** Google returns this status string on a successful lookup. */
    private static final String STATUS_OK = "OK";
    /** Number of intermediate points used to shape a synthesised fallback polyline. */
    private static final int FALLBACK_POLYLINE_POINTS = 10;
    /** Lateral offset (fraction of the origin→destination span) for the detour candidate. */
    private static final double FALLBACK_DETOUR_OFFSET = 0.18;
    /** Nominal average driving speed (km/h) used to estimate fallback ETAs. */
    private static final double FALLBACK_AVG_SPEED_KMH = 26.0;
    /** Fallback route distance is padded above straight-line to approximate real road winding. */
    private static final double FALLBACK_DIRECT_ROAD_FACTOR = 1.25;
    private static final double FALLBACK_DETOUR_ROAD_FACTOR = 1.45;

    private final GoogleDirectionsProperties properties;
    private final RestClient restClient;

    public GoogleDirectionsClient(GoogleDirectionsProperties properties) {
        this.properties = properties;
        this.restClient = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(clientHttpRequestFactory(properties))
                .build();
    }

    private static ClientHttpRequestFactory clientHttpRequestFactory(GoogleDirectionsProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeoutMs());
        factory.setReadTimeout(properties.readTimeoutMs());
        return factory;
    }

    /**
     * One candidate route: its overview polyline plus Google's own ETA/distance estimates.
     *
     * @param polyline   encoded overview polyline (Google format, precision 5)
     * @param etaMinutes travel-time estimate in minutes
     * @param distanceKm route distance in kilometres
     */
    public record RouteCandidate(String polyline, int etaMinutes, double distanceKm) {
    }

    /**
     * Fetch candidate routes between origin and destination.
     *
     * <p>Never throws and never returns empty: on any problem (no key, transport error, timeout,
     * non-OK status, empty body) it returns the deterministic fallback candidates so the caller
     * can always score and return two routes.</p>
     *
     * @param origin      trip start (lat/lng required)
     * @param destination trip end (lat/lng required)
     * @return at least two candidate routes (never {@code null}, never empty)
     */
    public List<RouteCandidate> fetchRoutes(Point origin, Point destination) {
        if (!properties.hasApiKey()) {
            log.info("route/safe: no GOOGLE_MAPS_SERVER_API_KEY configured; using FALLBACK candidate routes");
            return fallbackRoutes(origin, destination);
        }
        try {
            DirectionsResponse response = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/maps/api/directions/json")
                            .queryParam("origin", origin.lat() + "," + origin.lng())
                            .queryParam("destination", destination.lat() + "," + destination.lng())
                            .queryParam("alternatives", "true")
                            .queryParam("mode", "driving")
                            .queryParam("key", properties.apiKey())
                            .build())
                    .retrieve()
                    .body(DirectionsResponse.class);

            List<RouteCandidate> candidates = mapCandidates(response);
            if (candidates.isEmpty()) {
                log.warn("route/safe: Google Directions returned no usable routes (status={}); using FALLBACK",
                        response != null ? response.status() : "null");
                return fallbackRoutes(origin, destination);
            }
            log.info("route/safe: using GOOGLE Directions candidate routes (count={})", candidates.size());
            return candidates;
        } catch (Exception e) {
            // connect/read timeouts, 4xx/5xx, deserialization failures — degrade to fallback.
            log.warn("route/safe: Google Directions call failed ({}); using FALLBACK candidate routes",
                    e.toString());
            return fallbackRoutes(origin, destination);
        }
    }

    /** Map a Google Directions response into our candidate list; drops routes without a polyline. */
    private List<RouteCandidate> mapCandidates(DirectionsResponse response) {
        List<RouteCandidate> candidates = new ArrayList<>();
        if (response == null || !STATUS_OK.equalsIgnoreCase(response.status()) || response.routes() == null) {
            return candidates;
        }
        for (DirectionsRoute route : response.routes()) {
            if (route == null || route.overviewPolyline() == null
                    || route.overviewPolyline().points() == null
                    || route.overviewPolyline().points().isBlank()) {
                continue;
            }
            long meters = 0;
            long seconds = 0;
            if (route.legs() != null) {
                for (DirectionsLeg leg : route.legs()) {
                    if (leg == null) {
                        continue;
                    }
                    if (leg.distance() != null) {
                        meters += leg.distance().value();
                    }
                    if (leg.duration() != null) {
                        seconds += leg.duration().value();
                    }
                }
            }
            int etaMinutes = (int) Math.max(1, Math.round(seconds / 60.0));
            double distanceKm = round1(meters / 1000.0);
            candidates.add(new RouteCandidate(route.overviewPolyline().points(), etaMinutes, distanceKm));
        }
        return candidates;
    }

    /**
     * Build two deterministic candidate routes when Google is unavailable:
     * <ol>
     *   <li>a near-direct route (straight interpolation origin→destination), and</li>
     *   <li>a slightly offset detour (interpolation bowed perpendicular to the direct line).</li>
     * </ol>
     * Both are encoded as standard Google polylines and given plausible ETA/distance estimates
     * derived from the great-circle distance, so the downstream scorer treats them like real
     * alternatives.
     */
    private List<RouteCandidate> fallbackRoutes(Point origin, Point destination) {
        double oLat = origin.lat();
        double oLng = origin.lng();
        double dLat = destination.lat();
        double dLng = destination.lng();

        double straightKm = GeoUtils.haversineMeters(oLat, oLng, dLat, dLng) / 1000.0;

        List<LatLng> directPts = interpolate(oLat, oLng, dLat, dLng, 0.0);
        List<LatLng> detourPts = interpolate(oLat, oLng, dLat, dLng, FALLBACK_DETOUR_OFFSET);

        double directKm = round1(Math.max(0.1, straightKm * FALLBACK_DIRECT_ROAD_FACTOR));
        double detourKm = round1(Math.max(0.1, straightKm * FALLBACK_DETOUR_ROAD_FACTOR));

        RouteCandidate direct = new RouteCandidate(
                PolylineCodec.encode(directPts), etaMinutes(directKm), directKm);
        RouteCandidate detour = new RouteCandidate(
                PolylineCodec.encode(detourPts), etaMinutes(detourKm), detourKm);
        return List.of(direct, detour);
    }

    /**
     * Interpolate {@value #FALLBACK_POLYLINE_POINTS} points from origin to destination. A non-zero
     * {@code offsetFraction} bows the path sideways (perpendicular to the direct line) at the
     * midpoint, producing a distinct detour candidate.
     */
    private List<LatLng> interpolate(double oLat, double oLng, double dLat, double dLng,
                                     double offsetFraction) {
        List<LatLng> pts = new ArrayList<>(FALLBACK_POLYLINE_POINTS + 1);
        double perpLat = -(dLng - oLng);
        double perpLng = (dLat - oLat);
        for (int i = 0; i <= FALLBACK_POLYLINE_POINTS; i++) {
            double t = (double) i / FALLBACK_POLYLINE_POINTS;
            // Half-sine bow: zero at the endpoints, maximal at the midpoint.
            double bow = offsetFraction * Math.sin(Math.PI * t);
            double lat = oLat + (dLat - oLat) * t + perpLat * bow;
            double lng = oLng + (dLng - oLng) * t + perpLng * bow;
            pts.add(new LatLng(lat, lng));
        }
        return pts;
    }

    private static int etaMinutes(double distanceKm) {
        return (int) Math.max(1, Math.round(distanceKm / FALLBACK_AVG_SPEED_KMH * 60.0));
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    // --- Minimal Google Directions wire DTOs (only the fields we consume) ---

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record DirectionsResponse(String status, List<DirectionsRoute> routes) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record DirectionsRoute(
            @JsonProperty("overview_polyline") OverviewPolyline overviewPolyline,
            List<DirectionsLeg> legs) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record OverviewPolyline(String points) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record DirectionsLeg(TextValue distance, TextValue duration) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record TextValue(String text, long value) {
    }
}
