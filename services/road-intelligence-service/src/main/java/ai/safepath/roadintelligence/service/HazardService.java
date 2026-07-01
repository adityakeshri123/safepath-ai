package ai.safepath.roadintelligence.service;

import ai.safepath.roadintelligence.dto.Hazard;
import ai.safepath.roadintelligence.dto.HazardCreatedResponse;
import ai.safepath.roadintelligence.dto.HazardListResponse;
import ai.safepath.roadintelligence.dto.HazardReportRequest;
import ai.safepath.roadintelligence.dto.HazardVoteResponse;
import ai.safepath.roadintelligence.exception.NotFoundException;
import ai.safepath.roadintelligence.repository.HazardRepository;
import ai.safepath.roadintelligence.repository.InMemoryHazardRepository;
import ai.safepath.roadintelligence.util.GeoUtils;
import ai.safepath.roadintelligence.util.GeoUtils.Bbox;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Business logic for community hazards, backed end-to-end by {@link HazardRepository} so the
 * mock is stateful. See 04-api-spec.md §4, §5.
 *
 * <p>POST creates + stores, GET lists (all or by bbox), vote increments. This proves the
 * controller → service → repository wiring.</p>
 */
@Service
public class HazardService {

    private final HazardRepository hazardRepository;

    public HazardService(HazardRepository hazardRepository) {
        this.hazardRepository = hazardRepository;
    }

    /**
     * Submit a hazard report: create and store a new active hazard, return its id + status.
     *
     * <p>TODO Phase 1: dedupe on clientId and persist reportedAt/description to
     * Postgres/PostGIS.</p>
     */
    public HazardCreatedResponse report(HazardReportRequest request) {
        String id = generateId();
        Hazard created = new Hazard(
                id,
                request.lat(),
                request.lng(),
                request.type(),
                0,
                "active"
        );
        Hazard stored = hazardRepository.save(created);
        return new HazardCreatedResponse(stored.id(), stored.status());
    }

    /**
     * Active hazards in a viewport. Filters by bbox when a well-formed one is supplied;
     * otherwise returns all stored hazards.
     *
     * @param bbox  {minLng},{minLat},{maxLng},{maxLat}
     * @param since ISO timestamp for offline-sync delta (optional; ignored in Phase 0)
     *
     * <p>TODO Phase 1: honour {@code since} for offline-sync deltas.</p>
     */
    public HazardListResponse list(String bbox, String since) {
        Optional<Bbox> box = GeoUtils.parseBbox(bbox);
        List<Hazard> hazards = box
                .map(b -> hazardRepository.findInBbox(b.minLng(), b.minLat(), b.maxLng(), b.maxLat()))
                .orElseGet(hazardRepository::findAll);
        return new HazardListResponse(hazards);
    }

    /**
     * Hazard triage queue filtered by status (defaults handled by the controller).
     *
     * <p>TODO Phase 1: paginate + re-evaluate status (expire stale hazards).</p>
     */
    public HazardListResponse queue(String status) {
        return new HazardListResponse(hazardRepository.findByStatus(status));
    }

    /**
     * Upvote/confirm a hazard (crowd validation): increment its vote count and return the
     * updated tally.
     *
     * @throws NotFoundException when no hazard exists for the given id (maps to {@code 404})
     */
    public HazardVoteResponse vote(String id) {
        return hazardRepository.incrementVotes(id)
                .map(h -> new HazardVoteResponse(h.id(), h.votes(), h.status()))
                .orElseThrow(() -> new NotFoundException("Hazard not found: " + id));
    }

    private String generateId() {
        if (hazardRepository instanceof InMemoryHazardRepository inMemory) {
            return inMemory.nextId();
        }
        // TODO Phase 1: DB generates the id; drop this fallback.
        return "hz_" + Long.toHexString(System.nanoTime());
    }
}
