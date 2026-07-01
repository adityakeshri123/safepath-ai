package ai.safepath.roadintelligence.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import java.time.OffsetDateTime;

/**
 * JPA entity for {@code precomputed_risk} — base risk per segment × time-bucket (the heatmap
 * source). Composite key {@code (segment_id, time_bucket)}. Columns mirror db/init.sql exactly
 * (see 08-detailed-design §4).
 *
 * <p>{@code factors} is a {@code ;}-joined list of factor codes (the export uses {@code ;} so it
 * survives the CSV comma cleanly).</p>
 */
@Entity
@Table(name = "precomputed_risk")
public class PrecomputedRiskEntity {

    @EmbeddedId
    private PrecomputedRiskId id;

    @Column(name = "risk_score")
    private Double riskScore;

    @Column(name = "risk_level")
    private String riskLevel;

    @Column(name = "factors")
    private String factors;

    @Column(name = "h3")
    private String h3;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "created_at", insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "updated_at", insertable = false, updatable = false)
    private OffsetDateTime updatedAt;

    public PrecomputedRiskEntity() {
        // JPA
    }

    public PrecomputedRiskId getId() {
        return id;
    }

    public void setId(PrecomputedRiskId id) {
        this.id = id;
    }

    public Double getRiskScore() {
        return riskScore;
    }

    public void setRiskScore(Double riskScore) {
        this.riskScore = riskScore;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public void setRiskLevel(String riskLevel) {
        this.riskLevel = riskLevel;
    }

    public String getFactors() {
        return factors;
    }

    public void setFactors(String factors) {
        this.factors = factors;
    }

    public String getH3() {
        return h3;
    }

    public void setH3(String h3) {
        this.h3 = h3;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
