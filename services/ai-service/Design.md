# Design · `ai-service` (SafePath AI Risk Service)

The app-scoped design map for the Python risk service. Companion to the repo-wide
[`08-detailed-design.md`](../../.claude/docs/08-detailed-design.md); read alongside
[`07-risk-engine.md`](../../.claude/docs/07-risk-engine.md) (engine + API contract) and
[`03-data-and-model.md`](../../.claude/docs/03-data-and-model.md) (data & model). This
file is the "what this app does" view — updated in the same change that adds or alters a
feature (coding-guidelines §4).

---

## 1. What this service is

`ai-service` is SafePath AI's **risk core engine**: a FastAPI app that scores road-segment
accident risk from structured data and returns the top contributing factors. It is
**internal** — the Spring backend (`road-intelligence-service`) calls it over HTTP at
`http://ai-service:8000`; the Android and dashboard apps **never** call it directly.

The guiding principle, unchanged everywhere:

> **XGBoost predicts the risk. Gemma explains it.**

A classical gradient-boosted regressor (XGBoost) does all numeric prediction from tabular
features. SHAP extracts the top-3 factors from a **fixed vocabulary** so on-device Gemma
(in the Android app) has a stable prompt to turn a score + factors into spoken guidance.
An LLM is **never** the numeric predictor. The one server-side generative-AI use is
Gemini in `/extract/news`, which only turns unstructured news text into structured
accident records — it does not score risk.

The model is **pre-trained and shipped**: the Docker image runs `python -m training.train`
at build time and bakes the artifacts into the image, so the running container serves real
predictions with no network access. There is **no nightly refresh pipeline** — train once,
commit/bake artifacts (this is deliberate, see `03`/`07`).

**Crash-proof dev:** if the model artifacts are missing (a bare `uvicorn` run before
training), the service logs a warning and transparently falls back to deterministic mock
scoring so the rest of the stack can integrate against the real response shapes.

### Layout

```
services/ai-service/
├── app/                 FastAPI inference API (loads the trained model, serves predictions)
│   ├── main.py          endpoints + startup model load + mock fallback
│   ├── model.py         RiskModel: loads artifacts, featurizes, predicts, SHAP
│   ├── predict.py       real prediction orchestration (model + SHAP → API shapes)
│   ├── scoring.py       deterministic MOCK fallback (no model)
│   ├── news_extract.py  Gemini news → structured accident records
│   └── schemas.py       Pydantic models + shared enums (RiskLevel, FactorCode)
├── training/            reproducible offline pipeline (each step a runnable module)
│   ├── corridors.py     9 Bengaluru corridor bboxes + haversine
│   ├── blackspots.py    curated black-spot loader → danger weights
│   ├── collect.py       REAL accident collection (gov BTP CSV + Gemini news)
│   ├── osm.py           REAL OSM road-network ingestion (Overpass) + segment loader
│   ├── synth.py         synthetic segment filler (grid + jitter)
│   ├── features.py      feature engineering (SHARED by training + serving)
│   ├── label.py         transparent 0–10 risk target
│   ├── factors.py       SHAP/feature → FactorCode vocabulary mapping
│   ├── train.py         XGBoost train + SHAP + geo hold-out → models/* (entrypoint)
│   ├── precompute.py    segment × time-bucket heatmap tiles
│   ├── export_seed.py   deterministic Postgres seed CSVs
│   ├── data/            committed inputs (blackspots.csv, gov/, osm/ parquet + raw JSON)
│   └── spikes/          throw-away decision experiments (not on the serving path)
├── models/              baked artifacts: risk-xgb.ubj, feature_schema.json, metrics.json,
│                        precomputed_risk.parquet
├── Dockerfile           python:3.11-slim; trains model at build; runs uvicorn
├── requirements.txt     fastapi/uvicorn/pydantic, xgboost/shap/sklearn/pandas/h3/pyarrow,
│                        requests, google-genai
└── README.md            run/curl/config quick-start
```

---

## 2. Features

Grouped by concern. Every group names the file(s) that implement it.

### 2.1 Data collection (the real signal)

- **Curated black spots** — the reliable ground-truth core. `training/data/blackspots.csv`
  is a committed, hand-compiled CSV of well-known Bengaluru accident hotspots (Silk Board,
  Marathahalli Bridge, Kadubeesanahalli/Bellandur ORR, Electronic City, HSR, Koramangala,
  Sarjapur Rd, KR Puram, Hebbal …) with columns
  `lat,lng,area,corridor,accident_count,fatal,serious,minor,cause,time_of_day,source`. The
  file header openly discloses the data as curated/illustrative. `training/blackspots.py`
  loads it with only the stdlib `csv` module (so the serving layer can import it without
  pandas), caches it (`lru_cache`), and derives a per-spot **danger `weight` in [0,1]** from
  a severity-weighted accident load (fatal ×5, serious ×2, minor ×1, normalized). That
  weight is the dominant driver of both the training label and the runtime black-spot
  features. Files: `training/blackspots.py`, `training/data/blackspots.csv`.

- **Corridor definitions** — the 9 demo corridor bounding boxes (Silk Board/ORR,
  Marathahalli, Bellandur ORR, Electronic City, HSR, Koramangala, Sarjapur Rd, KR Puram,
  Hebbal), plus the union bbox and a `haversine_m` distance helper. Kept dependency-free so
  both `training/` and `app/` can import it. File: `training/corridors.py`.

- **Real government / open accident data** — `python -m training.collect` (default `--gov`)
  downloads the **Bengaluru Traffic Police station-wise crash counts 2024** from the keyless
  OpenCity CKAN mirror, keeps only stations whose jurisdiction overlaps a corridor, maps each
  to its corridor centroid (honest jurisdiction-level geotag, not a fabricated per-incident
  coordinate), derives a fatal/serious/minor mix, and **appends** `source=gov` rows to
  `blackspots.csv`. Idempotent via a 350 m dedup radius; caches the raw CSV under
  `training/data/gov/` for provenance; writes nothing if the source is unreachable. File:
  `training/collect.py`.

- **AI-assisted news extraction (collector side)** — `python -m training.collect
  --news <file>` runs the *same* Gemini extraction the API uses over a file of article
  texts and appends `source=news` rows. Skipped with a clear message when `GEMINI_API_KEY`
  is unset. Files: `training/collect.py` (+ `app/news_extract.py`).

- **Real OSM road network** — `python -m training.osm` fetches drivable `highway` ways from
  the **Overpass API** for each corridor bbox (plain HTTP via `requests`, with mirror
  failover, backoff, and a descriptive User-Agent; `osmnx` is deliberately avoided), maps
  OSM tags onto the same `road_type/lanes/speed_limit/junction` vocabulary the synthetic
  path uses, and writes the committed `training/data/osm/segments.parquet` (+ raw per-corridor
  JSON under `training/data/osm/raw/`). The parquet caches **only road-network geometry** —
  black-spot proximity is intentionally *not* baked in, so appending a black spot never
  leaves the cache stale. File: `training/osm.py`.

### 2.2 Segment materialization (real OSM + disclosed synthetic filler)

The single canonical way the pipeline turns corridors into scorable road segments is
`osm.load_segments(seed=42)`. It reads the committed OSM parquet where available and, for
any corridor with fewer than `MIN_REAL_SEGMENTS` (8) real ways, appends the **seeded
synthetic grid** for that corridor (grid + positional jitter, plausible per-road-type
lanes/speed priors). Both real and synthetic rows are the same `synth.Segment` dataclass,
so everything downstream is agnostic. Every load re-snaps each segment's
`distance_to_nearest_blackspot` / `blackspot_weight` to the **current** `blackspots.csv` via
the one canonical `snap_blackspot_features` (fixed rounding — load-bearing for reproducible
metrics). Synthetic filler is **disclosed** as synthetic (honesty rule, `03`). If the
parquet is absent entirely, this degrades to pure-synthetic and the pipeline still runs
offline. `train.py`, `precompute.py`, and `export_seed.py` all go through this one path, so
they never disagree. Files: `training/osm.py` (`load_segments`), `training/synth.py`
(`Segment`, `_segments_for_corridor`, `snap_blackspot_features`, `nearest_blackspot`).

### 2.3 Feature engineering (shared by training AND serving)

`training/features.py` is the **single source of truth** for turning a `(segment, context)`
pair into the model's numeric vector, imported by both the trainer and the FastAPI service
so **serving matches training exactly**. It fixes `FEATURE_ORDER` (14 features), the
categorical encoders (`ROAD_TYPES`, `TIME_BUCKETS`, `WEATHER`, `TRAFFIC_DENSITY`), the
black-spot proximity decay (`DECAY_M = 300 m`, `blackspot_proximity = exp(-dist/DECAY_M)`),
and weather→(rainfall_mm, visibility_km) priors. It exposes `static_features`,
`context_features`, `build_feature_row`, `time_bucket_from_hour`, `parse_timestamp`
(tolerant of bad/absent timestamps), and `featurize_point` — the serving convenience that
featurizes an arbitrary `(lat, lng, context)` against the bundled black spots (defaulting
static road attributes to a typical arterial, since the standalone service has no OSM/DB).
Feature vector: `road_type_code, lanes, speed_limit, junction,
distance_to_nearest_blackspot, blackspot_weight, blackspot_proximity, time_bucket_code,
day_of_week, is_weekend, weather_code, rainfall_mm, visibility_km, traffic_density_code`.
File: `training/features.py`.

### 2.4 Labeling (transparent 0–10 target)

`training/label.py::risk_score` derives the regression target as a **transparent,
monotonic** function of the encoded feature row: a proximity-weighted black-spot base
(dominant driver), a road-geometry contribution (speed/lanes/junction/road-type), and
context multipliers (weather, visibility, time-of-day, weekend, traffic), with context
scaled by proximity so empty roads stay calm. Coefficients are calibrated so calm roads sit
~0–2, a recognizable hotspot lands ~4–8, and 8–10 is reserved for genuinely extreme
stacking of danger. To avoid the "synthesize a formula then re-learn it" trap, `train.py`
adds seeded label noise so the model must **generalize** rather than invert the equation.
`level_for` here bands the score (LOW `<2`, MEDIUM `2–<4`, HIGH `≥4`). File:
`training/label.py`.

### 2.5 Factor attribution (SHAP → fixed vocabulary)

`training/factors.py` maps model features / SHAP contributions onto the **closed
`FactorCode` vocabulary** (`poor_lighting, heavy_truck_traffic, sharp_curve, junction,
high_speed_zone, rain, low_visibility, high_traffic, accident_blackspot, narrow_road,
active_hazard`) so Gemma prompts stay stable. `feature_to_factor` resolves a feature to a
context-correct code (e.g. `weather_code` → `rain` vs `low_visibility` depending on the
actual weather); `cause_to_factor` refines a point near a real spot with that spot's
dominant cause. `rank_factor_codes` is the **single source of truth** for top-N factor
selection: it keeps only features that *push risk up* (positive SHAP), de-dupes, truncates
to `top_k`, appends the nearest spot's cause as a secondary factor, and returns `[]` for a
genuinely low-risk point (so a calm point never falsely claims to be near a hotspot). This
one function feeds `/predict`, the heatmap precompute, and the Postgres seed so all three
agree. File: `training/factors.py` (mirrors `app/schemas.py::FactorCode` — kept in sync).

### 2.6 Model training (entrypoint)

`python -m training.train` runs the whole reproducible pipeline (seeded numpy + XGBoost +
`random`) and writes every artifact. It builds the training table by expanding each segment
across 6 representative `(time, weather, traffic)` contexts, adds seeded label noise, then
performs a **geographic hold-out**: it trains an eval model on all corridors *except*
`electronic_city`, measures MAE/RMSE + band accuracy + ROC-AUC (for "is High?") + a 3×3
confusion matrix on that unseen corridor, and then retrains a final model on **all**
corridors for the shipped artifact. XGBoost params: 300 trees, depth 5, lr 0.08,
subsample/colsample 0.9, `reg:squarederror`. It computes global SHAP importances (with a
gain-importance fallback) and writes:

| Artifact | Contents |
|---|---|
| `models/risk-xgb.ubj` | the trained XGBoost regressor |
| `models/feature_schema.json` | version, `trainedAt`, `featureOrder`/`featureDisplay`, encoders, `decayMeters`, `shapMeanAbs`, `factorVocabulary` — **serving must match this** |
| `models/metrics.json` | MAE/RMSE, band accuracy, confusion, ROC-AUC, holdout area, row counts, top SHAP features |
| `models/precomputed_risk.parquet` | via `precompute` (below) |

When `$SEED_OUT` is set it also emits the Postgres seed CSVs (via `export_seed`) so a Docker
build can bake them. File: `training/train.py`.

### 2.7 Precompute (fast heatmap tiles)

`training/precompute.py::precompute_and_write` scores every segment across a representative
context for each of the 4 time buckets, assigns each to an **H3 cell** (resolution 8, with a
stable pseudo-index fallback if `h3` is missing), attaches the top-3 factor codes (via the
shared `rank_factor_codes`), rounds-then-bands so `riskScore` and `riskLevel` never disagree
at a boundary, and collapses duplicate segments sharing an H3 cell/bucket to the **max risk**
(keeping the winning segment's factors). Output columns: `h3, lat, lng, corridor,
time_bucket, riskScore, riskLevel, factors` (`;`-joined codes). Falls back to
`precomputed_risk.json` if parquet write fails. This file is exactly what `/predict/heatmap`
serves. File: `training/precompute.py`.

### 2.8 Seed export (→ Postgres, DB-free)

`python -m training.export_seed --out <dir>` runs the same seeded pipeline and writes three
CSVs whose columns **exactly match** `db/init.sql` so the backend can load them into Postgres
on a fresh volume — the ai-service itself stays DB-free (stdlib `csv` only). Files:
`black_spot.csv` (one row per curated spot, `source=curated`, derived `bs_<corridor>_<nn>`
ids, `danger_weight` = severity-weighted 0–1, `grievous` ← curated `serious`),
`road_segment.csv` (per synthesized/real segment, `junction` as `true`/`false`), and
`precomputed_risk.csv` (model-scored grid × buckets, kept **per-segment / not H3-collapsed**
so `segment_id` is a valid FK; `factors` `;`-joined; trains the model first if missing).
Deterministic (seed 42) → byte-identical CSVs. Also invoked automatically by `train.py` when
`$SEED_OUT` is set. File: `training/export_seed.py`.

### 2.9 Inference API (FastAPI serving)

The `app/` package is the served surface (see §4 for the endpoint list). Key pieces:

- **`app/main.py`** — creates the FastAPI app, permissive-CORS for dev, reads config from
  env, loads the model singleton at startup, and defines all endpoints. On startup it logs
  whether it is serving the **real** XGBoost model or **mock** scores. Includes the
  deterministic grid-heatmap fallback used when precompute has no tiles for a bbox.

- **`app/model.py`** — the `RiskModel` singleton. Loads `risk-xgb.ubj` + `feature_schema.json`
  + `precomputed_risk.parquet` (or `.json`) and the curated black spots at import. `is_ready()`
  gates real vs mock; `has_precomputed()` gates the fast heatmap path. `featurize` delegates to
  the shared `training.features.featurize_point`, `predict_score` clamps to [0,10], and
  `shap_contributions` uses a `shap.TreeExplainer` with a schema-`shapMeanAbs` fallback. Any
  missing/failed artifact degrades gracefully to mock.

- **`app/predict.py`** — bridges the loaded model to the doc-07 response shapes:
  `predict_point` (featurize → score → SHAP factors → `PredictResult` pieces), `heatmap_cells`
  (serve from precomputed tiles, bbox + time-bucket filter, retry ignoring the bucket if a
  bbox has none), `_factor_detail_from_shap` (delegates to the shared `rank_factor_codes`),
  `_parse_factors` (tolerantly parse the stored `;`-joined factor string), and `level_for`
  (the band rule).

- **`app/scoring.py`** — the deterministic **mock** used only when no model is loaded. Same
  lat/lng → same score/factors (SHA-256 hashing), context nudges the score, so the whole
  stack can integrate against realistic shapes before/without a trained model.

- **`app/schemas.py`** — Pydantic v2 request/response models and the two **shared
  vocabularies** (`RiskLevel`, `FactorCode` + `FACTOR_LABELS`) that must match the
  Spring/Android/React sides. Shapes are the source of truth described in `07`.

### 2.10 News extraction (Gemini, internal only)

`app/news_extract.py` turns raw Bengaluru news text into structured accident records via the
**current unified Google Gen AI SDK** (`from google import genai`; the legacy
`google-generativeai` is deliberately not used). It constrains Gemini to a fixed JSON
`response_schema` at `temperature=0`, then re-validates on our side: coerces `time_of_day` /
`severity` to the known buckets, drops records outside the 9-corridor Bengaluru region, and
tags the nearest corridor. `GEMINI_MODEL` (default `gemini-2.5-flash`) and `GEMINI_API_KEY`
come from env; the key is never logged. **Graceful fallback:** if the key is absent/blank or
the SDK is missing, `is_enabled()` is False and the endpoint returns a 503 (`is_enabled` /
`disabled_reason` also let the collector skip the news path). Shared by both the API endpoint
and `training.collect --news`. File: `app/news_extract.py`.

### 2.11 Decision spikes (off the serving path)

`training/spikes/` holds throw-away, evidence-first experiments that only *read* the
committed artifacts and never get imported by the API or trainer.
`gemma_predict_eval.py` is a config-driven Stage-1 evaluation of a **hosted Gemma 4** used as
a numeric 0–10 predictor, measured against the XGBoost model as ground truth (MAE/RMSE,
Pearson/Spearman, band agreement + confusion, determinism / band-flip rate, factor Jaccard,
latency). Gemma sees the same feature row rendered to neutral language (the XGBoost score is
never leaked) with factors constrained to the fixed vocabulary. It exits cleanly (0) when the
key/SDK/model is missing and writes a CSV + `gemma_eval_report.md` verdict. It exists to
justify the "XGBoost predicts, Gemma explains" decision empirically. Files:
`training/spikes/gemma_predict_eval.py`, `training/spikes/README.md`.

---

## 3. Main flows

### 3.1 Offline training / precompute pipeline (end-to-end)

Runnable steps under `training/` (build order from `07`):

```
collect → osm → (load_segments = real OSM + synthetic filler) → features → label → train → precompute → export_seed
```

1. **collect** (`training/collect.py`, one-shot, networked) — append real BTP gov rows and
   optional Gemini-news rows to the curated `blackspots.csv`.
2. **osm** (`training/osm.py`, one-shot, networked) — fetch real OSM ways per corridor →
   commit `data/osm/segments.parquet` (road geometry only).
3. **train** (`training/train.py`, offline, seeded, the entrypoint) —
   `load_segments` materializes real+synthetic segments and re-snaps black-spot proximity to
   the current `blackspots.csv`; `features` + `label` build the `(X, y, corridor)` table
   across 6 contexts; a **geographic hold-out** (train off `electronic_city`, test on it)
   yields honest metrics; the final model retrains on all corridors; SHAP importances +
   schema + metrics are written; **precompute** scores the segment × time-bucket H3 tiles.
   Optionally emits the Postgres seed CSVs when `$SEED_OUT` is set.
4. **export_seed** (`training/export_seed.py`) — deterministic `black_spot.csv` /
   `road_segment.csv` / `precomputed_risk.csv` matching `db/init.sql` for the backend to load.

In Docker this whole flow runs at **build time** (`RUN python -m training.train`), so the
image ships real artifacts and the container is network-free at runtime.

### 3.2 Online inference: request → score → factors

For `POST /predict` (per point):

```
Spring → POST /predict
  → app/main.py::predict
      if MODEL.is_ready():
        app/predict.py::predict_point
          → model.featurize(lat,lng,ctx)        (training.features.featurize_point;
                                                   nearest curated black spot drives risk)
          → model.predict_score(row)            (XGBoost, clamped 0–10)  → riskScore
          → level_for(score)                     (band: <2 low / <4 med / ≥4 high) → riskLevel
          → _factor_detail_from_shap             (model.shap_contributions
                                                   → factors.rank_factor_codes) → factors/factorDetail
      else:
        app/scoring.py mock (deterministic)
  → PredictResponse {results:[{id, riskScore, riskLevel, factors, factorDetail}]}
```

For `POST /predict/heatmap`: if the model and precompute are ready,
`app/predict.py::heatmap_cells` filters `precomputed_risk.parquet` by bbox + time bucket and
returns `HeatmapCell`s; otherwise `app/main.py::_grid_heatmap` synthesizes a deterministic
~12-cell grid (model if ready, else mock) so the map is never empty.

Spring wraps these as its public `POST /api/v1/risk/score` and `GET /api/v1/risk/heatmap`,
adding auth/rate-limit, community-hazard merging, tile caching, and Directions integration
(see `04-api-spec.md`). Apps talk only to Spring.

---

## 4. Inference API surface

FastAPI + Uvicorn, base URL `http://ai-service:8000`, **not public**. Shapes match
`07-risk-engine.md` exactly (all defined in `app/schemas.py`, implemented in `app/main.py`).

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/health` | Liveness probe → `{ "status": "ok" }`. |
| `GET` | `/model/info` | Transparency: `version`, `trainedAt`, feature list, `metrics` (from `metrics.json` — mae/rmse/band_accuracy/roc_auc_high/holdout_area), and the full `factorVocabulary`. Falls back to a placeholder feature list + metrics in mock mode. |
| `POST` | `/predict` | Score one or more `points` with live `context` (timestamp/weather/trafficDensity). Returns per point: `riskScore` (0–10), `riskLevel`, top `factors`, and weighted `factorDetail` (SHAP-derived, or deterministic mock when no model). |
| `POST` | `/predict/heatmap` | Fast map overlay: given a `bbox` (`[minLng,minLat,maxLng,maxLat]`) + `time`, returns H3 `cells` (`h3`, `riskScore`, `riskLevel`, `factors`) from `precomputed_risk.parquet`, plus `ttlSeconds` (900). Grid fallback when a bbox has no tiles. |
| `POST` | `/extract/news` | Optional/demo (internal). Gemini extracts structured accident `records` from `text`. Returns `503` (`{detail, records:[]}`) when disabled (no `GEMINI_API_KEY`/SDK), `502` on upstream failure. |

Interactive docs at `/docs`. Verified with `curl` (from `README.md`):

```bash
curl http://localhost:8000/health
curl http://localhost:8000/model/info
curl -s -X POST http://localhost:8000/predict -H 'Content-Type: application/json' \
  -d '{"points":[{"id":"seg_123","lat":12.9172,"lng":77.6238}],
       "context":{"timestamp":"2026-07-01T21:30:00+05:30","weather":"rain","trafficDensity":"high"}}'
curl -s -X POST http://localhost:8000/predict/heatmap -H 'Content-Type: application/json' \
  -d '{"bbox":[77.60,12.90,77.68,12.96],"time":"2026-07-01T21:30:00+05:30"}'
```

---

## 5. Config, data, and contract

### Config (env, safe defaults)

Config is read from environment variables with safe defaults; no secrets committed. There is
no single `config.py` — constants live per-module near where they are used (a deviation from
coding-guidelines §6 worth consolidating later).

| Var | Default | Where | Purpose |
|---|---|---|---|
| `AI_SERVICE_PORT` | `8000` | `app/main.py` | Service port. |
| `MODEL_VERSION` | `2026.07.01` | `app/main.py` | Fallback version when `feature_schema.json` is absent (mock mode). The trained artifacts carry their own build-date version, e.g. `2026.07.11`. |
| `GEMINI_API_KEY` | *(unset)* | `app/news_extract.py`, spike | Enables `/extract/news` + `collect --news`; absent → 503 / skipped. Never logged. |
| `GEMINI_MODEL` | `gemini-2.5-flash` | `app/news_extract.py` | News-extraction model id. |
| `DATA_GOV_IN_API_KEY` | *(unset)* | `training/collect.py` | Optional; attached as a query param (OpenCity mirror is keyless). |
| `SEED_OUT` | `/export` | `training/train.py`, `training/export_seed.py` | When set, `train` also emits the Postgres seed CSVs; `export_seed`'s default out dir. |
| `GEMMA_EVAL_*` | *(various)* | `training/spikes/` | Spike-only overrides (model, sample size, repeats, temperature, seed, pacing, label). |

`docker-compose.yml` runs `ai-service` on port 8000 with a `/health` healthcheck and passes
`GEMINI_API_KEY` through; the backend depends on it being healthy and reaches it at
`http://ai-service:8000`.

### Data & artifacts

- **Committed inputs:** `training/data/blackspots.csv` (curated signal),
  `training/data/gov/` (cached BTP CSV), `training/data/osm/segments.parquet` +
  `training/data/osm/raw/*.json` (real OSM network + provenance).
- **Model artifacts (`models/`):** `risk-xgb.ubj`, `feature_schema.json`, `metrics.json`,
  `precomputed_risk.parquet`. These are **generated** by `train.py`; the Docker build trains
  them (`.dockerignore` excludes host-built `models/` so the image always trains its own).
- **Serving must match training:** the runtime loads `feature_schema.json` and reuses
  `training.features` / `training.factors`, so a served prediction is built the exact way the
  model was trained.
- Current shipped metrics (geo hold-out on `electronic_city`, 14 features): MAE ≈ 0.24,
  RMSE ≈ 0.31, band accuracy ≈ 0.965, ROC-AUC(high) ≈ 0.999 — see `models/metrics.json`.

### Contracts this service must match

- **`07-risk-engine.md`** — the AI-service API shapes (`/health`, `/model/info`, `/predict`,
  `/predict/heatmap`, `/extract/news`). `app/schemas.py` is the implementation.
- **`03-data-and-model.md`** — data strategy, the 14-feature set, the **band rule**
  (`LOW <2 / MED 2–<4 / HIGH ≥4`), and the fixed factor vocabulary. The band rule is
  duplicated in `training/label.py`, `app/predict.py`, `app/scoring.py` (and the Java/JS
  sides) — **change all together**.
- **`db/init.sql`** — the column order/names that `training/export_seed.py` must emit for the
  three seed CSVs (`black_spot`, `road_segment`, `precomputed_risk`).
- **Shared enums** (`RiskLevel`, `FactorCode`) must stay in sync across Spring, Android, and
  the dashboard (engineering-principles / `update-api-contract`).
