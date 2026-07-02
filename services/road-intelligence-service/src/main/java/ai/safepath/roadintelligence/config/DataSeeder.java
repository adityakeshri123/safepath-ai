package ai.safepath.roadintelligence.config;

import ai.safepath.roadintelligence.domain.entity.BlackSpotEntity;
import ai.safepath.roadintelligence.domain.entity.HazardEntity;
import ai.safepath.roadintelligence.domain.entity.PrecomputedRiskEntity;
import ai.safepath.roadintelligence.domain.entity.PrecomputedRiskId;
import ai.safepath.roadintelligence.domain.entity.RoadSegmentEntity;
import ai.safepath.roadintelligence.repository.jpa.BlackSpotJpaRepository;
import ai.safepath.roadintelligence.repository.jpa.HazardJpaRepository;
import ai.safepath.roadintelligence.repository.jpa.PrecomputedRiskJpaRepository;
import ai.safepath.roadintelligence.repository.jpa.RoadSegmentJpaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Seeds the durable synthetic/curated tables ({@code black_spot}, {@code road_segment},
 * {@code precomputed_risk}) from committed CSVs on first run, plus a curated set of demo
 * hazards on recognisable Bengaluru corridors (see {@link #seedDemoHazards()}).
 *
 * <p><b>Idempotent:</b> each table is loaded only when it is empty, so restarts (and a persisted
 * {@code pgdata} volume) never duplicate rows. CSVs live under {@code SEED_DIR} (default
 * {@code /seed}), mounted from {@code db/seed/} by docker compose. If the directory or a file is
 * missing/empty the seeder logs a warning and continues — it never crashes startup. See
 * 08-detailed-design §3, §5 and db/init.sql for the authoritative columns.</p>
 */
@Component
@Order(1)
public class DataSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final BlackSpotJpaRepository blackSpotRepo;
    private final RoadSegmentJpaRepository roadSegmentRepo;
    private final PrecomputedRiskJpaRepository precomputedRiskRepo;
    private final HazardJpaRepository hazardRepo;
    private final String seedDir;

    public DataSeeder(BlackSpotJpaRepository blackSpotRepo,
                      RoadSegmentJpaRepository roadSegmentRepo,
                      PrecomputedRiskJpaRepository precomputedRiskRepo,
                      HazardJpaRepository hazardRepo,
                      @Value("${safepath.seed.dir:/seed}") String seedDir) {
        this.blackSpotRepo = blackSpotRepo;
        this.roadSegmentRepo = roadSegmentRepo;
        this.precomputedRiskRepo = precomputedRiskRepo;
        this.hazardRepo = hazardRepo;
        this.seedDir = seedDir;
    }

    @Override
    @Transactional
    public void run(String... args) {
        Path dir = Path.of(seedDir);
        if (!Files.isDirectory(dir)) {
            log.warn("Seed directory '{}' not found; skipping CSV seeding "
                    + "(black_spot/road_segment/precomputed_risk stay empty until seeded).", seedDir);
        } else {
            // Order matters for the FKs: road_segment before precomputed_risk (segment_id FK).
            seedBlackSpots(dir);
            seedRoadSegments(dir);
            seedPrecomputedRisk(dir);
        }
        seedDemoHazards();
    }

    // ------------------------------------------------------------------ black_spot
    private void seedBlackSpots(Path dir) {
        if (blackSpotRepo.count() > 0) {
            log.info("black_spot already populated ({} rows); skipping seed.", blackSpotRepo.count());
            return;
        }
        List<Map<String, String>> rows = readCsv(dir.resolve("black_spot.csv"));
        if (rows.isEmpty()) {
            return;
        }
        List<BlackSpotEntity> entities = new ArrayList<>(rows.size());
        for (Map<String, String> r : rows) {
            BlackSpotEntity e = new BlackSpotEntity();
            e.setId(r.get("id"));
            e.setName(r.get("name"));
            e.setArea(r.get("area"));
            e.setCorridor(r.get("corridor"));
            e.setLat(parseDouble(r.get("lat"), 0.0));
            e.setLng(parseDouble(r.get("lng"), 0.0));
            e.setAccidentCount(parseIntObj(r.get("accident_count")));
            e.setFatal(parseIntObj(r.get("fatal")));
            e.setGrievous(parseIntObj(r.get("grievous")));
            e.setMinor(parseIntObj(r.get("minor")));
            e.setDangerWeight(parseDoubleObj(r.get("danger_weight")));
            e.setCause(r.get("cause"));
            e.setSource(r.get("source"));
            entities.add(e);
        }
        blackSpotRepo.saveAll(entities);
        log.info("Seeded {} black_spot rows from {}.", entities.size(), dir.resolve("black_spot.csv"));
    }

    // ---------------------------------------------------------------- road_segment
    private void seedRoadSegments(Path dir) {
        if (roadSegmentRepo.count() > 0) {
            log.info("road_segment already populated ({} rows); skipping seed.", roadSegmentRepo.count());
            return;
        }
        List<Map<String, String>> rows = readCsv(dir.resolve("road_segment.csv"));
        if (rows.isEmpty()) {
            return;
        }
        List<RoadSegmentEntity> entities = new ArrayList<>(rows.size());
        for (Map<String, String> r : rows) {
            RoadSegmentEntity e = new RoadSegmentEntity();
            e.setId(r.get("id"));
            e.setCorridor(r.get("corridor"));
            e.setLat(parseDouble(r.get("lat"), 0.0));
            e.setLng(parseDouble(r.get("lng"), 0.0));
            e.setRoadType(r.get("road_type"));
            e.setLanes(parseIntObj(r.get("lanes")));
            e.setSpeedLimit(parseIntObj(r.get("speed_limit")));
            e.setJunction(parseBool(r.get("junction")));
            e.setDistanceToNearestBlackspot(parseDoubleObj(r.get("distance_to_nearest_blackspot")));
            e.setBlackspotWeight(parseDoubleObj(r.get("blackspot_weight")));
            entities.add(e);
        }
        roadSegmentRepo.saveAll(entities);
        log.info("Seeded {} road_segment rows from {}.", entities.size(), dir.resolve("road_segment.csv"));
    }

    // ------------------------------------------------------------ precomputed_risk
    private void seedPrecomputedRisk(Path dir) {
        if (precomputedRiskRepo.count() > 0) {
            log.info("precomputed_risk already populated ({} rows); skipping seed.", precomputedRiskRepo.count());
            return;
        }
        List<Map<String, String>> rows = readCsv(dir.resolve("precomputed_risk.csv"));
        if (rows.isEmpty()) {
            return;
        }
        List<PrecomputedRiskEntity> entities = new ArrayList<>(rows.size());
        for (Map<String, String> r : rows) {
            String segmentId = r.get("segment_id");
            String timeBucket = r.get("time_bucket");
            if (segmentId == null || segmentId.isBlank() || timeBucket == null) {
                continue; // malformed composite key; skip rather than fail the batch
            }
            PrecomputedRiskEntity e = new PrecomputedRiskEntity();
            e.setId(new PrecomputedRiskId(segmentId, timeBucket));
            e.setRiskScore(parseDoubleObj(r.get("risk_score")));
            e.setRiskLevel(r.get("risk_level"));
            // factors is a ";"-joined list of codes in the CSV; stored verbatim.
            e.setFactors(r.get("factors"));
            e.setH3(r.get("h3"));
            entities.add(e);
        }
        precomputedRiskRepo.saveAll(entities);
        log.info("Seeded {} precomputed_risk rows from {}.", entities.size(),
                dir.resolve("precomputed_risk.csv"));
    }

    // ------------------------------------------------------------------- hazards
    /** Fixed client id stamped on seeded hazards so they are recognisable (and deletable). */
    private static final String SEED_CLIENT_ID = "seed-demo";

    /**
     * Seed curated demo hazards so a fresh checkout demos well: the dashboard triage queue and
     * the app's hazard markers are populated without anyone filing a report first.
     *
     * <p><b>Idempotent:</b> inserted only when the {@code hazard} table is empty. Content is
     * deterministic (fixed types/descriptions/votes/coords, {@code clientId=seed-demo}) except
     * {@code reportedAt}, which is computed relative to "now" (20&nbsp;min – 6&nbsp;h ago) so the
     * reports always look fresh. Each hazard sits ~50&nbsp;m from a seeded {@code black_spot} /
     * {@code road_segment} row — within the 150&nbsp;m merge radius, so it sensibly bumps
     * {@code /risk/score} at that corridor (see RiskService). See db/seed/README.md.</p>
     */
    private void seedDemoHazards() {
        if (hazardRepo.count() > 0) {
            log.info("hazard already populated ({} rows); skipping demo hazards.", hazardRepo.count());
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        List<HazardEntity> demo = List.of(
                // Silk Board Junction (bs_silk_board_orr_00: 12.9172, 77.6238)
                demoHazard("waterlogging", "Knee-deep waterlogging under the Silk Board flyover",
                        6, 12.9169, 77.6242, now.minusMinutes(20)),
                // Kadubeesanahalli ORR, Bellandur (bs_bellandur_orr_02: 12.926, 77.6762)
                demoHazard("accident", "Two-wheeler collision near Kadubeesanahalli underpass; debris on the road",
                        8, 12.9263, 77.6759, now.minusMinutes(35)),
                // Marathahalli Bridge (bs_marathahalli_01: 12.956, 77.701)
                demoHazard("pothole", "Deep pothole on the Marathahalli bridge approach, left lane",
                        3, 12.9557, 77.7006, now.minusMinutes(50)),
                // Bellandur Ecospace ORR (bs_bellandur_orr_03: 12.935, 77.697)
                demoHazard("construction", "ORR service road lane closed by metro construction barricades near Ecospace",
                        5, 12.9354, 77.6966, now.minusHours(2)),
                // HSR Layout Agara Junction (bs_hsr_layout_06: 12.9121, 77.6446)
                demoHazard("waterlogging", "Water pooling across Agara junction after rain; traffic crawling",
                        5, 12.9124, 77.6449, now.minusHours(3)),
                // Koramangala Sony World Junction (bs_koramangala_08: 12.9352, 77.6245)
                demoHazard("pothole", "Cluster of potholes at the Sony World signal, Koramangala",
                        2, 12.9355, 77.6248, now.minusHours(4)),
                // Electronic City Hosur Rd (bs_electronic_city_04: 12.8452, 77.6602)
                demoHazard("poor_visibility", "Streetlights out on the Hosur Road stretch at Electronic City",
                        4, 12.8455, 77.6605, now.minusHours(6)));
        hazardRepo.saveAll(demo);
        log.info("Seeded {} demo hazard rows (clientId='{}').", demo.size(), SEED_CLIENT_ID);
    }

    private static HazardEntity demoHazard(String type, String description, int votes,
                                           double lat, double lng, OffsetDateTime reportedAt) {
        HazardEntity e = new HazardEntity();
        e.setType(type);
        e.setStatus("active");
        e.setDescription(description);
        e.setVotes(votes);
        e.setLat(lat);
        e.setLng(lng);
        e.setReportedAt(reportedAt);
        e.setClientId(SEED_CLIENT_ID);
        return e;
    }

    // ------------------------------------------------------------------- CSV parsing
    /**
     * Read a CSV file (UTF-8, header row, RFC-4180 quoting) into a list of column→value maps.
     * Returns an empty list (with a warning) when the file is missing, empty, or unreadable — the
     * caller then simply skips seeding that table.
     */
    private static List<Map<String, String>> readCsv(Path path) {
        if (!Files.isRegularFile(path)) {
            log.warn("Seed file '{}' not found; skipping (table stays empty).", path);
            return List.of();
        }
        List<Map<String, String>> rows = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            List<String> header = null;
            List<String> record;
            while ((record = readRecord(reader)) != null) {
                if (header == null) {
                    header = record;
                    continue;
                }
                if (record.size() == 1 && record.get(0).isEmpty()) {
                    continue; // blank trailing line
                }
                Map<String, String> row = new LinkedHashMap<>();
                for (int i = 0; i < header.size(); i++) {
                    row.put(header.get(i), i < record.size() ? record.get(i) : null);
                }
                rows.add(row);
            }
        } catch (IOException e) {
            log.warn("Failed to read seed file '{}': {}; skipping (table stays empty).",
                    path, e.getMessage());
            return List.of();
        }
        if (rows.isEmpty()) {
            log.warn("Seed file '{}' is empty (header only or no data); skipping.", path);
        }
        return rows;
    }

    /**
     * Read one logical CSV record (handling quoted fields that may span embedded commas, quotes,
     * and newlines). Returns {@code null} at end of stream.
     */
    private static List<String> readRecord(BufferedReader reader) throws IOException {
        int first = reader.read();
        if (first == -1) {
            return null;
        }
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        int c = first;
        while (c != -1) {
            char ch = (char) c;
            if (inQuotes) {
                if (ch == '"') {
                    int next = reader.read();
                    if (next == '"') {
                        field.append('"'); // escaped quote
                    } else {
                        inQuotes = false;
                        c = next;
                        continue; // re-evaluate the char after the closing quote
                    }
                } else {
                    field.append(ch);
                }
            } else {
                if (ch == '"') {
                    inQuotes = true;
                } else if (ch == ',') {
                    fields.add(field.toString());
                    field.setLength(0);
                } else if (ch == '\n') {
                    fields.add(field.toString());
                    return fields;
                } else if (ch == '\r') {
                    // swallow; the following \n (if any) terminates the record
                } else {
                    field.append(ch);
                }
            }
            c = reader.read();
        }
        fields.add(field.toString());
        return fields;
    }

    // ------------------------------------------------------------------- value parsing
    private static double parseDouble(String s, double fallback) {
        Double v = parseDoubleObj(s);
        return v != null ? v : fallback;
    }

    private static Double parseDoubleObj(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer parseIntObj(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            // tolerate decimal-formatted ints (e.g. "212.0")
            Double d = parseDoubleObj(s);
            return d != null ? (int) Math.round(d) : null;
        }
    }

    private static Boolean parseBool(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String v = s.trim().toLowerCase();
        return "true".equals(v) || "t".equals(v) || "1".equals(v) || "yes".equals(v);
    }
}
