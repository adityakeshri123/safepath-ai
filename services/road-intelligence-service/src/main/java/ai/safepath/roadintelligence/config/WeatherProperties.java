package ai.safepath.roadintelligence.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Config for real-time weather context enrichment via OpenWeather.
 * Bound from {@code safepath.weather.*} in application.yml, which reads the
 * {@code OPENWEATHER_API_KEY} env var (injected by docker compose).
 *
 * <p><b>The API key is optional by design</b> (Phase 7): when blank — or when the call fails,
 * times out, or returns {@code 401} (a brand-new key can take up to ~1h to activate) — the
 * {@code OpenWeatherClient} returns no weather and the backend keeps its current behaviour of
 * sending {@code context.weather = null} to the ai-service (which then applies its synthetic
 * default). A weather failure must NEVER fail a {@code /risk/score} or {@code /route/safe}
 * request. See 07-risk-engine.md §Context and .claude/docs/engineering-principles.md.</p>
 *
 * <p>Enrichment is scoped to the <b>Bengaluru</b> demo region only ({@link #inBengaluru}); points
 * outside the bounding box are left un-enriched (the ai-service applies its synthetic default).</p>
 *
 * @param apiKey            OpenWeather API key (env {@code OPENWEATHER_API_KEY}); blank/absent →
 *                          no enrichment (synthetic default preserved)
 * @param baseUrl           OpenWeather current-weather API base URL (default the public endpoint)
 * @param connectTimeoutMs  TCP connect timeout in milliseconds (default 1000) — short so a
 *                          slow/hung weather call degrades gracefully instead of stalling scoring
 * @param readTimeoutMs     socket read timeout in milliseconds (default 1500)
 * @param cacheTtlSeconds   how long a fetched condition is trusted before refetching (default 900
 *                          = 15 min; weather changes slowly and the free tier is ~60 calls/min)
 * @param cachePrecision    decimal places used to round lat/lng into a coarse cache cell
 *                          (default 2 ≈ ~1.1 km grid) so we don't call OpenWeather per request
 * @param bboxMinLat        Bengaluru region bounding box — south edge (default 12.7)
 * @param bboxMinLng        Bengaluru region bounding box — west edge (default 77.35)
 * @param bboxMaxLat        Bengaluru region bounding box — north edge (default 13.25)
 * @param bboxMaxLng        Bengaluru region bounding box — east edge (default 77.85)
 */
@ConfigurationProperties(prefix = "safepath.weather")
public record WeatherProperties(
        String apiKey,
        String baseUrl,
        Integer connectTimeoutMs,
        Integer readTimeoutMs,
        Integer cacheTtlSeconds,
        Integer cachePrecision,
        Double bboxMinLat,
        Double bboxMinLng,
        Double bboxMaxLat,
        Double bboxMaxLng) {

    private static final String DEFAULT_BASE_URL = "https://api.openweathermap.org";
    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 1_000;
    private static final int DEFAULT_READ_TIMEOUT_MS = 1_500;
    private static final int DEFAULT_CACHE_TTL_SECONDS = 900; // 15 min
    private static final int DEFAULT_CACHE_PRECISION = 2;      // ~1.1 km cells

    // Generous Bengaluru metro bounding box covering all demo corridors (Silk Board, Marathahalli,
    // Bellandur ORR, Electronic City, HSR, Koramangala). See engineering-principles.md demo scope.
    private static final double DEFAULT_BBOX_MIN_LAT = 12.70;
    private static final double DEFAULT_BBOX_MIN_LNG = 77.35;
    private static final double DEFAULT_BBOX_MAX_LAT = 13.25;
    private static final double DEFAULT_BBOX_MAX_LNG = 77.85;

    public WeatherProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = DEFAULT_BASE_URL;
        }
        if (connectTimeoutMs == null || connectTimeoutMs <= 0) {
            connectTimeoutMs = DEFAULT_CONNECT_TIMEOUT_MS;
        }
        if (readTimeoutMs == null || readTimeoutMs <= 0) {
            readTimeoutMs = DEFAULT_READ_TIMEOUT_MS;
        }
        if (cacheTtlSeconds == null || cacheTtlSeconds <= 0) {
            cacheTtlSeconds = DEFAULT_CACHE_TTL_SECONDS;
        }
        if (cachePrecision == null || cachePrecision < 0) {
            cachePrecision = DEFAULT_CACHE_PRECISION;
        }
        if (bboxMinLat == null) {
            bboxMinLat = DEFAULT_BBOX_MIN_LAT;
        }
        if (bboxMinLng == null) {
            bboxMinLng = DEFAULT_BBOX_MIN_LNG;
        }
        if (bboxMaxLat == null) {
            bboxMaxLat = DEFAULT_BBOX_MAX_LAT;
        }
        if (bboxMaxLng == null) {
            bboxMaxLng = DEFAULT_BBOX_MAX_LNG;
        }
    }

    /** True when a usable OpenWeather key is configured (drives the enrich vs skip decision). */
    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }

    /**
     * True when the point is inside the Bengaluru demo bounding box. Weather enrichment only runs
     * for Bengaluru-region coordinates; anything else is left to the ai-service default.
     */
    public boolean inBengaluru(double lat, double lng) {
        return lat >= bboxMinLat && lat <= bboxMaxLat
                && lng >= bboxMinLng && lng <= bboxMaxLng;
    }
}
