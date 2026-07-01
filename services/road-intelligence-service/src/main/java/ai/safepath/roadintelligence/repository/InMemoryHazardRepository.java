package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.domain.HazardType;
import ai.safepath.roadintelligence.dto.Hazard;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory {@link HazardRepository} so the Phase 0 mock is stateful: POSTed hazards are
 * stored and show up in subsequent GETs, and votes accumulate. Backed by a
 * {@link ConcurrentHashMap} keyed by hazard id.
 *
 * <p>Seeded with the same canned hazards the mock returned before, so existing consumers see
 * no difference on a fresh start.</p>
 *
 * <p>TODO Phase 1/3: replace with Spring Data JPA over PostGIS (spatial bbox queries via
 * ST_MakeEnvelope / ST_Contains, real generated ids, status lifecycle).</p>
 */
@Repository
public class InMemoryHazardRepository implements HazardRepository {

    private final ConcurrentHashMap<String, Hazard> store = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong(1000);

    public InMemoryHazardRepository() {
        // Seed the canned hazards the mock previously returned so behaviour is unchanged.
        seed(new Hazard("hz_1", 12.97, 77.59, HazardType.WATERLOGGING, 4, "active"));
        seed(new Hazard("hz_2", 12.9352, 77.6245, HazardType.POTHOLE, 2, "active"));
        seed(new Hazard("hz_3", 12.9121, 77.6446, HazardType.CONSTRUCTION, 7, "active"));
    }

    private void seed(Hazard hazard) {
        store.put(hazard.id(), hazard);
    }

    @Override
    public Hazard save(Hazard hazard) {
        String id = hazard.id() != null ? hazard.id() : nextId();
        Hazard stored = new Hazard(
                id,
                hazard.lat(),
                hazard.lng(),
                hazard.type(),
                hazard.votes(),
                hazard.status() != null ? hazard.status() : "active"
        );
        store.put(id, stored);
        return stored;
    }

    @Override
    public List<Hazard> findAll() {
        return new ArrayList<>(store.values());
    }

    @Override
    public List<Hazard> findInBbox(double minLng, double minLat, double maxLng, double maxLat) {
        // Lenient/basic bounding-box filter (real spatial query comes with PostGIS in Phase 1).
        List<Hazard> matches = new ArrayList<>();
        for (Hazard hazard : store.values()) {
            if (hazard.lng() >= minLng && hazard.lng() <= maxLng
                    && hazard.lat() >= minLat && hazard.lat() <= maxLat) {
                matches.add(hazard);
            }
        }
        return matches;
    }

    @Override
    public List<Hazard> findByStatus(String status) {
        List<Hazard> matches = new ArrayList<>();
        for (Hazard hazard : store.values()) {
            if (hazard.status() != null && hazard.status().equalsIgnoreCase(status)) {
                matches.add(hazard);
            }
        }
        return matches;
    }

    @Override
    public Optional<Hazard> findById(String id) {
        return Optional.ofNullable(store.get(id));
    }

    @Override
    public Optional<Hazard> incrementVotes(String id) {
        Hazard updated = store.computeIfPresent(id, (key, existing) -> new Hazard(
                existing.id(),
                existing.lat(),
                existing.lng(),
                existing.type(),
                existing.votes() + 1,
                existing.status()
        ));
        return Optional.ofNullable(updated);
    }

    @Override
    public long countActive() {
        return store.values().stream()
                .filter(h -> h.status() != null && h.status().equalsIgnoreCase("active"))
                .count();
    }

    /** Generate a mock hazard id in the {@code hz_...} shape. */
    public String nextId() {
        return "hz_" + Long.toHexString(sequence.incrementAndGet());
    }
}
