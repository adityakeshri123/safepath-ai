# Design · road-intelligence-service

The Spring Boot backend for **SafePath AI** — the single public API that the Android
driver app and the React police/government dashboard talk to. It is a pure
**orchestration + state** layer: it carries **zero ML code** and instead composes three
downstreams into the frozen `/api/v1` contract:

- the Python **ai-service** (XGBoost + SHAP) for every numeric risk score, over HTTP;
- **Google Directions** for candidate routes (with a keyless deterministic fallback);
- **PostgreSQL + PostGIS** for all durable state (black spots, road segments, precomputed
  risk tiles, community hazards, accidents).

Its place in the architecture (see [`02-architecture.md`](../../.claude/docs/02-architecture.md)):
apps never call the ai-service directly — they call **only** this service, which keeps
auth, orchestration and rate-limiting in one place and the ML service internal. The rule
of thumb it lives by (from [`07-risk-engine.md`](../../.claude/docs/07-risk-engine.md) and
the architecture doc): *precompute the heavy risk offline in Python, adjust cheaply online
here* (live weather, active hazards, route aggregation), and **degrade gracefully** so the
demo never hard-fails when a downstream is missing.

- **Stack:** Spring Boot 3.3.x · Java 21 · Maven · Spring Data JPA + PostgreSQL driver
  (`pom.xml` — no ML dependencies, no `hibernate-spatial`).
- **Base path:** `/api/v1`. **Health:** `GET /actuator/health` (+ `/info`).
- **Contract mirrored:** [`04-api-spec.md`](../../.claude/docs/04-api-spec.md) +
  [`openapi.yaml`](openapi.yaml) (both in sync), backed by
  [`07-risk-engine.md`](../../.claude/docs/07-risk-engine.md) and
  [`08-detailed-design.md`](../../.claude/docs/08-detailed-design.md).

> The `README.md` in this folder still describes the earlier "Phase 0 mock / in-memory
> repositories" state. The code on disk is well past that: every endpoint is wired to the
> real ai-service, Google Directions, OpenWeather and Postgres. **This `Design.md` reflects
> the code as it actually is.**

---

## Package layout (standard layered)

Root package `ai.safepath.roadintelligence` — thin `controller` → `service`
(all business logic) → `repository` (the only DB touchpoint) → `domain` (entities +
enums), plus supporting `dto`, `client`, `config`, `util`, `exception`.

```
src/main/java/ai/safepath/roadintelligence/
├── RoadIntelligenceApplication.java     @SpringBootApplication + @ConfigurationPropertiesScan
├── controller/   Risk · Route · Hazard · Dashboard · Model  (thin — inject a service, delegate)
├── service/      Risk · Route · Hazard · Dashboard · Model · WeatherEnricher  (all logic)
├── repository/   *Repository interfaces + Jpa*Repository impls; repository/jpa/ Spring Data ifaces
├── domain/       RiskLevel · HazardType · FactorCode (enums) + domain/entity/ JPA entities
├── dto/          flat API records (no request/response split) mirroring the contract
├── client/       AiServiceClient · GoogleDirectionsClient · OpenWeatherClient (+ wire DTOs)
├── config/       *Properties (@ConfigurationProperties) · CorsConfig · DataSeeder
├── util/         GeoUtils (bbox + haversine) · PolylineCodec (Google polyline enc/dec)
└── exception/    ApiError · GlobalExceptionHandler (@RestControllerAdvice) · NotFoundException
```

---

## Features

### A. Risk scoring — `POST /api/v1/risk/score`

Scores one or more points/segments under live context. The service **composes**, it does
not predict: it (1) enriches the request context with real current weather, (2) delegates
the numeric prediction to the ai-service `/predict`, then (3) merges nearby active
community hazards into each result. For any scored point within **150 m** of an active
hazard it bumps `riskScore` by **+2.0** (capped at 10), appends the `active_hazard` factor,
and re-derives `riskLevel` — but only ever *upward* (`maxLevel` never downgrades below what
the model reported). The ai-service echoes only ids, so coordinates for the proximity check
are recovered positionally from the request. If the ai-service is down, the client returns a
per-point fallback (medium / 5.0) so the endpoint still answers `200`.

- **Controller:** `controller/RiskController.java` (`score`)
- **Service:** `service/RiskService.java` — `score`, `mergeHazards`, `isNearActiveHazard`,
  factor/level mapping (`HAZARD_MERGE_RADIUS_METERS=150`, `HAZARD_RISK_BUMP=2.0`,
  score→level thresholds `HIGH=7.0` / `MEDIUM=4.0`)
- **Collaborators:** `client/AiServiceClient.java`, `service/WeatherEnricher.java`,
  `repository/HazardRepository.java` (`findByStatus("active")`), `util/GeoUtils.java`
- **DTOs:** `dto/RiskScoreRequest`, `Point`, `RequestContext`, `RiskScoreResponse`,
  `RiskResult`, `FactorDetail`

### B. Heatmap tiles — `GET /api/v1/risk/heatmap`

Serves the risk grid for the current map viewport from **precomputed tiles** (never a live
model call — the "precompute offline, serve fast" principle). The `precomputed_risk` grid is
per *segment × time-bucket*, so many rows can share one H3 cell; the repository collapses to
the **highest-risk row per `h3`** (the conservative, safety-first choice) and sorts
descending by score. Each cell carries its top-N factor codes so the app can explain a
**cached** cell offline with Gemma, without a live `/risk/score` call. A present-but-malformed
`bbox` is rejected `400`; an absent bbox means "everything". Response includes
`generatedAt` and `ttlSeconds=900` telling the app how long to trust the tile offline.

- **Controller:** `controller/RiskController.java` (`heatmap`)
- **Service:** `service/RiskService.java` (`heatmap`, `HEATMAP_TTL_SECONDS=900`)
- **Repository:** `repository/PrecomputedRiskRepository.java` →
  `repository/JpaPrecomputedRiskRepository.java` (`findViewportCells`, `collapseByH3`,
  factor parsing, level derivation) → `repository/jpa/PrecomputedRiskJpaRepository.java`
  (`findInBbox` join on `road_segment`, `findAllWithH3`)
- **DTOs:** `dto/HeatmapResponse`, `dto/HeatmapCell`

> **Note on bands:** the heatmap prefers the *stored* `risk_level`, falling back to the
> band rule `LOW < 2 · MEDIUM [2,4) · HIGH ≥ 4` (kept identical to the Python
> `app.predict.level_for` / `training.label.level_for`), documented inline in
> `JpaPrecomputedRiskRepository.levelFor`.

### C. Safer routing — `POST /api/v1/route/safe`

Returns a **Fastest** and a **Safest** candidate route, each risk-scored along its polyline,
with a recommendation driven by the requested `preference` (`fastest | safest | balanced`).
Flow: fetch candidates from Google Directions (`alternatives=true`); enrich context with
weather once (using the origin); decode each candidate polyline and sample **8–15 evenly
spaced points** (target 12), score them in one batched ai-service call, aggregate to a
route-level 0–10 risk, and flag high-risk (`≥ 7.0`) sub-segments as encoded mini-polylines
for map highlighting. The two options are chosen by **independent minimisations** — Fastest =
global min ETA, Safest = global min risk — so by construction the recommended route is never
riskier than the Fastest. `balanced` prefers the Safest unless it is more than **35 %** slower.

- **Controller:** `controller/RouteController.java` (`safe`)
- **Service:** `service/RouteService.java` — `safe`, `scoreCandidate`, `sampleIndices`,
  `subSegmentPolyline`, `recommendSafest`, `normalizePreference`
  (`TARGET_SAMPLES=12`, `MIN/MAX=8/15`, `HIGH_RISK_THRESHOLD=7.0`,
  `BALANCED_MAX_EXTRA_TIME_FRACTION=0.35`)
- **Collaborators:** `client/GoogleDirectionsClient.java`, `client/AiServiceClient.java`,
  `service/WeatherEnricher.java`, `util/PolylineCodec.java`
- **DTOs:** `dto/SafeRouteRequest`, `dto/SafeRouteResponse`, `dto/RouteOption`,
  `dto/RiskSegment`

### D. Community hazards — `POST /hazards`, `GET /hazards`, `POST /hazards/{id}/vote`

Crowd-sourced hazard CRUD, stateful end-to-end through Postgres.

- **Submit** (`POST /hazards` → `201`): creates and stores an `active` hazard with `0`
  votes and a DB-generated UUID. Handles **offline-sync dedupe** — the Android app queues
  reports offline and retries, so two POSTs with the same `(clientId, reportedAt, type)`
  key return the *existing* hazard rather than inserting a duplicate. `reportedAt` is
  parsed as ISO-8601 (bad value → `400`) and truncated to microseconds to match Postgres
  `timestamptz` precision so a retry's dedupe lookup matches.
- **List** (`GET /hazards`): active hazards in a viewport; filters by `bbox` (plain
  lat/lng range) when supplied, else returns all; malformed bbox → `400`. (`since` is
  accepted but not yet honoured.)
- **Vote** (`POST /hazards/{id}/vote`): increments the vote tally (crowd validation);
  unknown id → `404`.

- **Controller:** `controller/HazardController.java` (`report`, `list`, `vote`)
- **Service:** `service/HazardService.java` — `report`, `parseReportedAt`, `list`, `vote`,
  `queue`
- **Repository:** `repository/HazardRepository.java` (+ `NewHazard` record) →
  `repository/JpaHazardRepository.java` → `repository/jpa/HazardJpaRepository.java`
  (`findByStatusIgnoreCase`, `findFirstByClientIdAndReportedAtAndType`, `findInBbox`,
  `countByStatusIgnoreCase`)
- **DTOs:** `dto/HazardReportRequest`, `dto/HazardCreatedResponse`, `dto/Hazard`,
  `dto/HazardListResponse`, `dto/HazardVoteResponse`

### E. Dashboard / analytics — `GET /dashboard/{summary,heatmap,hazards}`

The police/government read views, all backed by Postgres.

- **Summary** (`/dashboard/summary`): headline `totalHighRiskSegments` (distinct high-risk
  segments in the precomputed grid), `activeHazards` count, top-3 black spots ranked by
  severity-weighted `danger_weight` (scaled 0–1 → 0–10), and a 4-day risk `trend` anchored
  on the *real* precomputed-grid average risk with a small fixed ripple so the chart reads
  as a series. (`region` / `from` / `to` are accepted; region filtering + true date-bucketed
  trend are Phase-7 TODOs called out in the code.)
- **Heatmap** (`/dashboard/heatmap`): same shape as the risk heatmap, wider area (full grid
  collapsed per H3).
- **Hazards** (`/dashboard/hazards`): the hazard triage queue filtered by `status`
  (default `active`).

- **Controller:** `controller/DashboardController.java` (`summary`, `heatmap`, `hazards`)
- **Service:** `service/DashboardService.java` — `summary`, `buildTrend`, `heatmap`,
  `hazards` (`TREND_DAYS=4`, `TREND_RIPPLE`)
- **Repositories:** `repository/RoadSegmentRepository.java` →
  `repository/JpaRoadSegmentRepository.java` (`findTopBlackSpots`, top-3 via
  `BlackSpotJpaRepository.findTopByDanger`), `repository/PrecomputedRiskRepository.java`
  (`countHighRiskSegments`, `averageRiskScore`, `findRegionCells`), `HazardRepository`
- **DTOs:** `dto/DashboardSummaryResponse`, `dto/BlackSpot`, `dto/TrendPoint`,
  `dto/HeatmapResponse`, `dto/HazardListResponse`

### F. Model transparency — `GET /api/v1/model/info`

Proxies the ai-service `GET /model/info` and adapts it to the public DTO: model version,
`trainedAt`, and validation metrics (MAE, RMSE, band accuracy, ROC-AUC for the High class,
held-out corridor) — all measured on a corridor the model never trained on, for the
dashboard/pitch transparency panel. If the ai-service is unavailable it degrades to a safe
placeholder (`"unknown"` + zeros) so the dashboard still renders.

- **Controller:** `controller/ModelController.java` (`info`)
- **Service:** `service/ModelService.java` (`modelInfo`)
- **Client:** `client/AiServiceClient.java` (`getModelInfo`) + wire DTO
  `client/AiModelInfoResponse.java` (snake_case → camelCase via `@JsonProperty`)
- **DTOs:** `dto/ModelInfoResponse` (+ nested `ModelMetrics`)

### G. Real-time weather context enrichment (cross-cutting)

Spring owns real-time signals so the ai-service can stay a frozen numeric predictor. Before
each `/predict` call, `WeatherEnricher` fills `context.weather` from OpenWeather for the
relevant Bengaluru location — **only when the caller didn't supply one** (caller wins, needed
for scripted demos) — and **always guarantees a `timestamp`** (defaulting to `Asia/Kolkata`
"now"), because the ai-service `/predict` schema *requires* a timestamp and would otherwise
`422`. `OpenWeatherClient` maps OpenWeather's numeric condition codes onto the exact
ai-service weather vocabulary (`clear | cloudy | rain | fog | storm`), caches conditions
in-memory per coarse ~1.1 km cell for 15 min (free tier is rate-limited), is scoped to the
Bengaluru bounding box, and returns `Optional.empty()` (never throws) on no-key / failure /
`401` activation-lag — a weather failure must never fail a scoring or routing request.

- **Service:** `service/WeatherEnricher.java` (`enrich`, `enrichForPoints`, `ensureTimestamp`)
- **Client:** `client/OpenWeatherClient.java` (`currentCondition`, `mapConditionId`,
  cache) + wire DTOs
- **Config:** `config/WeatherProperties.java` (Bengaluru bbox, cache TTL/precision)
- **Used by:** `RiskService.score`, `RouteService.safe`

### H. Seed data for a demoable stack (cross-cutting)

`DataSeeder` (a `CommandLineRunner`) loads the durable synthetic/curated tables
(`black_spot`, `road_segment`, `precomputed_risk`) from committed CSVs mounted at `/seed`,
and inserts a curated set of ~7 demo hazards on recognisable Bengaluru corridors (Silk Board,
Kadubeesanahalli ORR, Marathahalli, Bellandur, HSR, Koramangala, Electronic City). It is
**idempotent** — each table is seeded only when empty, so restarts on a persisted volume never
duplicate — and never crashes startup if a file/dir is missing. Each demo hazard sits ~50 m
from a seeded black spot so it sensibly bumps `/risk/score` at that corridor via the 150 m
merge radius.

- **Config:** `config/DataSeeder.java` (RFC-4180 CSV parser, `seedDemoHazards`)

### I. Cross-cutting: error handling, CORS, geo utilities, graceful degradation

- **Global error handling** — `exception/GlobalExceptionHandler.java`
  (`@RestControllerAdvice`) turns exceptions into a consistent `exception/ApiError.java`
  body: validation / unreadable body / type-mismatch / missing param / `IllegalArgumentException`
  → `400`; `NotFoundException` / unmapped path → `404`; wrong method → `405`; anything else
  → `500`. Bad input is always a clean `400`, never a `500`.
- **CORS** — `config/CorsConfig.java` allows the Vite dashboard origin
  (`http://localhost:5173`) on `/api/**`; actuator stays same-origin.
- **Geo utilities** — `util/GeoUtils.java` (lenient + strict bbox parsing, haversine
  distance) and `util/PolylineCodec.java` (Google encoded-polyline enc/dec, precision 5,
  lenient on corrupt input) — shared helpers used by risk/route/hazard flows.
- **Graceful degradation everywhere** — every downstream self-falls-back: ai-service down →
  per-point medium score (`AiServiceClient.predict`); no Google key / Directions failure →
  two deterministic synthesised routes (`GoogleDirectionsClient.fallbackRoutes`); OpenWeather
  absent/`401` → weather left unset (ai-service synthetic default); model info down → zeros.
  The full stack is demoable in Docker with **no external API keys**.

---

## Main flows

**`/risk/score` (compose = predict + enrich + merge):**
```
Android/dashboard ─POST /api/v1/risk/score─▶ RiskController.score
   └▶ RiskService.score
        1. WeatherEnricher.enrichForPoints(context, points)   // OpenWeather (cached, Bengaluru) + guarantee timestamp
        2. AiServiceClient.predict(points, context) ──HTTP──▶ ai-service POST /predict   // XGBoost + SHAP
        3. HazardRepository.findByStatus("active")  ──JPA──▶  Postgres hazard table
        4. for each point: mergeHazards()  // +2.0 within 150m, add active_hazard, raise level (never lower)
   ◀── RiskScoreResponse { results[] }
```

**`/route/safe` (Directions + per-route risk):**
```
Android ─POST /api/v1/route/safe─▶ RouteController.safe
   └▶ RouteService.safe
        1. GoogleDirectionsClient.fetchRoutes(origin, dest) ──HTTP──▶ Google Directions (alternatives=true)
             └─ no key / failure ─▶ 2 deterministic fallback candidates (PolylineCodec)
        2. WeatherEnricher.enrich(context, origin)   // one cached weather lookup, reused per candidate
        3. per candidate: PolylineCodec.decode → sample 8–15 pts → AiServiceClient.predict (batched)
                          → aggregate 0–10 risk + flag ≥7.0 sub-segments
        4. Fastest = min ETA · Safest = min risk · recommend per preference (balanced ≤35% slower)
   ◀── SafeRouteResponse { routes:[Fastest, Safest] }
```

**`/risk/heatmap` (precomputed, offline-serve):**
```
Android/dashboard ─GET /risk/heatmap?bbox&time─▶ RiskController.heatmap
   └▶ RiskService.heatmap → PrecomputedRiskRepository.findViewportCells
        └─ JPA findInBbox (join road_segment) / findAllWithH3 ──▶ precomputed_risk
        └─ collapseByH3 (peak risk per cell) + parse factors
   ◀── HeatmapResponse { cells[], generatedAt, ttlSeconds:900 }
```

**Hazard lifecycle:** `POST /hazards` (dedupe on `(clientId, reportedAt, type)`) → stored
`active` → surfaced by `GET /hazards` (bbox) and `GET /dashboard/hazards` (triage) → confirmed
by `POST /hazards/{id}/vote` → also bumps nearby `/risk/score` results via the merge step.

---

## Public API surface (`/api/v1`)

Consistent with [`04-api-spec.md`](../../.claude/docs/04-api-spec.md) and
[`openapi.yaml`](openapi.yaml) (paths `/risk/score`, `/risk/heatmap`, `/route/safe`,
`/hazards`, `/hazards/{id}/vote`, `/dashboard/summary`, `/dashboard/heatmap`,
`/dashboard/hazards`, `/model/info`). Auth: **none** for the hackathon.

| Controller | Method | Path | Purpose |
|-----------|--------|------|---------|
| `RiskController` | POST | `/risk/score` | Score points/segments (ai-service + hazard merge) |
| `RiskController` | GET | `/risk/heatmap?bbox&time` | Risk grid for a viewport (precomputed tiles) |
| `RouteController` | POST | `/route/safe` | Fastest + recommended Safest routes, per-route risk |
| `HazardController` | POST | `/hazards` | Submit a hazard report → `201` |
| `HazardController` | GET | `/hazards?bbox&since` | Active hazards in a viewport |
| `HazardController` | POST | `/hazards/{id}/vote` | Upvote/confirm a hazard |
| `DashboardController` | GET | `/dashboard/summary?region&from&to` | Headline stats + black spots + trend |
| `DashboardController` | GET | `/dashboard/heatmap?region` | Wide-area heatmap |
| `DashboardController` | GET | `/dashboard/hazards?status` | Hazard triage queue |
| `ModelController` | GET | `/model/info` | Model version + validation metrics (proxies ai-service) |

Plus operational: `GET /actuator/health`, `GET /actuator/info` (`application.yml`;
Docker healthcheck hits `/actuator/health`).

---

## Config, data and contract

### Configuration (env-driven, sane defaults — nothing secret committed)

All config is bound from `application.yml` into typed `@ConfigurationProperties` records
(`@ConfigurationPropertiesScan` on the app class). Every value reads an env var with a
localhost/dev default; docker compose injects the in-cluster values.

| Env var | Property (`safepath.*` / spring) | Default | Purpose |
|---------|-----------------------------------|---------|---------|
| `AI_SERVICE_URL` | `ai-service.url` | `http://localhost:8000` | Python ai-service base URL |
| `AI_SERVICE_CONNECT/READ_TIMEOUT_MS` | `ai-service.*-timeout-ms` | 1000 / 2000 | Short timeouts → graceful fallback |
| `GOOGLE_MAPS_SERVER_API_KEY` | `google-directions.api-key` | *(blank)* | Directions key; blank → fallback routes |
| `GOOGLE_DIRECTIONS_BASE_URL` / `*_TIMEOUT_MS` | `google-directions.*` | Google endpoint / 1500 / 3000 | Directions API |
| `OPENWEATHER_API_KEY` | `weather.api-key` | *(blank)* | Weather enrichment; blank → synthetic default |
| `OPENWEATHER_BASE_URL` / `*_TIMEOUT_MS` | `weather.*` | OpenWeather endpoint / 1000 / 1500 | Weather API |
| `OPENWEATHER_CACHE_TTL_SECONDS` / `_PRECISION` | `weather.cache-*` | 900 / 2 | Per-cell cache (≈1.1 km, 15 min) |
| `SPRING_DATASOURCE_URL/USERNAME/PASSWORD` | `spring.datasource.*` | localhost `safepath`/`safepath` | Postgres connection |
| `SEED_DIR` | `safepath.seed.dir` | `/seed` | Committed seed CSV mount |
| `SERVER_PORT` | `server.port` | `8080` | HTTP port |

Config beans: `config/AiServiceProperties.java`, `config/GoogleDirectionsProperties.java`,
`config/WeatherProperties.java`, plus `config/CorsConfig.java` and `config/DataSeeder.java`.
JPA `ddl-auto: update`, `open-in-view: false` (controllers return DTOs, never entities),
Hibernate JDBC time zone UTC.

### Data model (PostgreSQL + PostGIS) — authoritative schema `db/init.sql`

| Table | Entity | Role | Key columns |
|-------|--------|------|-------------|
| `black_spot` | `domain/entity/BlackSpotEntity` | Curated accident hotspots (danger anchors) | `id` PK, `danger_weight` (0–1), `accident_count`, `fatal/grievous/minor`, `corridor`, `lat/lng` |
| `road_segment` | `RoadSegmentEntity` | Scored units (synthetic now, OSM in Phase 7) | `id` PK, `road_type`, `lanes`, `speed_limit`, `junction`, `blackspot_weight`, `lat/lng` |
| `precomputed_risk` | `PrecomputedRiskEntity` (+ `PrecomputedRiskId`) | Base risk per **segment × time-bucket** (heatmap source) | PK `(segment_id, time_bucket)`, `risk_score`, `risk_level`, `factors` (`;`-joined codes), `h3` |
| `hazard` | `HazardEntity` | Dynamic community reports (durable runtime data) | `id` UUID PK, `type`, `status`, `votes`, `lat/lng`, `reported_at`, `client_id` (dedupe) |
| `accident` | `AccidentEntity` | Raw geotagged accidents — empty until Phase 7 | `id`, `black_spot_id`/`segment_id` FKs, `severity`, `occurred_at`, `lat/lng` |

Every table has DB-managed `created_at`/`updated_at` (default + `set_updated_at` trigger),
marked read-only on the entities. **Spatial note:** the PostGIS extension is enabled in
`db/init.sql`, but the current viewport/bbox queries are plain `lat`/`lng` range filters in
JPQL (`HazardJpaRepository.findInBbox`, `PrecomputedRiskJpaRepository.findInBbox`) and
proximity is computed in Java (`GeoUtils.haversineMeters`) — no GEOMETRY columns yet; the
data-access interfaces are the seam for a true PostGIS query later. Indexes:
`hazard(status)`, `hazard(client_id, reported_at, type)` (dedupe), `precomputed_risk(time_bucket)`,
`road_segment(corridor)`, `accident(occurred_at)`.

The **repository seam** deliberately splits the domain-facing contract (`HazardRepository`,
`PrecomputedRiskRepository`, `RoadSegmentRepository`, returning public DTOs) from the
`@Primary` Spring Data-backed adapters (`Jpa*Repository`) and the raw Spring Data interfaces
(`repository/jpa/*JpaRepository`), so services depend only on the interface and the datastore
can evolve underneath.

### Shared enums (single source of truth — must stay identical across services)

Serialized as lowercase JSON; these mirror the contract's "Shared enums" block and must match
the Python ai-service and the TypeScript/Kotlin clients:

- **`RiskLevel`** (`domain/RiskLevel.java`): `low | medium | high`.
- **`FactorCode`** (`domain/FactorCode.java`): the 11 codes `poor_lighting,
  heavy_truck_traffic, sharp_curve, junction, high_speed_zone, rain, low_visibility,
  high_traffic, accident_blackspot, narrow_road, active_hazard`. Unknown codes from the model
  are dropped, keeping Gemma prompts stable.
- **`HazardType`** (`domain/HazardType.java`): `waterlogging | pothole | accident |
  construction | poor_visibility | other`.
- **Weather vocabulary** (not a public enum but a shared contract): the strings
  `clear | cloudy | rain | fog | storm` in `OpenWeatherClient` **must match**
  `ai-service/training/features.py` `WEATHER` exactly.

### Contract & docs this service mirrors

- [`04-api-spec.md`](../../.claude/docs/04-api-spec.md) — the frozen public `/api/v1`
  contract (request/response shapes + shared enums); DTOs mirror it field-for-field.
- [`openapi.yaml`](openapi.yaml) — generated OpenAPI 3.0.3 of the same contract (kept in
  sync; used to mock in Postman for the app tracks).
- [`07-risk-engine.md`](../../.claude/docs/07-risk-engine.md) — the internal ai-service
  `/predict` and `/model/info` contracts the `client/` wire DTOs target.
- [`08-detailed-design.md`](../../.claude/docs/08-detailed-design.md) — the cross-service
  data-storage / DB design log the entities and `db/init.sql` track.

> **Keep in sync:** any change to an endpoint, a field, or a shared enum must update this
> file, the contract docs, `openapi.yaml`, the DTOs/enums, the Postman collections, and the
> Android/dashboard clients together (see the `update-api-contract` checklist).

---

## Build & run

- **Docker (recommended):** part of `docker compose up` — this service builds from the
  multi-stage `Dockerfile` and runs with `depends_on: [postgres (healthy), ai-service
  (healthy)]`, the seed CSVs mounted at `/seed`, and env pointing at the in-cluster
  `postgres` and `ai-service`.
- **Maven:** `mvn spring-boot:run` (needs JDK 21 + a reachable Postgres and, for live
  scores, the ai-service — otherwise it degrades gracefully).
- **Verify:** `curl :8080/actuator/health` → `{"status":"UP"}`; `curl :8080/api/v1/dashboard/summary`.
