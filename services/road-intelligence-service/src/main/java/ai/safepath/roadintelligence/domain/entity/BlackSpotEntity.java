package ai.safepath.roadintelligence.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import java.time.OffsetDateTime;

/**
 * JPA entity for {@code black_spot} — curated accident hotspots (the model's danger anchors).
 * Columns mirror db/init.sql exactly (see 08-detailed-design §4).
 *
 * <p>{@code created_at}/{@code updated_at} are managed by the DB default + {@code set_updated_at}
 * trigger; marked read-only + {@link Generated} so Hibernate never writes them and re-reads the
 * DB-produced values.</p>
 */
@Entity
@Table(name = "black_spot")
public class BlackSpotEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "area")
    private String area;

    @Column(name = "corridor")
    private String corridor;

    @Column(name = "lat", nullable = false)
    private double lat;

    @Column(name = "lng", nullable = false)
    private double lng;

    @Column(name = "accident_count")
    private Integer accidentCount;

    @Column(name = "fatal")
    private Integer fatal;

    @Column(name = "grievous")
    private Integer grievous;

    @Column(name = "minor")
    private Integer minor;

    @Column(name = "danger_weight")
    private Double dangerWeight;

    @Column(name = "cause")
    private String cause;

    @Column(name = "source")
    private String source;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "created_at", insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "updated_at", insertable = false, updatable = false)
    private OffsetDateTime updatedAt;

    public BlackSpotEntity() {
        // JPA
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getArea() {
        return area;
    }

    public void setArea(String area) {
        this.area = area;
    }

    public String getCorridor() {
        return corridor;
    }

    public void setCorridor(String corridor) {
        this.corridor = corridor;
    }

    public double getLat() {
        return lat;
    }

    public void setLat(double lat) {
        this.lat = lat;
    }

    public double getLng() {
        return lng;
    }

    public void setLng(double lng) {
        this.lng = lng;
    }

    public Integer getAccidentCount() {
        return accidentCount;
    }

    public void setAccidentCount(Integer accidentCount) {
        this.accidentCount = accidentCount;
    }

    public Integer getFatal() {
        return fatal;
    }

    public void setFatal(Integer fatal) {
        this.fatal = fatal;
    }

    public Integer getGrievous() {
        return grievous;
    }

    public void setGrievous(Integer grievous) {
        this.grievous = grievous;
    }

    public Integer getMinor() {
        return minor;
    }

    public void setMinor(Integer minor) {
        this.minor = minor;
    }

    public Double getDangerWeight() {
        return dangerWeight;
    }

    public void setDangerWeight(Double dangerWeight) {
        this.dangerWeight = dangerWeight;
    }

    public String getCause() {
        return cause;
    }

    public void setCause(String cause) {
        this.cause = cause;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
