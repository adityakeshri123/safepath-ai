package ai.safepath.roadintelligence.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Config for the Google Directions API (candidate routes for {@code /route/safe}).
 * Bound from {@code safepath.google-directions.*} in application.yml, which reads the
 * {@code GOOGLE_MAPS_SERVER_API_KEY} env var (already injected by docker compose).
 *
 * <p>The API key is <b>optional</b> by design: when blank the {@code GoogleDirectionsClient}
 * skips the network call entirely and synthesises deterministic fallback routes, so the service
 * stays demoable in Docker with no key. See {@code GoogleDirectionsClient}.</p>
 *
 * @param apiKey           server-side Google Maps key (env {@code GOOGLE_MAPS_SERVER_API_KEY});
 *                         blank/absent → fallback routes
 * @param baseUrl          Directions API base URL (default the public Google endpoint)
 * @param connectTimeoutMs TCP connect timeout in milliseconds (default 1500)
 * @param readTimeoutMs    socket read timeout in milliseconds (default 3000) — kept short so a
 *                         slow/hung Directions call degrades gracefully to fallback routes
 */
@ConfigurationProperties(prefix = "safepath.google-directions")
public record GoogleDirectionsProperties(
        String apiKey,
        String baseUrl,
        Integer connectTimeoutMs,
        Integer readTimeoutMs) {

    private static final String DEFAULT_BASE_URL = "https://maps.googleapis.com";
    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 1_500;
    private static final int DEFAULT_READ_TIMEOUT_MS = 3_000;

    public GoogleDirectionsProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = DEFAULT_BASE_URL;
        }
        if (connectTimeoutMs == null || connectTimeoutMs <= 0) {
            connectTimeoutMs = DEFAULT_CONNECT_TIMEOUT_MS;
        }
        if (readTimeoutMs == null || readTimeoutMs <= 0) {
            readTimeoutMs = DEFAULT_READ_TIMEOUT_MS;
        }
    }

    /** True when a usable server API key is configured (drives the Google vs fallback decision). */
    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }
}
