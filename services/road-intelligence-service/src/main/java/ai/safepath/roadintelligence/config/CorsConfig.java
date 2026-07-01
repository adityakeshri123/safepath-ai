package ai.safepath.roadintelligence.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.lang.NonNull;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * CORS for the React dashboard (Vite dev server on http://localhost:5173).
 * Applies to the public API surface (/api/**). Actuator is intentionally left same-origin.
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

    private static final String DASHBOARD_ORIGIN = "http://localhost:5173";

    @Override
    public void addCorsMappings(@NonNull CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOrigins(DASHBOARD_ORIGIN)
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)
                .maxAge(3600);
    }
}
