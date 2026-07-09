package ai.safepath.roadintelligence.service;

import ai.safepath.roadintelligence.client.OpenWeatherClient;
import ai.safepath.roadintelligence.dto.Point;
import ai.safepath.roadintelligence.dto.RequestContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

/**
 * Enriches the {@link RequestContext} sent to the ai-service {@code /predict} call with REAL
 * current weather for the relevant Bengaluru location (Phase 7, serving-time only).
 *
 * <p>This is context enrichment parallel to how {@link RiskService} merges active community
 * hazards: Spring owns real-time signals; the ai-service stays a frozen numeric predictor. The
 * public {@code /api/v1} contract is unchanged — {@code context.weather} already exists and is
 * documented as "backend fills from weather API if absent" (04-api-spec.md §1).</p>
 *
 * <p><b>Precedence — caller-supplied wins.</b> If the caller already provided
 * {@code context.weather}, we keep it untouched (needed for the demo/scripted mode). Only when it
 * is absent do we fetch from OpenWeather, and only for Bengaluru-region coordinates. If OpenWeather
 * is unavailable (no key / failure / {@code 401} activation lag), the weather stays unset and the
 * ai-service applies its synthetic default — scoring is never blocked.</p>
 *
 * <p><b>Timestamp is always present (Phase 7 fix).</b> The ai-service {@code /predict} schema
 * <em>requires</em> {@code context.timestamp}; a context that carries {@code weather} but no
 * {@code timestamp} is rejected with a {@code 422}, which would collapse the whole request to the
 * neutral fallback score. Since the backend owns context enrichment, it must send a <b>complete,
 * valid</b> context: every context this enricher returns is guaranteed to carry a {@code timestamp},
 * defaulting to <b>now in {@code Asia/Kolkata}</b> (the demo timezone the risk model buckets
 * time-of-day against) when the caller supplied none. Caller-supplied timestamps are preserved.</p>
 */
@Service
public class WeatherEnricher {

    private static final Logger log = LoggerFactory.getLogger(WeatherEnricher.class);

    /**
     * Demo timezone. The risk model buckets time-of-day in local Bengaluru time, so a defaulted
     * timestamp must reflect {@code Asia/Kolkata} "now", not the container's UTC clock.
     */
    private static final ZoneId DEMO_ZONE = ZoneId.of("Asia/Kolkata");

    private final OpenWeatherClient openWeatherClient;

    public WeatherEnricher(OpenWeatherClient openWeatherClient) {
        this.openWeatherClient = openWeatherClient;
    }

    /**
     * Return a context whose {@code weather} is populated from real-time OpenWeather data for the
     * given representative point (unless the caller already supplied one) and whose
     * {@code timestamp} is always present (defaulted to {@code Asia/Kolkata} "now" when absent).
     *
     * <p>Every return path guarantees a non-null {@code timestamp} so the ai-service {@code /predict}
     * schema (which requires it) never rejects the enriched context with a {@code 422}.</p>
     *
     * @param context the caller-supplied context (may be {@code null})
     * @param lat     representative latitude for the weather lookup
     * @param lng     representative longitude for the weather lookup
     * @return a context carrying a valid {@code timestamp}, with {@code weather} enriched when the
     *         caller left it blank and OpenWeather is available; never {@code null}
     */
    public RequestContext enrich(RequestContext context, Double lat, Double lng) {
        if (callerSuppliedWeather(context)) {
            // Caller wins — critical for the demo/scripted mode where weather is scripted — but we
            // still guarantee a timestamp so a caller-supplied weather-only context stays valid.
            return ensureTimestamp(context);
        }
        if (lat == null || lng == null) {
            return ensureTimestamp(context);
        }

        Optional<String> condition = openWeatherClient.currentCondition(lat, lng);
        if (condition.isEmpty()) {
            // No key / not Bengaluru / call failed / 401 activation lag — weather stays unset
            // (ai-service applies its synthetic default), but the timestamp is still guaranteed.
            return ensureTimestamp(context);
        }

        String weather = condition.get();
        log.debug("weather: enriched context.weather -> {} for ({},{})", weather, lat, lng);
        String timestamp = context != null ? context.timestamp() : null;
        String trafficDensity = context != null ? context.trafficDensity() : null;
        return new RequestContext(defaultedTimestamp(timestamp), weather, trafficDensity);
    }

    /**
     * Enrich using the first usable point of a batch as the representative location. All points in
     * a single request are in the same viewport/corridor, so one weather lookup covers them; this
     * also keeps us to a single (cached) OpenWeather call per request.
     *
     * <p>Like {@link #enrich}, every return path guarantees a non-null {@code timestamp}.</p>
     */
    public RequestContext enrichForPoints(RequestContext context, List<Point> points) {
        if (callerSuppliedWeather(context) || points == null || points.isEmpty()) {
            return ensureTimestamp(context);
        }
        for (Point point : points) {
            if (point != null && point.lat() != null && point.lng() != null) {
                return enrich(context, point.lat(), point.lng());
            }
        }
        return ensureTimestamp(context);
    }

    private boolean callerSuppliedWeather(RequestContext context) {
        return context != null && context.weather() != null && !context.weather().isBlank();
    }

    /**
     * Guarantee the outgoing context carries a {@code timestamp}. Returns the context unchanged when
     * it already has one; otherwise fills in {@code Asia/Kolkata} "now" (creating a context when the
     * caller supplied {@code null}). Preserves any caller-supplied {@code weather}/{@code trafficDensity}.
     */
    private RequestContext ensureTimestamp(RequestContext context) {
        if (context == null) {
            return new RequestContext(nowInDemoZone(), null, null);
        }
        if (context.timestamp() != null && !context.timestamp().isBlank()) {
            return context;
        }
        return new RequestContext(nowInDemoZone(), context.weather(), context.trafficDensity());
    }

    /** The given timestamp, or {@code Asia/Kolkata} "now" when it is blank/absent. */
    private String defaultedTimestamp(String timestamp) {
        return (timestamp != null && !timestamp.isBlank()) ? timestamp : nowInDemoZone();
    }

    /** Current time in the demo timezone as an ISO-8601 string with offset (e.g. {@code +05:30}). */
    private String nowInDemoZone() {
        return OffsetDateTime.now(DEMO_ZONE).toString();
    }
}
