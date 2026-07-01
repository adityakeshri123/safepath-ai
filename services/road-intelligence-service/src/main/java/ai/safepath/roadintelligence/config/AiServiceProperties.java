package ai.safepath.roadintelligence.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Config for the downstream Python AI service.
 * Bound from {@code safepath.ai-service.*} in application.yml, which in turn reads the
 * {@code AI_SERVICE_URL} env var (default {@code http://localhost:8000}).
 */
@ConfigurationProperties(prefix = "safepath.ai-service")
public record AiServiceProperties(String url) {
}
