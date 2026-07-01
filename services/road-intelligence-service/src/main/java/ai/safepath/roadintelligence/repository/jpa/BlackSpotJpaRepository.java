package ai.safepath.roadintelligence.repository.jpa;

import ai.safepath.roadintelligence.domain.entity.BlackSpotEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

/**
 * Spring Data JPA repository for {@link BlackSpotEntity} (the {@code black_spot} table).
 */
public interface BlackSpotJpaRepository extends JpaRepository<BlackSpotEntity, String> {

    /**
     * Black spots ranked by severity-weighted danger (nulls last), for the dashboard summary.
     * Use a {@link Pageable} to cap the list to the top N.
     */
    @Query("""
            SELECT b FROM BlackSpotEntity b
            ORDER BY b.dangerWeight DESC NULLS LAST, b.accidentCount DESC NULLS LAST
            """)
    List<BlackSpotEntity> findTopByDanger(Pageable pageable);
}
