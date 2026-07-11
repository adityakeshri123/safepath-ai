package ai.safepath.roadintelligence.repository;

import ai.safepath.roadintelligence.domain.FactorCode;
import ai.safepath.roadintelligence.domain.RiskLevel;
import ai.safepath.roadintelligence.domain.entity.PrecomputedRiskEntity;
import ai.safepath.roadintelligence.dto.HeatmapCell;
import ai.safepath.roadintelligence.repository.jpa.PrecomputedRiskJpaRepository;
import ai.safepath.roadintelligence.util.GeoUtils;
import ai.safepath.roadintelligence.util.GeoUtils.Bbox;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Postgres-backed {@link PrecomputedRiskRepository}: serves heatmap cells from the
 * {@code precomputed_risk} table and adapts them to the public {@link HeatmapCell} DTO. Services
 * keep working unchanged.
 *
 * <p>The grid is per segment × time-bucket, so many rows can share one H3 cell. For the map
 * overlay we collapse to the <b>highest-risk</b> row per {@code h3} (the most conservative,
 * safety-first choice). The bbox is honoured when well-formed; otherwise every cell is returned.</p>
 */
@Repository
@Primary
public class JpaPrecomputedRiskRepository implements PrecomputedRiskRepository {

    private final PrecomputedRiskJpaRepository jpa;

    public JpaPrecomputedRiskRepository(PrecomputedRiskJpaRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    @Transactional(readOnly = true)
    public List<HeatmapCell> findViewportCells(String bbox, String time) {
        // time is accepted but not yet used to pick a matching bucket; collapse across buckets by
        // taking the peak risk per cell. A time→bucket mapping can refine this later.
        Optional<Bbox> box = GeoUtils.parseBbox(bbox);
        List<PrecomputedRiskEntity> rows = box
                .map(b -> jpa.findInBbox(b.minLng(), b.minLat(), b.maxLng(), b.maxLat()))
                .orElseGet(jpa::findAllWithH3);
        return collapseByH3(rows);
    }

    @Override
    @Transactional(readOnly = true)
    public List<HeatmapCell> findRegionCells(String region) {
        // Region filtering is not modelled yet; return the full wide-area grid (peak per cell).
        return collapseByH3(jpa.findAllWithH3());
    }

    @Override
    @Transactional(readOnly = true)
    public long countHighRiskSegments() {
        return jpa.countDistinctHighRiskSegments();
    }

    @Override
    @Transactional(readOnly = true)
    public double averageRiskScore() {
        Double avg = jpa.averageRiskScore();
        return avg != null ? avg : 0.0;
    }

    /** Reduce segment × time-bucket rows to one {@link HeatmapCell} per H3, keeping peak risk. */
    private static List<HeatmapCell> collapseByH3(List<PrecomputedRiskEntity> rows) {
        Map<String, PrecomputedRiskEntity> peakByCell = new LinkedHashMap<>();
        for (PrecomputedRiskEntity row : rows) {
            String h3 = row.getH3();
            if (h3 == null) {
                continue;
            }
            peakByCell.merge(h3, row, (existing, candidate) ->
                    score(candidate) > score(existing) ? candidate : existing);
        }
        List<HeatmapCell> cells = new ArrayList<>(peakByCell.size());
        for (PrecomputedRiskEntity row : peakByCell.values()) {
            cells.add(new HeatmapCell(row.getH3(), score(row), levelFor(row), factorsFor(row)));
        }
        cells.sort(Comparator.comparingDouble(HeatmapCell::riskScore).reversed());
        return cells;
    }

    /**
     * Parse the entity's {@code ;}-joined factor string onto the fixed {@link FactorCode}
     * vocabulary: split on {@code ;}, trim, drop blanks/duplicates, and skip any token not in the
     * enum. Returns an empty list when the column is null/blank (the field is optional — a
     * genuinely low-risk cell may legitimately carry no factors).
     */
    private static List<FactorCode> factorsFor(PrecomputedRiskEntity row) {
        String raw = row.getFactors();
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<FactorCode> factors = new ArrayList<>();
        for (String token : raw.split(";")) {
            String code = token.trim();
            if (code.isEmpty()) {
                continue;
            }
            try {
                FactorCode factor = FactorCode.fromJson(code);
                if (!factors.contains(factor)) {
                    factors.add(factor);
                }
            } catch (IllegalArgumentException ignored) {
                // Unknown code (not in the fixed vocabulary): skip it, keep the rest.
            }
        }
        return factors;
    }

    private static double score(PrecomputedRiskEntity row) {
        return row.getRiskScore() != null ? row.getRiskScore() : 0.0;
    }

    /** Prefer the stored risk_level; fall back to deriving it from the score if absent/invalid. */
    private static RiskLevel levelFor(PrecomputedRiskEntity row) {
        String raw = row.getRiskLevel();
        if (raw != null && !raw.isBlank()) {
            try {
                return RiskLevel.valueOf(raw.trim().toUpperCase());
            } catch (IllegalArgumentException ignored) {
                // fall through to score-derived level
            }
        }
        double s = score(row);
        // Bands (0–10 scale, must match app.predict.level_for / training.label.level_for):
        //   LOW  < 2 · MEDIUM [2,4) · HIGH ≥ 4.
        if (s >= 4.0) {
            return RiskLevel.HIGH;
        }
        if (s >= 2.0) {
            return RiskLevel.MEDIUM;
        }
        return RiskLevel.LOW;
    }
}
