package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.domain.entity.BlackSpotEntity;
import ai.safepath.roadintelligence.dto.BlackSpot;
import ai.safepath.roadintelligence.repository.jpa.BlackSpotJpaRepository;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Postgres-backed {@link RoadSegmentRepository}: ranks {@code black_spot} rows by severity-weighted
 * danger and adapts them to the public {@link BlackSpot} dashboard DTO. Services keep working
 * unchanged.
 *
 * <p>The DTO's {@code riskScore} is on a 0–10 scale; the table stores {@code danger_weight} on a
 * 0–1 scale, so we multiply by 10 (clamped) — consistent with the rest of the risk API.</p>
 */
@Repository
@Primary
public class JpaRoadSegmentRepository implements RoadSegmentRepository {

    /** Top-N black spots shown in the dashboard summary. */
    private static final int TOP_BLACK_SPOTS = 3;
    private static final double MAX_RISK_SCORE = 10.0;

    private final BlackSpotJpaRepository jpa;

    public JpaRoadSegmentRepository(BlackSpotJpaRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    @Transactional(readOnly = true)
    public List<BlackSpot> findTopBlackSpots(String region) {
        // Region filtering is not modelled in the schema yet; return the global top spots
        // (matches the previous lenient behaviour). Phase 7 can add a region column + filter.
        return jpa.findTopByDanger(PageRequest.of(0, TOP_BLACK_SPOTS)).stream()
                .map(JpaRoadSegmentRepository::toDto)
                .toList();
    }

    private static BlackSpot toDto(BlackSpotEntity e) {
        double riskScore = e.getDangerWeight() != null
                ? Math.min(MAX_RISK_SCORE, Math.max(0.0, e.getDangerWeight() * 10.0))
                : 0.0;
        riskScore = Math.round(riskScore * 10.0) / 10.0;
        int accidents = e.getAccidentCount() != null ? e.getAccidentCount() : 0;
        String name = e.getName() != null ? e.getName() : e.getArea();
        return new BlackSpot(e.getId(), name, riskScore, accidents);
    }
}
