-- SafePath AI · schema + generic structure (Phase 1 persistence)
-- Runs once on a FRESH postgres volume (docker-entrypoint-initdb.d). Tables are
-- generic: seeded with deterministic SYNTHETIC data now (see db/seed/), and
-- repopulated with REAL data in Phase 7. Every table has created_at/updated_at
-- (auto-maintained by the set_updated_at trigger).
--
-- Note: schema changes only take effect on a fresh volume — run `docker compose
-- down -v` once to recreate, or rely on the backend's JPA ddl-auto to reconcile.

CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

CREATE OR REPLACE FUNCTION set_updated_at() RETURNS TRIGGER AS $$
BEGIN NEW.updated_at = now(); RETURN NEW; END; $$ LANGUAGE plpgsql;

-- 1. Curated accident black spots — the model's ground-truth anchors.
--    source='curated' now; real gov/news sources in Phase 7.
CREATE TABLE IF NOT EXISTS black_spot (
    id             TEXT PRIMARY KEY,
    name           TEXT NOT NULL,
    area           TEXT,
    corridor       TEXT,
    lat            DOUBLE PRECISION NOT NULL,
    lng            DOUBLE PRECISION NOT NULL,
    accident_count INT,
    fatal          INT,
    grievous       INT,
    minor          INT,
    danger_weight  DOUBLE PRECISION,   -- 0..1 severity-weighted danger
    cause          TEXT,
    source         TEXT,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 2. Road segments — the scored units. Synthetic now; OSM road network in Phase 7.
CREATE TABLE IF NOT EXISTS road_segment (
    id                            TEXT PRIMARY KEY,
    corridor                      TEXT,
    lat                           DOUBLE PRECISION NOT NULL,
    lng                           DOUBLE PRECISION NOT NULL,
    road_type                     TEXT,
    lanes                         INT,
    speed_limit                   INT,
    junction                      BOOLEAN DEFAULT FALSE,
    distance_to_nearest_blackspot DOUBLE PRECISION,
    blackspot_weight              DOUBLE PRECISION,
    created_at                    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 3. Precomputed risk per segment x time-bucket — the heatmap/base-risk source.
CREATE TABLE IF NOT EXISTS precomputed_risk (
    segment_id  TEXT REFERENCES road_segment(id),
    time_bucket TEXT,                -- weekday_night, weekend_evening, ...
    risk_score  DOUBLE PRECISION,
    risk_level  TEXT,                -- low | medium | high
    factors     TEXT,                -- comma-separated top factor codes
    h3          TEXT,                -- H3 cell id for the map overlay
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (segment_id, time_bucket)
);

-- 4. Community hazard reports — dynamic, user-generated (the durable runtime data).
CREATE TABLE IF NOT EXISTS hazard (
    id          UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    type        TEXT NOT NULL,       -- waterlogging|pothole|accident|construction|poor_visibility|other
    description TEXT,
    status      TEXT NOT NULL DEFAULT 'active',
    votes       INT  NOT NULL DEFAULT 0,
    lat         DOUBLE PRECISION NOT NULL,
    lng         DOUBLE PRECISION NOT NULL,
    reported_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    client_id   TEXT,                -- offline-sync de-dupe
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 5. Real accident records — empty now; populated in Phase 7 (gov/news/iRAD).
CREATE TABLE IF NOT EXISTS accident (
    id            BIGSERIAL PRIMARY KEY,
    black_spot_id TEXT REFERENCES black_spot(id),
    segment_id    TEXT REFERENCES road_segment(id),
    severity      TEXT,              -- fatal | grievous | minor
    cause         TEXT,
    occurred_at   TIMESTAMPTZ,
    lat           DOUBLE PRECISION,
    lng           DOUBLE PRECISION,
    source        TEXT,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE OR REPLACE TRIGGER trg_black_spot_updated_at       BEFORE UPDATE ON black_spot       FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE OR REPLACE TRIGGER trg_road_segment_updated_at     BEFORE UPDATE ON road_segment     FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE OR REPLACE TRIGGER trg_precomputed_risk_updated_at BEFORE UPDATE ON precomputed_risk FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE OR REPLACE TRIGGER trg_hazard_updated_at           BEFORE UPDATE ON hazard           FOR EACH ROW EXECUTE FUNCTION set_updated_at();
CREATE OR REPLACE TRIGGER trg_accident_updated_at         BEFORE UPDATE ON accident         FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE INDEX IF NOT EXISTS idx_hazard_status     ON hazard(status);
-- Offline-sync dedupe lookup: POST /hazards treats the same (client_id, reported_at, type)
-- as the same report (retries after a half-failed request must not duplicate).
CREATE INDEX IF NOT EXISTS idx_hazard_dedupe     ON hazard(client_id, reported_at, type);
CREATE INDEX IF NOT EXISTS idx_precomputed_time  ON precomputed_risk(time_bucket);
CREATE INDEX IF NOT EXISTS idx_segment_corridor  ON road_segment(corridor);
CREATE INDEX IF NOT EXISTS idx_accident_occurred ON accident(occurred_at);
