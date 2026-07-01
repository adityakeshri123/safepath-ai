-- SafePath AI · PostGIS initialization (Phase 0)
-- Runs once on a fresh postgres volume (docker-entrypoint-initdb.d).
-- Schema is intentionally light here; columns are fleshed out in Phase 1/3.

CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

-- Every table carries created_at / updated_at. updated_at is maintained by a trigger.
CREATE OR REPLACE FUNCTION set_updated_at()
RETURNS TRIGGER AS $$
BEGIN
    NEW.updated_at = now();
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

-- Road segments (units we score). Populated by the AI training pipeline (OSM).
CREATE TABLE IF NOT EXISTS road_segment (
    id          TEXT PRIMARY KEY,
    name        TEXT,
    road_type   TEXT,
    lanes       INT,
    speed_limit INT,
    geom        geometry(LineString, 4326),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Historical accidents / black spots (the signal for the model).
CREATE TABLE IF NOT EXISTS accident (
    id          BIGSERIAL PRIMARY KEY,
    segment_id  TEXT REFERENCES road_segment(id),
    severity    TEXT,             -- fatal | grievous | minor
    cause       TEXT,
    occurred_at TIMESTAMPTZ,
    source      TEXT,
    geom        geometry(Point, 4326),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Community hazard reports (Phase 3). reported_at = when the user reported it (domain);
-- created_at = when the row was inserted.
CREATE TABLE IF NOT EXISTS hazard (
    id          UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    type        TEXT NOT NULL,    -- waterlogging | pothole | accident | construction | poor_visibility | other
    description TEXT,
    status      TEXT NOT NULL DEFAULT 'active',
    votes       INT  NOT NULL DEFAULT 0,
    reported_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    client_id   TEXT,             -- for offline sync de-dupe
    geom        geometry(Point, 4326),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Precomputed base risk per segment x time-bucket (written by the training pipeline).
CREATE TABLE IF NOT EXISTS precomputed_risk (
    segment_id  TEXT REFERENCES road_segment(id),
    time_bucket TEXT,             -- e.g. weekday_night, weekend_evening
    risk_score  DOUBLE PRECISION,
    risk_level  TEXT,             -- low | medium | high
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (segment_id, time_bucket)
);

-- Auto-maintain updated_at on every UPDATE.
CREATE OR REPLACE TRIGGER trg_road_segment_updated_at    BEFORE UPDATE ON road_segment
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE OR REPLACE TRIGGER trg_accident_updated_at        BEFORE UPDATE ON accident
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE OR REPLACE TRIGGER trg_hazard_updated_at          BEFORE UPDATE ON hazard
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE OR REPLACE TRIGGER trg_precomputed_risk_updated_at BEFORE UPDATE ON precomputed_risk
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE INDEX IF NOT EXISTS idx_segment_geom  ON road_segment USING GIST (geom);
CREATE INDEX IF NOT EXISTS idx_accident_geom ON accident      USING GIST (geom);
CREATE INDEX IF NOT EXISTS idx_hazard_geom   ON hazard        USING GIST (geom);
