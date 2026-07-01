package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.dto.Hazard;

import java.util.List;
import java.util.Optional;

/**
 * Data-access contract for community hazards. See 04-api-spec.md §4, §5.
 *
 * <p>Phase 0: backed by an in-memory store ({@link InMemoryHazardRepository}) so the mock is
 * stateful. Later phases replace the impl with Spring Data JPA over PostGIS without touching
 * the service layer.</p>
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
