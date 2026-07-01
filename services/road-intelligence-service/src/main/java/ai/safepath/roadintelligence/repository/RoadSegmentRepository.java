package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.dto.BlackSpot;

import java.util.List;

/**
 * Data-access contract for road segments (accident black spots + risk aggregates). See
 * 04-api-spec.md §5.
 *
 * <p>Backed by Postgres via {@code JpaRoadSegmentRepository} (Spring Data JPA over the
 * {@code black_spot} table), ranking curated hotspots by severity-weighted danger.</p>
 */
public interface RoadSegmentRepository {

    /**
     * Top accident black spots for the dashboard summary, ranked by risk.
     *
     * @param region region id (may be null — lenient in Phase 0)
     */
    List<BlackSpot> findTopBlackSpots(String region);
}
