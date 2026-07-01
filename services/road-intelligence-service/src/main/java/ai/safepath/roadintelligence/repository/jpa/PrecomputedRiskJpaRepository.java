package ai.safepath.roadintelligence.repository.jpa;

import ai.safepath.roadintelligence.domain.entity.PrecomputedRiskEntity;
import ai.safepath.roadintelligence.domain.entity.PrecomputedRiskId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * Spring Data JPA repository for {@link PrecomputedRiskEntity} (the {@code precomputed_risk}
 * table, keyed by {@link PrecomputedRiskId}).
 *
 * <p>The heatmap is served per H3 cell; a segment × time-bucket grid may contribute several rows
 * per cell, so callers collapse to the highest-risk row per {@code h3} (done in the JPA-backed
 * {@code PrecomputedRiskRepository} impl). These queries just narrow the working set.</p>
 */
public interface PrecomputedRiskJpaRepository extends JpaRepository<PrecomputedRiskEntity, PrecomputedRiskId> {

    /** All rows that have an H3 cell (drops any malformed rows without one). */
    @Query("SELECT p FROM PrecomputedRiskEntity p WHERE p.h3 IS NOT NULL")
    List<PrecomputedRiskEntity> findAllWithH3();

    /**
     * Rows whose backing segment falls inside the bbox. Joins {@code road_segment} on the
     * {@code segment_id} FK for the lat/lng range test.
     */
    @Query("""
            SELECT p FROM PrecomputedRiskEntity p, RoadSegmentEntity s
            WHERE p.id.segmentId = s.id
              AND p.h3 IS NOT NULL
              AND s.lng >= :minLng AND s.lng <= :maxLng
              AND s.lat >= :minLat AND s.lat <= :maxLat
            """)
    List<PrecomputedRiskEntity> findInBbox(@Param("minLng") double minLng,
                                           @Param("minLat") double minLat,
                                           @Param("maxLng") double maxLng,
                                           @Param("maxLat") double maxLat);

    /** Distinct segments currently classified as high risk in any time bucket. */
    @Query("SELECT COUNT(DISTINCT p.id.segmentId) FROM PrecomputedRiskEntity p WHERE LOWER(p.riskLevel) = 'high'")
    long countDistinctHighRiskSegments();

    /** Mean base risk across the whole precomputed grid (null when the table is empty). */
    @Query("SELECT AVG(p.riskScore) FROM PrecomputedRiskEntity p")
    Double averageRiskScore();
}
