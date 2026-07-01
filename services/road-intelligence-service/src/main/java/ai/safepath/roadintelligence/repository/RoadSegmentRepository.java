package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.dto.BlackSpot;

import java.util.List;

/**
 * Data-access contract for road segments (accident black spots + risk aggregates). See
 * 04-api-spec.md §5.
 *
 * <p>Phase 0: backed by an in-memory store ({@link InMemoryRoadSegmentRepository})
 * returning the same canned black spots as before. Later phases replace it with Spring Data
 * JPA over PostGIS (segments + historical accident counts).</p>
 */
public interface RoadSegmentRepository {

    /**
     * Top accident black spots for the dashboard summary, ranked by risk.
     *
     * @param region region id (may be null — lenient in Phase 0)
     */
    List<BlackSpot> findTopBlackSpots(String region);
}
