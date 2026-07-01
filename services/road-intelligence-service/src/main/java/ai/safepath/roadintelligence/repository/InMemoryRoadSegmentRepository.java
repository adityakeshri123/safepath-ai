package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.dto.BlackSpot;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * In-memory {@link RoadSegmentRepository} returning the same canned black spots the mock
 * served before.
 *
 * <p>TODO Phase 1/3: replace with Spring Data JPA over PostGIS — rank segments by aggregated
 * risk + historical accident counts, filtered by region.</p>
 */
@Repository
public class InMemoryRoadSegmentRepository implements RoadSegmentRepository {

    // Canned top black spots (matches the previous dashboard mock).
    private static final List<BlackSpot> TOP_BLACK_SPOTS = List.of(
            new BlackSpot("seg_9", "Silk Board Junction", 9.4, 212),
            new BlackSpot("seg_14", "Marathahalli Bridge", 8.9, 176),
            new BlackSpot("seg_21", "Bellandur ORR", 8.1, 143)
    );

    @Override
    public List<BlackSpot> findTopBlackSpots(String region) {
        // Phase 0: region is accepted but ignored; return the canned black spots.
        return TOP_BLACK_SPOTS;
    }
}
