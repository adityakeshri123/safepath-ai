package ai.safepath.roadintelligence.repository.jpa;

import ai.safepath.roadintelligence.domain.entity.RoadSegmentEntity;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link RoadSegmentEntity} (the {@code road_segment} table).
 */
public interface RoadSegmentJpaRepository extends JpaRepository<RoadSegmentEntity, String> {
}
