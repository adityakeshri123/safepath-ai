package ai.safepath.roadintelligence.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;

/**
 * Composite primary key for {@link PrecomputedRiskEntity} — matches the db/init.sql
 * {@code PRIMARY KEY (segment_id, time_bucket)}.
 */
@Embeddable
public class PrecomputedRiskId implements Serializable {

    @Column(name = "segment_id")
    private String segmentId;

    @Column(name = "time_bucket")
    private String timeBucket;

    protected PrecomputedRiskId() {
        // JPA
    }

    public PrecomputedRiskId(String segmentId, String timeBucket) {
        this.segmentId = segmentId;
        this.timeBucket = timeBucket;
    }

    public String getSegmentId() {
        return segmentId;
    }

    public void setSegmentId(String segmentId) {
        this.segmentId = segmentId;
    }

    public String getTimeBucket() {
        return timeBucket;
    }

    public void setTimeBucket(String timeBucket) {
        this.timeBucket = timeBucket;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PrecomputedRiskId that)) {
            return false;
        }
        return Objects.equals(segmentId, that.segmentId)
                && Objects.equals(timeBucket, that.timeBucket);
    }

    @Override
    public int hashCode() {
        return Objects.hash(segmentId, timeBucket);
    }
}
