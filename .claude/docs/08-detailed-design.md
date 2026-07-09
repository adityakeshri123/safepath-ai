# 08 · Detailed Design (living document)

> **Living doc — update it after every phase.** Append a dated entry to the Design Log and
> refresh the DB diagram / flows whenever the design changes. High-level architecture is in
> [`02-architecture.md`](02-architecture.md); this is the detailed "how it actually works."

## 1. The two brains + service split

```
Android / Dashboard ──HTTP──► backend (Spring Boot, owns state & orchestration)
                                    │
                     ┌──────────────┼─────────────────┐
                     ▼              ▼                  ▼
             ai-service (Python)  PostgreSQL      Google Maps APIs
             XGBoost + SHAP       (durable store)  (directions/roads)
             model-only, no DB
```

- **ai-service** = ML only. No DB. Loads a pretrained model and answers `/predict`.
- **backend** = all business logic + **the only thing that touches Postgres**.
- **Apps** talk only to the backend.

## 2. Model lifecycle — trained at BUILD, inferred at RUNTIME

This is the key thing to understand:

```
docker build (ai-service)
   └─ pip install  →  RUN python -m training.train
                         ├─ synthesize + curate data (deterministic, seed=42)
                         ├─ train XGBoost  →  models/risk-xgb.ubj      (baked into image)
                         ├─ SHAP + geo-holdout  →  models/metrics.json
                         └─ precompute scores  →  models/precomputed_risk.parquet
                                                  └─ export seed CSVs → db/seed/  (committed)
runtime (ai-service container)
   └─ startup: load models/risk-xgb.ubj once (singleton)
   └─ POST /predict: featurize (lat,lng,context) → model.predict() → SHAP factors
        • the model is NOT retrained per request
        • per-request scores are NOT stored (computed → returned → discarded)
```

- **Model** = a build artifact (a file in the image). Regenerated **identically** on any
  laptop (fixed seed) — so it's portable by reproducibility, not by being committed.
- **Precomputed scores** = generated at build, and **exported to `db/seed/`** so they can be
  loaded into Postgres (see §3).

## 3. Data storage & portability

**Postgres is the runtime source of truth** (backend owns it). What lives where:

| Data | Storage | Persistence / portability |
|------|---------|---------------------------|
| Model (`risk-xgb.ubj`) | file in ai-service image | rebuilt identically (seed=42) |
| Black spots / segments / precomputed risk | **Postgres**, seeded from `db/seed/*.csv` | seed CSVs **committed** → identical on every laptop |
| Hazards (user-created) | **Postgres** `hazard` table | durable in the `pgdata` volume; survives restarts |
| Real accident data | **Postgres** `accident` (empty now) | populated in **Phase 7** |

- **`db/seed/`** — committed CSVs (deterministic synthetic + curated). Loaded into Postgres
  on first run → the DB has identical data on every machine. This is the "backup in repo."
- **`db/backup/`** — `make db-dump` writes a `pg_dump` here (committed) to carry a specific
  laptop's *live* data (e.g. demo hazards) to another machine; `make db-restore` loads it.
- **`pgdata`** named volume — persists Postgres across `docker compose stop/up`; only wiped
  by `docker compose down -v`.

**Generic structure now, real data later:** the schema is final and generic. Today it holds
synthetic/curated rows; **Phase 7** repopulates the same tables with real gov/OSM/news data —
no schema change, only the seed source.

## 4. Database schema (ER)

```
 black_spot ─────────────┐ (danger anchor)
   id (PK)               │
   name, area, corridor  │        ┌──────────────── precomputed_risk
   lat, lng              │        │ segment_id (FK)──┐ (PK: segment_id+time_bucket)
   accident_count        │        │ time_bucket      │  risk_score, risk_level
   fatal/grievous/minor  │        │ factors, h3      │  factors, h3
   danger_weight         │        └──────────────────┘
   cause, source         │                 ▲
                         │                 │ (FK)
 road_segment ◄──────────┘        ┌────────┘
   id (PK)                        │
   corridor, lat, lng             │
   road_type, lanes, speed_limit  │
   junction                       │
   distance_to_nearest_blackspot ─┘
   blackspot_weight

 accident (Phase 7)                hazard (dynamic)
   id (PK)                           id (PK, uuid)
   black_spot_id (FK)                type, description
   segment_id (FK)                   status, votes
   severity, cause                   lat, lng
   occurred_at, lat, lng             reported_at, client_id
   source

 (every table also has created_at / updated_at, auto-updated by trigger set_updated_at)
```

### Table purposes
| Table | Purpose | Populated by |
|-------|---------|--------------|
| `black_spot` | Curated real hotspots — the danger anchors the model keys off | seed (curated) → Phase 7 real |
| `road_segment` | The units we score (features per segment) | seed (synthetic) → Phase 7 OSM |
| `precomputed_risk` | Base risk per segment × time-bucket — the heatmap source | seed (model output) → Phase 7 retrain |
| `hazard` | Live community reports; merged into `/risk/score` within 150m | runtime (users) |
| `accident` | Raw geotagged accident records | **Phase 7** (gov/news/iRAD) |

## 5. Key data flows

**Risk score** (live): `App → backend /risk/score → ai-service /predict (model) → backend
merges active hazards from Postgres (≤150m: +2.0, active_hazard factor) → response`.

**Heatmap**: `App/Dashboard → backend /risk/heatmap → reads precomputed_risk from Postgres`.

**Hazard report**: `App → backend POST /hazards → INSERT into Postgres hazard → visible to
all clients + affects nearby /risk/score`.

**Seeding** (first run / fresh volume): `db/init.sql creates tables → db/seed/*.csv loaded
into black_spot/road_segment/precomputed_risk → backend serves from Postgres`.

## 6. Design Log (append after each phase)

- **Phase 0** — Monorepo, docker-compose stack, frozen contract + mock (in-memory), PostGIS
  schema skeleton. Data was canned/in-memory.
- **Phase 1** — Real XGBoost model (trained at build; MAE 0.331 geo-holdout on
  electronic_city), ai-service serving, backend wired to `/predict` + hazard merge.
  **Persistence upgrade (this change):** move all data into Postgres (backend + JPA), commit
  seed data under `db/seed/`, add `db/backup/` + `make db-dump/db-restore`. Generic schema;
  synthetic seed now, real in Phase 7.
- **App track (map + overlay)** — Android: Google Map + live risk heatmap (H3 cell →
  colored circle from `/risk/heatmap`) + hazard markers; MVVM + Retrofit to `/api/v1`
  (maps-compose 6.1.2, Uber h3 4.1.3, Retrofit 2.11). Code-complete; built/run in Android
  Studio (needs `MAPS_API_KEY` + backend running).
- _(next phases append here)_
- **Phase 2 (AI experience)** — Android: on-device **Gemma** (MediaPipe `tasks-genai` 0.10.24)
  explains risk from `/risk/score` factors, with a template fallback when the model bundle is
  absent; **voice** (TTS warnings + STT "Ask AI"); **proximity trigger** speaks before a
  high-risk cell (≤350m, debounced per H3 cell). Code-complete; run in Android Studio (push the
  Gemma .task bundle; mic permission).
- **Phase 3 (routing & community)** — backend `/route/safe`: Google Directions (alternatives)
  with a deterministic no-key fallback; per-route risk by sampling 8–15 points → one batched
  `/predict`; high-risk sub-segments flagged. Android: Fastest-vs-Safest comparison + risk-colored
  route polyline + report-hazard FAB (`POST /hazards`). Backend verified live in Docker.
- **Phase 4 (dashboard)** — React authority dashboard: KPI cards, top black-spots table,
  risk-trend chart (inline SVG), hazard triage queue, MapLibre + h3-js heatmap (graceful
  degrade if tiles fail). Reads `/api/v1/dashboard/*` from Postgres. Verified live via
  Playwright: real data (Silk Board 9.5, 4 active hazards, 80 heatmap cells).
- **App build verified** — installed the Android toolchain (JDK 17, Android SDK 34, Gradle 8.9)
  and compiled the app to `app-debug.apk` (`./gradlew :app:assembleDebug` → BUILD SUCCESSFUL).
  Fixes: `com.uber:h3` 4.1.3→4.4.0; maps-compose marker API `rememberUpdatedMarkerState`→
  `rememberMarkerState` (6.1.2); Material3 exposed-dropdown → plain `DropdownMenu` + file-level
  `ExperimentalMaterial3Api` opt-in for `ModalBottomSheet`. Committed the Gradle wrapper jar so
  the project builds on clone.
- **Phase 5 (resilience & polish, 2026-07-02)** — **Android offline:** Room cache
  (`data/local/SafePathDatabase`, v1, destructive migration — it's a cache): heatmap cells keyed
  by H3 honoring the response's `ttlSeconds` anchored at `generatedAt` (served on IOException;
  flagged stale past TTL), single-row last-route cache (replayed when origin+destination within
  300 m), and a hazard-report outbox flushed on reconnect/app-resume (`ConnectivityObserver` =
  NetworkCallback flow, online = INTERNET+VALIDATED). Stable `clientId` = persisted random UUID
  (replaces ANDROID_ID). Offline banner + queued-count chip + friendly offline copy; raw
  exception text never reaches the driver. **Backend:** 7 curated demo hazards seeded iff the
  `hazard` table is empty (deterministic content, `clientId='seed-demo'`, relative `reportedAt`
  20 min–6 h, ~50 m from seeded black spots so they merge into `/risk/score`); POST /hazards
  dedupes on (clientId, reportedAt µs-truncated, type) — retry returns the existing id, same 201
  shape (contract unchanged); `reported_at` now app-settable + dedupe index; malformed
  bbox/JSON/enum/reportedAt → 400, unknown path → 404, unknown method → 405 (ApiError shape).
  **Dashboard:** per-panel skeleton/empty/error states with Retry, 30 s silent polling
  (stale-data-over-error on failed polls, self-heals), "last updated" captions, favicon/title.
  **Verified:** fresh volume `docker compose up` → 15/441/1764/7 rows seeded; curl checks for
  dedupe + all error cases; Playwright on :5173 (KPIs, 7-hazard queue, trend, 80-cell heatmap);
  `assembleDebug`, `npm run build`, `mvn compile`, `py_compile` all pass. Weather/traffic context
  wiring deliberately deferred to Phase 7 (needs API keys).
- **Phase 6 (demo prep, 2026-07-02)** — **Android demo mode** (DEBUG builds only): "Demo"
  chip replays a scripted 33-fix drive (`DemoDriveSimulator`, Sony World → Silk Board →
  beyond, 1 Hz) through the normal marker + proximity path so the spoken warning fires on
  cue; stop→start replays and re-arms the warning; dead in release builds. **Instant
  explanations:** Room-cached last Gemma wording per H3 cell (`ExplanationStore`, DB v2) +
  one built-in canned Silk Board entry — wording only, scores always live; cached text
  shows/speaks immediately, live Gemma silently replaces it (never speaks twice; a template
  never downgrades cached text). **Postman mock** (backup backend): mock server on the
  road-intelligence collection, 10 examples captured from the live seeded stack (Silk Board
  score 9.1, 78/90-cell heatmaps, routes, 7 hazards, summary); private —
  https://ab02696d-43f9-4518-95af-2c0109368404.mock.pstmn.io. **`docs/demo-runbook.md`:**
  locked dataset+route, T-60 checklist, 3-min operator script, fallback layers (restart →
  mock → video), judge Q&A. Rehearsal + backup recording remain human tasks (runbook §3/§5).
- **Phase 7 (real data ingestion, 2026-07-09)** — replaced the demo's synthetic data with
  real Bengaluru data under the *unchanged* pipeline (`collect→osm→features→label→train→
  precompute`); model, 14-feature schema, and ai-service API contract all frozen — only the
  data source changed.
  **Real road network:** `training/osm.py` fetches OSM ways via the Overpass API over the 9
  corridor bboxes, one-shot and committed to `training/data/osm/segments.parquet` (+ raw JSON
  provenance) so Docker builds stay network-free; **9503 real segments** replace the synthetic
  7×7 grid (`synth.py` stays as disclosed sparse-area filler, unused — every corridor clears
  the threshold). Segment IDs are now `osm_<corridor>_<wayid>`. The cached parquet holds **only**
  road-network attributes; black-spot-proximity features are recomputed from the current
  `blackspots.csv` in the single canonical loader `osm.load_segments` (via
  `synth.snap_blackspot_features`) on every run — appending accidents can never silently train
  on stale distances (a mid-phase footgun; the interim `resnap_blackspots.py` was folded in and
  deleted).
  **Real accidents:** `training/collect.py` ingests the BTP "Station-wise Crashes 2024" CSV
  (keyless CKAN/OpenCity mirror, cached under `training/data/gov/`) → +3 `source=gov` rows
  (police-station jurisdiction mapped to corridor centroid, real fatal count + documented 40/60
  serious/minor split; MoRTH/data.gov.in black-spot lists are PDFs/aggregates, not row-level geo
  CSV — noted honestly). `POST /extract/news` (internal ai-service endpoint, not in
  `04-api-spec.md`) turns Bengaluru news text into structured accident records via
  `google-genai==2.8.0` / `gemini-2.5-flash` (JSON-schema output, region-clipped, normalized
  severity/time buckets; graceful HTTP 503 when `GEMINI_API_KEY` absent — service still boots) →
  +1 `source=news`. `blackspots.csv` now **curated=15 / gov=3 / news=1 = 19**.
  **Retrain + reseed:** same 14-feature schema, same `electronic_city` geo hold-out. Hold-out
  MAE/RMSE **0.333/0.476** (synthetic baseline) → **0.245/0.313** (real OSM only) →
  **0.249/0.318** (OSM + gov/news — the +4 real anchors add honest held-out variation, one sits
  in the held-out corridor). SHAP #1 driver is now `blackspot_proximity`. `metrics.json` gains
  `comparison`/`labelBasis` blocks (framed as a proximity-to-blackspot signal generalized over
  real geometry, not crash-register accuracy). Seed regenerated to **19 / 9503 / 38012** rows,
  **0 FK violations**; no hardcoded old grid IDs anywhere in the repo. ⚠️ This changed the
  committed `db/seed/*` — the pre-Phase-7 demo-runbook "guaranteed" values were captured on the
  old synthetic seed and must be re-verified against the new seed before relying on them.
  **Backend real-time weather enrichment**
  (serving-time only; ai-service `/predict` contract unchanged, training keeps synthetic weather
  priors). New `OpenWeatherClient` fetches OpenWeather current-weather for a lat/lng and maps the
  condition-id ranges onto the frozen ai-service enum (2xx→`storm`, 3xx/5xx/6xx→`rain`, 7xx→`fog`,
  800→`clear`, 80x→`cloudy`; unknown→`main`-group→`clear`). `WeatherEnricher` populates
  `context.weather` for Bengaluru-region points **unless the caller supplied one** (caller wins —
  needed for scripted/demo mode); wired into `RiskService.score` (first request point) and
  `RouteService.safe` (origin, reused across candidates). Short-TTL in-memory cache (~15 min) keyed
  by a coarse rounded lat/lng cell (also caches misses) keeps us under the ~60/min free-tier limit.
  **Graceful fallback (critical):** no key / failure / timeout / **401 activation lag** → weather
  left unset, ai-service applies its synthetic default; a weather failure never fails a risk/route
  request (logged at info/debug, not error). Config `safepath.weather.*` ← env `OPENWEATHER_API_KEY`
  (now passed to `backend` in docker-compose). **Verified:** 31 unit tests pass (mapping table +
  fallback + caller-wins, HTTP mocked) via Docker maven; live `docker compose up` end-to-end —
  live OpenWeather returned 804/Clouds→`cloudy` for Silk Board, `/risk/score` with no caller weather
  scored medium (no visibility bump) while the same point with caller `weather=fog` scored high with
  a `low_visibility` factor, proving both enrichment and caller-precedence. Key was active (HTTP 200,
  not 401), so the 401 path was exercised only in unit tests.
- **Phase 7 hotfix — enriched context always carries a timestamp (2026-07-09)** — fixed a regression
  the weather enrichment introduced. When a client sent **no `context`** (the Android app always does)
  and OpenWeather succeeded, `WeatherEnricher` built a context with `weather` but a null `timestamp`;
  the ai-service `/predict` schema *requires* `context.timestamp` (frozen), so it returned **422**,
  `AiServiceClient` degraded to the neutral 5.0 fallback, and `/risk/score` (→7.0 after the hazard
  bump) and `/route/safe` (→flat 5.0, no `high` segment) both collapsed. Since the backend owns
  enrichment, the fix is backend-only: every context `WeatherEnricher` returns (all `enrich` /
  `enrichForPoints` paths) now guarantees a `timestamp`, defaulting to **`Asia/Kolkata` "now"** (the
  demo TZ the model buckets time-of-day against) when the caller omits one; caller-supplied timestamps
  still win. ai-service `/predict` contract untouched (verified it still 422s a timestamp-less body);
  public `/api/v1` contract unchanged (`context` was already nullable/enrichable). **Verified:** 33
  backend unit tests pass via Docker maven (added *enriched-context-always-has-a-timestamp* and
  *caller-timestamp-wins* cases to `WeatherEnricherTest`); live `docker compose up -d --build` on the
  real Phase-7 seed — `/risk/score` at Silk Board with **no `context`** now returns **10.0 high**
  (`accident_blackspot` + `active_hazard`) not the 7.0 fallback, `/route/safe` (Sony World→E-City, no
  context) returns two routes (Fastest 31 min/2.3, Safest 36 min/2.2 recommended) each with a `high`
  segment, and the backend log shows no `422`/"using fallback" for `/predict`. Runbook §1/§1.1 updated
  to the clean single-state values (the timestamp caveat is obsolete).
