package ai.safepath.roadintelligence.client;

import ai.safepath.roadintelligence.config.WeatherProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client for <a href="https://openweathermap.org/current">OpenWeather's current-weather API</a>
 * — real-time weather <b>context enrichment</b> for the ai-service {@code /predict} call
 * (Phase 7, serving-time only; training keeps synthetic weather priors).
 *
 * <p>Fetches the current condition for a lat/lng and maps OpenWeather's condition group onto the
 * <b>exact</b> weather vocabulary the ai-service understands
 * ({@code clear | cloudy | rain | fog | storm}; see {@code ai-service/training/features.py}
 * {@code WEATHER}). The mapping lives here in Spring so the frozen {@code /predict} contract never
 * has to know OpenWeather's codes.</p>
 *
 * <p><b>Caching:</b> weather changes slowly and the free tier is rate-limited (~60/min), so
 * conditions are cached in-memory for {@code safepath.weather.cache-ttl-seconds} (default 15 min),
 * keyed by a coarse rounded lat/lng cell ({@code safepath.weather.cache-precision}). We therefore
 * call OpenWeather at most once per cell per TTL, not once per request.</p>
 *
 * <p><b>Graceful degradation (critical):</b> {@link #currentCondition} returns
 * {@link Optional#empty()} — never throws — when the key is absent, the call fails/times out, or
 * OpenWeather returns {@code 401} (a brand-new key can take up to ~1h to activate; we treat 401 as
 * "not ready yet", not a bug). Callers then keep the current behaviour of leaving
 * {@code context.weather} unset, which the ai-service resolves to its synthetic default. A weather
 * failure must NEVER fail a {@code /risk/score} or {@code /route/safe} request; failures are logged
 * at info/debug, not error-spammed.</p>
 */
@Component
public class OpenWeatherClient {

    private static final Logger log = LoggerFactory.getLogger(OpenWeatherClient.class);

    // ai-service weather vocabulary (must match ai-service/training/features.py WEATHER exactly).
    static final String WEATHER_CLEAR = "clear";
    static final String WEATHER_CLOUDY = "cloudy";
    static final String WEATHER_RAIN = "rain";
    static final String WEATHER_FOG = "fog";
    static final String WEATHER_STORM = "storm";

    private final WeatherProperties properties;
    private final RestClient restClient;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    public OpenWeatherClient(WeatherProperties properties) {
        this.properties = properties;
        this.restClient = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(clientHttpRequestFactory(properties))
                .build();
    }

    private static ClientHttpRequestFactory clientHttpRequestFactory(WeatherProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeoutMs());
        factory.setReadTimeout(properties.readTimeoutMs());
        return factory;
    }

    /**
     * Current weather condition for a point, as one of the ai-service enum values
     * ({@code clear | cloudy | rain | fog | storm}), or {@link Optional#empty()} when weather is
     * unavailable (no key / not Bengaluru / call failed / {@code 401} activation lag). Never throws.
     *
     * <p>Served from a short-TTL cache keyed by a coarse lat/lng cell; only a cache miss triggers a
     * network call.</p>
     */
    public Optional<String> currentCondition(double lat, double lng) {
        if (!properties.hasApiKey()) {
            log.debug("weather: no OPENWEATHER_API_KEY configured; leaving context.weather unset");
            return Optional.empty();
        }
        if (!properties.inBengaluru(lat, lng)) {
            log.debug("weather: point ({},{}) outside Bengaluru box; skipping enrichment", lat, lng);
            return Optional.empty();
        }

        String cellKey = cacheKey(lat, lng);
        CacheEntry cached = cache.get(cellKey);
        long now = System.currentTimeMillis();
        if (cached != null && !cached.isExpired(now)) {
            return cached.condition();
        }

        Optional<String> condition = fetch(lat, lng);
        // Cache both hits AND misses: a miss (e.g. 401 activation lag) shouldn't hammer the API on
        // every request during the TTL window.
        cache.put(cellKey, new CacheEntry(condition, now + properties.cacheTtlSeconds() * 1000L));
        return condition;
    }

    /** One live OpenWeather call. Returns empty (never throws) on any failure. */
    private Optional<String> fetch(double lat, double lng) {
        try {
            OpenWeatherResponse response = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/data/2.5/weather")
                            .queryParam("lat", lat)
                            .queryParam("lon", lng)
                            .queryParam("appid", properties.apiKey())
                            .build())
                    .retrieve()
                    .body(OpenWeatherResponse.class);

            Optional<String> mapped = mapCondition(response);
            if (mapped.isEmpty()) {
                log.info("weather: OpenWeather returned no usable condition; leaving context.weather unset");
            } else {
                log.debug("weather: OpenWeather condition for ({},{}) -> {}", lat, lng, mapped.get());
            }
            return mapped;
        } catch (RestClientResponseException e) {
            // 401 for a brand-new key can take up to ~1h to activate; treat as "not ready", not a bug.
            if (e.getStatusCode().value() == 401) {
                log.info("weather: OpenWeather returned 401 (key not active yet? new keys can take ~1h); "
                        + "leaving context.weather unset (synthetic default applies)");
            } else {
                log.info("weather: OpenWeather call failed ({}); leaving context.weather unset",
                        e.getStatusCode());
            }
            return Optional.empty();
        } catch (Exception e) {
            // connect/read timeouts, DNS, deserialization — degrade gracefully.
            log.info("weather: OpenWeather call failed ({}); leaving context.weather unset", e.toString());
            return Optional.empty();
        }
    }

    /**
     * Map an OpenWeather current-weather response onto the ai-service weather enum.
     *
     * <p>OpenWeather returns a {@code weather[0].id} condition code and a {@code main} group. We map
     * by the numeric-code ranges (<a href="https://openweathermap.org/weather-conditions">condition
     * codes</a>) because they are the stable, documented contract:</p>
     * <ul>
     *   <li>2xx Thunderstorm → {@code storm}</li>
     *   <li>3xx Drizzle, 5xx Rain → {@code rain}</li>
     *   <li>6xx Snow → {@code rain} (nearest wet-road analogue; snow never occurs in Bengaluru)</li>
     *   <li>7xx Atmosphere (mist/fog/haze/smoke/dust) → {@code fog}</li>
     *   <li>800 Clear → {@code clear}</li>
     *   <li>80x Clouds → {@code cloudy}</li>
     * </ul>
     *
     * @return the mapped enum value, or empty when the response has no usable condition
     */
    static Optional<String> mapCondition(OpenWeatherResponse response) {
        if (response == null || response.weather() == null || response.weather().isEmpty()) {
            return Optional.empty();
        }
        OpenWeatherCondition first = response.weather().get(0);
        if (first == null) {
            return Optional.empty();
        }
        return Optional.of(mapConditionId(first.id(), first.main()));
    }

    /**
     * Map an OpenWeather numeric condition id (with the {@code main} group as a fallback) onto the
     * ai-service weather enum. Package-private for direct unit testing of the mapping table.
     */
    static String mapConditionId(int id, String main) {
        if (id >= 200 && id < 300) {
            return WEATHER_STORM;                 // Thunderstorm
        }
        if (id >= 300 && id < 600) {
            return WEATHER_RAIN;                  // Drizzle (3xx) + Rain (5xx)
        }
        if (id >= 600 && id < 700) {
            return WEATHER_RAIN;                  // Snow → wet-road analogue (n/a in Bengaluru)
        }
        if (id >= 700 && id < 800) {
            return WEATHER_FOG;                   // Mist/Smoke/Haze/Dust/Fog/Sand/Ash/Squall/Tornado
        }
        if (id == 800) {
            return WEATHER_CLEAR;                 // Clear sky
        }
        if (id > 800 && id < 900) {
            return WEATHER_CLOUDY;                // Clouds (801–804)
        }
        // Unknown/absent numeric code: fall back to the coarse `main` group, else clear.
        return mapMainGroup(main);
    }

    /** Fallback mapping from OpenWeather's coarse {@code main} group string. */
    private static String mapMainGroup(String main) {
        if (main == null) {
            return WEATHER_CLEAR;
        }
        return switch (main.trim().toLowerCase(Locale.ROOT)) {
            case "thunderstorm" -> WEATHER_STORM;
            case "drizzle", "rain", "snow" -> WEATHER_RAIN;
            case "mist", "smoke", "haze", "dust", "fog", "sand", "ash", "squall", "tornado" -> WEATHER_FOG;
            case "clouds" -> WEATHER_CLOUDY;
            default -> WEATHER_CLEAR;
        };
    }

    /** Round lat/lng to the configured precision to bucket nearby points into one cache cell. */
    private String cacheKey(double lat, double lng) {
        int p = properties.cachePrecision();
        double factor = Math.pow(10, p);
        double rLat = Math.round(lat * factor) / factor;
        double rLng = Math.round(lng * factor) / factor;
        return rLat + "," + rLng;
    }

    /** A cached condition (or cached miss) with an absolute expiry in epoch millis. */
    private record CacheEntry(Optional<String> condition, long expiresAtMillis) {
        boolean isExpired(long nowMillis) {
            return nowMillis >= expiresAtMillis;
        }
    }

    // --- Minimal OpenWeather current-weather wire DTOs (only the fields we consume) ---

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OpenWeatherResponse(List<OpenWeatherCondition> weather) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OpenWeatherCondition(int id, String main, String description) {
    }
}
