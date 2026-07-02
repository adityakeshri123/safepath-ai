package ai.safepath.roadintelligence.repository.jpa;

import ai.safepath.roadintelligence.domain.entity.HazardEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link HazardEntity} (the {@code hazard} table).
 *
 * <p>The bbox query is a plain lat/lng range filter (matches the previous in-memory behaviour);
 * a PostGIS spatial query can replace it later without touching callers.</p>
 */
public interface HazardJpaRepository extends JpaRepository<HazardEntity, UUID> {

    List<HazardEntity> findByStatusIgnoreCase(String status);

    /** Offline-sync dedupe lookup on the (client_id, reported_at, type) key. */
    Optional<HazardEntity> findFirstByClientIdAndReportedAtAndType(
            String clientId, OffsetDateTime reportedAt, String type);

    long countByStatusIgnoreCase(String status);

    @Query("""
            SELECT h FROM HazardEntity h
            WHERE h.lng >= :minLng AND h.lng <= :maxLng
              AND h.lat >= :minLat AND h.lat <= :maxLat
            """)
    List<HazardEntity> findInBbox(@Param("minLng") double minLng,
                                  @Param("minLat") double minLat,
                                  @Param("maxLng") double maxLng,
                                  @Param("maxLat") double maxLat);
}
