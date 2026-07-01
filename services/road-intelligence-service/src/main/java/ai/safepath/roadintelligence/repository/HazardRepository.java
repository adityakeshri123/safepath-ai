package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.dto.Hazard;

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

    /** Persist a new hazard and return it (with its generated id). */
    Hazard save(Hazard hazard);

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
