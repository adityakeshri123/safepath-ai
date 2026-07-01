package ai.safepath.roadintelligence;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * SafePath AI — road-intelligence-service.
 *
 * <p>Phase 0: this service is the API MOCK. Controllers return realistic canned JSON that
 * matches the frozen public contract in {@code .claude/docs/04-api-spec.md} so Android and
 * the dashboard can build against it before the backend is real.</p>
 *
 * <p>Later phases wire in the {@code AiServiceClient} (risk scoring), Google Directions
 * (safe routes) and Postgres/PostGIS (segments, hazards, precomputed tiles).</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class RoadIntelligenceApplication {

    public static void main(String[] args) {
        SpringApplication.run(RoadIntelligenceApplication.class, args);
    }
}
