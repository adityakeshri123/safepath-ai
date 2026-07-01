package ai.safepath.roadintelligence.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import java.time.OffsetDateTime;

/**
 * JPA entity for {@code road_segment} — the scored units (synthetic now, OSM in Phase 7).
 * Columns mirror db/init.sql exactly (see 08-detailed-design §4).
 */
@Entity
@Table(name = "road_segment")
public class RoadSegmentEntity {

    @Id
    @Column(name = "id", nullable = false)
    private String id;

    @Column(name = "corridor")
    private String corridor;

    @Column(name = "lat", nullable = false)
    private double lat;

    @Column(name = "lng", nullable = false)
    private double lng;

    @Column(name = "road_type")
    private String roadType;

    @Column(name = "lanes")
    private Integer lanes;

    @Column(name = "speed_limit")
    private Integer speedLimit;

    @Column(name = "junction")
    private Boolean junction;

    @Column(name = "distance_to_nearest_blackspot")
    private Double distanceToNearestBlackspot;

    @Column(name = "blackspot_weight")
    private Double blackspotWeight;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "created_at", insertable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Generated(event = {EventType.INSERT, EventType.UPDATE})
    @Column(name = "updated_at", insertable = false, updatable = false)
    private OffsetDateTime updatedAt;

    public RoadSegmentEntity() {
        // JPA
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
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

    public String getRoadType() {
        return roadType;
    }

    public void setRoadType(String roadType) {
        this.roadType = roadType;
    }

    public Integer getLanes() {
        return lanes;
    }

    public void setLanes(Integer lanes) {
        this.lanes = lanes;
    }

    public Integer getSpeedLimit() {
        return speedLimit;
    }

    public void setSpeedLimit(Integer speedLimit) {
        this.speedLimit = speedLimit;
    }

    public Boolean getJunction() {
        return junction;
    }

    public void setJunction(Boolean junction) {
        this.junction = junction;
    }

    public Double getDistanceToNearestBlackspot() {
        return distanceToNearestBlackspot;
    }

    public void setDistanceToNearestBlackspot(Double distanceToNearestBlackspot) {
        this.distanceToNearestBlackspot = distanceToNearestBlackspot;
    }

    public Double getBlackspotWeight() {
        return blackspotWeight;
    }

    public void setBlackspotWeight(Double blackspotWeight) {
        this.blackspotWeight = blackspotWeight;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
