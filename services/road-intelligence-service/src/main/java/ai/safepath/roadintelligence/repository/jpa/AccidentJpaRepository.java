package ai.safepath.roadintelligence.repository.jpa;

import ai.safepath.roadintelligence.domain.entity.AccidentEntity;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link AccidentEntity} (the {@code accident} table).
 * Empty at runtime until Phase 7 (gov/news/iRAD ingest); provided so the table is managed by JPA.
 */
public interface AccidentJpaRepository extends JpaRepository<AccidentEntity, Long> {
}
