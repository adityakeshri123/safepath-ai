package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.domain.HazardType;
import ai.safepath.roadintelligence.domain.entity.HazardEntity;
import ai.safepath.roadintelligence.dto.Hazard;
import ai.safepath.roadintelligence.repository.jpa.HazardJpaRepository;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Postgres-backed {@link HazardRepository}: adapts {@link HazardEntity} rows to the public
 * {@link Hazard} DTO the service layer already uses, so services keep working unchanged.
 *
 * <p>Marked {@link Primary} so it is the sole {@link HazardRepository} bean (the in-memory
 * implementations have been removed). Ids are DB/Hibernate-generated UUIDs, exposed as strings.</p>
 */
@Repository
@Primary
public class JpaHazardRepository implements HazardRepository {

    private final HazardJpaRepository jpa;

    public JpaHazardRepository(HazardJpaRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    @Transactional
    public Hazard create(NewHazard report) {
        HazardEntity entity = new HazardEntity();
        // Let Hibernate generate the UUID (compatible with the DB uuid default).
        entity.setType(report.type() != null ? report.type().json() : HazardType.OTHER.json());
        entity.setDescription(report.description());
        entity.setStatus("active");
        entity.setVotes(0);
        entity.setLat(report.lat());
        entity.setLng(report.lng());
        entity.setReportedAt(report.reportedAt() != null ? report.reportedAt() : OffsetDateTime.now());
        entity.setClientId(report.clientId());
        HazardEntity saved = jpa.save(entity);
        return toDto(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Hazard> findByClientKey(String clientId, OffsetDateTime reportedAt, HazardType type) {
        String typeJson = (type != null ? type : HazardType.OTHER).json();
        return jpa.findFirstByClientIdAndReportedAtAndType(clientId, reportedAt, typeJson)
                .map(JpaHazardRepository::toDto);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Hazard> findAll() {
        return jpa.findAll().stream().map(JpaHazardRepository::toDto).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Hazard> findInBbox(double minLng, double minLat, double maxLng, double maxLat) {
        return jpa.findInBbox(minLng, minLat, maxLng, maxLat).stream()
                .map(JpaHazardRepository::toDto)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Hazard> findByStatus(String status) {
        return jpa.findByStatusIgnoreCase(status).stream()
                .map(JpaHazardRepository::toDto)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Hazard> findById(String id) {
        return parseId(id).flatMap(jpa::findById).map(JpaHazardRepository::toDto);
    }

    @Override
    @Transactional
    public Optional<Hazard> incrementVotes(String id) {
        return parseId(id)
                .flatMap(jpa::findById)
                .map(entity -> {
                    entity.setVotes(entity.getVotes() + 1);
                    return toDto(jpa.save(entity));
                });
    }

    @Override
    @Transactional(readOnly = true)
    public long countActive() {
        return jpa.countByStatusIgnoreCase("active");
    }

    private static Optional<UUID> parseId(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(id.trim()));
        } catch (IllegalArgumentException e) {
            // Non-UUID id (e.g. an old mock "hz_..." value) → no match.
            return Optional.empty();
        }
    }

    private static Hazard toDto(HazardEntity e) {
        return new Hazard(
                e.getId() != null ? e.getId().toString() : null,
                e.getLat(),
                e.getLng(),
                parseType(e.getType()),
                e.getVotes(),
                e.getStatus());
    }

    private static HazardType parseType(String raw) {
        if (raw == null || raw.isBlank()) {
            return HazardType.OTHER;
        }
        try {
            return HazardType.fromJson(raw);
        } catch (IllegalArgumentException e) {
            return HazardType.OTHER;
        }
    }
}
