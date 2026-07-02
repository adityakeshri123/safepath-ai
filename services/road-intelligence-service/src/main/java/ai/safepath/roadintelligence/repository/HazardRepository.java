package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.domain.HazardType;
import ai.safepath.roadintelligence.dto.Hazard;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Data-access contract for community hazards. See 04-api-spec.md §4, §5.
 *
 * <p>Backed by Postgres via {@code JpaHazardRepository} (Spring Data JPA over the {@code hazard}
 * table). The service layer depends only on this interface, so the datastore can evolve
 * (e.g. PostGIS spatial queries) without touching it.</p>
 */
public interface HazardRepository {

    /**
     * A new hazard report to persist. Internal creation shape (not an API DTO): the datastore
     * assigns the id, status ({@code active}) and initial votes ({@code 0}).
     *
     * @param reportedAt when the report was made; {@code null} means "now"
     * @param clientId   reporting device id, kept for offline-sync dedupe (nullable)
     */
    record NewHazard(
            double lat,
            double lng,
            HazardType type,
            String description,
            OffsetDateTime reportedAt,
            String clientId
    ) {
    }

    /** Persist a new hazard report and return the stored hazard (with its generated id). */
    Hazard create(NewHazard report);

    /**
     * Offline-sync dedupe lookup: the hazard previously created from the same report, identified
     * by the ({@code clientId}, {@code reportedAt}, {@code type}) key. Empty when none exists.
     */
    Optional<Hazard> findByClientKey(String clientId, OffsetDateTime reportedAt, HazardType type);

    /** All active hazards. */
    List<Hazard> findAll();

    /**
     * Hazards whose location falls inside the given bounding box.
     *
     * @param minLng,minLat,maxLng,maxLat viewport corners
     */
    List<Hazard> findInBbox(double minLng, double minLat, double maxLng, double maxLat);

    /** Hazards filtered by status (e.g. "active"), for the triage queue. */
    List<Hazard> findByStatus(String status);

    /** Look up a single hazard by id. */
    Optional<Hazard> findById(String id);

    /** Increment the vote tally for a hazard and return the updated record. */
    Optional<Hazard> incrementVotes(String id);

    /** Total number of active hazards (for dashboard counts). */
    long countActive();
}
