package ai.safepath.roadintelligence.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Config for the downstream Python AI service.
 * Bound from {@code safepath.ai-service.*} in application.yml, which in turn reads the
 * {@code AI_SERVICE_URL} env var (default {@code http://localhost:8000}).
 *
 * @param url             base URL of the ai-service (env {@code AI_SERVICE_URL})
 * @param connectTimeoutMs TCP connect timeout in milliseconds (default 1000)
 * @param readTimeoutMs    socket read timeout in milliseconds (default 2000) — kept short so a
 *                         slow/hung ML call degrades gracefully instead of stalling the request
 */
@ConfigurationProperties(prefix = "safepath.ai-service")
public record AiServiceProperties(String url, Integer connectTimeoutMs, Integer readTimeoutMs) {

    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 1_000;
    private static final int DEFAULT_READ_TIMEOUT_MS = 2_000;

    public AiServiceProperties {
        if (connectTimeoutMs == null || connectTimeoutMs <= 0) {
            connectTimeoutMs = DEFAULT_CONNECT_TIMEOUT_MS;
        }
        if (readTimeoutMs == null || readTimeoutMs <= 0) {
            readTimeoutMs = DEFAULT_READ_TIMEOUT_MS;
        }
    }
}
