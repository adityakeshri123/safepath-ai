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
