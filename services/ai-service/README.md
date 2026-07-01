# SafePath AI · Risk Service (`ai-service`)

Internal Python/FastAPI service that scores road-segment risk for SafePath AI.
The Spring backend calls it; apps never call it directly.

**Phase 1 (this version):** a **real, offline-trained XGBoost regressor** over
curated + synthetic Bengaluru data, served with **SHAP-derived factors**. The
model is trained **at Docker build time** and baked into the image, so the
running container returns real predictions with no network access. If the model
artifacts are missing (e.g. a bare `uvicorn` dev run before training), the
service transparently falls back to deterministic mock scoring so dev never
crashes. Response shapes match `.claude/docs/07-risk-engine.md` exactly.

## Endpoints

| Method | Path               | Purpose                                                     |
| ------ | ------------------ | ----------------------------------------------------------- |
| GET    | `/health`          | Liveness → `{ "status": "ok" }`                             |
| GET    | `/model/info`      | Version, features, metrics (from `metrics.json`), factor vocab |
| POST   | `/predict`         | Score points with live context → XGBoost + SHAP factors      |
| POST   | `/predict/heatmap` | Risk tiles from `precomputed_risk.parquet` (bbox + time)     |

## What the model does

Anchors on ~15 **real, recognizable Bengaluru black spots** (Silk Board,
Marathahalli Bridge, Kadubeesanahalli/Bellandur ORR, Electronic City, HSR,
Koramangala, Sarjapur Rd, KR Puram Tin Factory, Hebbal — curated in
`training/data/blackspots.csv`, illustrative coords/counts). Around them the
pipeline **synthesizes road segments** across each corridor bounding box and
learns to **generalize risk to the unlabeled segments in between** — a legitimate
ML task, not a re-learned formula. Risk is driven by proximity to a real black
spot and amplified by road geometry (speed, lanes, junctions) and live context
(time of day, weather, visibility, traffic). Output is a **0–10 score** bucketed
to 🟢 low / 🟡 medium / 🔴 high, plus the **top-3 SHAP factors** from a fixed
vocabulary so on-device Gemma prompts stay stable.

Honesty (for judges): black spots are the real signal; the filler segments are
**disclosed synthetic**; validation is a **geographic hold-out** — we train on
some corridors and test on a held-out one (`electronic_city`) to show the model
predicts risk in areas it never saw. Metrics land in `models/metrics.json`.

## Training pipeline

Everything under `training/` is a runnable, **seeded** (reproducible) module:

```
corridors.py    demo corridor bounding boxes + haversine helper
blackspots.py   loads curated black spots (the real signal) → danger weights
synth.py        synthesize road segments across corridors (grid + jitter, static feats)
features.py     feature engineering (SHARED by training + serving)
label.py        transparent 0–10 risk target (blackspot weight × road × context)
factors.py      map model features / SHAP → fixed FactorCode vocabulary
train.py        train XGBoost, SHAP, GEOGRAPHIC hold-out → models/*  (entrypoint)
precompute.py   score segments × time-bucket → models/precomputed_risk.parquet
export_seed.py  export deterministic seed CSVs matching db/init.sql (see below)
```

Run the whole pipeline (writes all artifacts to `models/`):

```bash
cd services/ai-service
pip install -r requirements.txt   # xgboost, shap, pandas, sklearn, h3, pyarrow
python -m training.train
```

Artifacts (generated — **not committed**, built at Docker build):
`models/risk-xgb.ubj`, `models/feature_schema.json`, `models/metrics.json`,
`models/precomputed_risk.parquet`. Only the curated
`training/data/blackspots.csv` source is committed.

## Seed export (→ Postgres, DB-free)

`training/export_seed.py` runs the SAME seeded (seed=42) pipeline and writes
three CSVs whose columns **exactly match** `db/init.sql` so the backend can load
them into Postgres on a fresh volume (doc 08 §3/§4). The ai-service stays
DB-free — it only writes flat CSVs (stdlib `csv`, UTF-8, proper quoting).

```bash
cd services/ai-service
python -m training.export_seed --out ../../db/seed   # default: $SEED_OUT or /export
```

The precomputed rows are the model's scored grid × time buckets — the same data
that backs `/predict/heatmap`. If `models/risk-xgb.ubj` is missing it trains
first. Deterministic: re-running produces byte-identical CSVs.

`training.train` also emits these CSVs at the end when `$SEED_OUT` is set (so a
Docker build can bake them), while `export_seed` stays independently runnable.

| CSV (→ table) | Columns (order = `db/init.sql`) |
| --- | --- |
| `black_spot.csv` | `id,name,area,corridor,lat,lng,accident_count,fatal,grievous,minor,danger_weight,cause,source` |
| `road_segment.csv` | `id,corridor,lat,lng,road_type,lanes,speed_limit,junction,distance_to_nearest_blackspot,blackspot_weight` |
| `precomputed_risk.csv` | `segment_id,time_bucket,risk_score,risk_level,factors,h3` |

Column-mapping notes:
- `black_spot.source` is always `"curated"` (schema: `source='curated'` now).
- `black_spot.grievous` ← curated CSV's `serious` column (schema uses MoRTH
  `grievous` naming); `black_spot.id` is a derived deterministic key
  (`bs_<corridor>_<nn>`) since the curated source has no id column;
  `danger_weight` = the black spot's severity-weighted danger (0..1).
- `road_segment.junction` is written as `true`/`false` (BOOLEAN column).
- `precomputed_risk.segment_id` ← `Segment.seg_id` (FK → `road_segment.id`);
  `factors` = top SHAP-derived `FactorCode`s (same mapping as `/predict`)
  joined with `;` so the value survives the CSV comma; `risk_level` =
  `low|medium|high`.

## Run locally

```bash
cd services/ai-service
pip install -r requirements.txt
python -m training.train        # build the model artifacts (once)
uvicorn app.main:app --reload --port 8000
```

(Skip `python -m training.train` and the service still boots on mock scoring.)

```bash
curl http://localhost:8000/health
curl http://localhost:8000/model/info

curl -s -X POST http://localhost:8000/predict \
  -H 'Content-Type: application/json' \
  -d '{"points":[{"id":"seg_123","lat":12.9172,"lng":77.6238}],
       "context":{"timestamp":"2026-07-01T21:30:00+05:30","weather":"rain","trafficDensity":"high"}}'

curl -s -X POST http://localhost:8000/predict/heatmap \
  -H 'Content-Type: application/json' \
  -d '{"bbox":[77.60,12.90,77.68,12.96],"time":"2026-07-01T21:30:00+05:30"}'
```

Interactive docs: <http://localhost:8000/docs>.

## Run via Docker (trains the model at build)

```bash
docker build -t safepath-ai-service services/ai-service
docker run --rm -p 8000:8000 safepath-ai-service
```

The `RUN python -m training.train` step in the Dockerfile bakes a real trained
model into the image (network is available at build; runtime is network-free).
In the full stack this runs as the `ai-service` container on port 8000
(`docker compose up`); reachable in-cluster at `http://ai-service:8000`.

## Config

Read from environment (safe defaults; see repo-root `.env.example`):

| Var               | Default      | Purpose                                     |
| ----------------- | ------------ | ------------------------------------------- |
| `AI_SERVICE_PORT` | `8000`       | Service port                                |
| `MODEL_VERSION`   | `2026.07.01` | Fallback version if `feature_schema.json` absent |
