# road-intelligence-service

Spring Boot backend for **SafePath AI** — the single public API the Android app and the
React dashboard talk to. It orchestrates the Python `ai-service` (risk scoring), Google
Directions (safe routes) and Postgres/PostGIS (segments, hazards, precomputed tiles).

- **Stack:** Spring Boot 3.3.x · Java 21 · Maven
- **Base path:** `/api/v1`
- **Health:** `GET /actuator/health`
- **Contract:** frozen in [`openapi.yaml`](openapi.yaml) and `.claude/docs/04-api-spec.md`

> **Phase 0 (current):** this service is the **API mock**. Every endpoint returns
> realistic canned JSON matching the contract, so Android and the dashboard can build
> against it before the real backend exists. Later phases wire in `AiServiceClient`,
> Google Directions and the database (see the `// TODO Phase 1/3` markers in the
> services and repositories).

## Run

### Docker (recommended — no local toolchain needed)

```bash
docker build -t safepath/road-intelligence-service .
docker run --rm -p 8080:8080 \
  -e AI_SERVICE_URL=http://host.docker.internal:8000 \
  safepath/road-intelligence-service
```

In the monorepo, this service also runs as part of `docker compose up`
(alongside `postgres`, `ai-service`, and `dashboard`).

### Maven (requires Maven + JDK 21 installed)

```bash
mvn spring-boot:run
# or build the jar and run it
mvn -DskipTests package
java -jar target/road-intelligence-service-0.1.0-SNAPSHOT.jar
```

Verify:

```bash
curl http://localhost:8080/actuator/health          # {"status":"UP"}
curl http://localhost:8080/api/v1/dashboard/summary
```

## Configuration

All config is env-driven (see the repo-root `.env.example`):

| Env var          | Property                 | Default                  | Purpose                          |
|------------------|--------------------------|--------------------------|----------------------------------|
| `AI_SERVICE_URL` | `safepath.ai-service.url`| `http://localhost:8000`  | Downstream Python AI service URL |
| (server port)    | `server.port`            | `8080`                   | HTTP port                        |

CORS allows the dashboard dev server (`http://localhost:5173`) on `/api/**`.

## Endpoints (`/api/v1`)

| Method | Path                        | Purpose                                   |
|--------|-----------------------------|-------------------------------------------|
| POST   | `/risk/score`               | Score points/segments (mock)              |
| GET    | `/risk/heatmap`             | Risk grid for a viewport (`bbox`, `time`) |
| POST   | `/route/safe`               | Fastest + recommended Safest routes       |
| POST   | `/hazards`                  | Submit a hazard report (`201`)            |
| GET    | `/hazards`                  | Active hazards (`bbox`, `since`)          |
| POST   | `/hazards/{id}/vote`        | Upvote/confirm a hazard                   |
| GET    | `/dashboard/summary`        | Headline stats + black spots + trend      |
| GET    | `/dashboard/heatmap`        | Wide-area heatmap                         |
| GET    | `/dashboard/hazards`        | Hazard triage queue (`status`)            |

## Layout

Standard layered packages: `controller` (thin — delegates only) → `service` (all
business logic) → `repository` (the only data-access touchpoint) → `domain` (enums;
entities later), plus `dto` (API records), `client`, `config`, `util` (shared helpers)
and `exception` (global error handling).

```
src/main/java/ai/safepath/roadintelligence/
├── RoadIntelligenceApplication.java
├── controller/  Risk/Route/Hazard/Dashboard controllers (thin — inject a service, delegate)
├── service/     Risk/Route/Hazard/Dashboard services (all canned/business logic)
├── repository/  Hazard/RoadSegment/PrecomputedRisk repositories + in-memory impls
│                (@Repository; TODO Phase 1/3: Spring Data JPA over PostGIS)
├── domain/      RiskLevel, HazardType, FactorCode (shared enums)
├── dto/         API request/response records (mirror the contract)
├── client/      AiServiceClient (RestClient stub — wired in Phase 1)
├── config/      AiServiceProperties, CorsConfig
├── util/        GeoUtils (lenient bbox parsing → Bbox record; used by HazardService)
└── exception/   ApiError + GlobalExceptionHandler (@RestControllerAdvice), NotFoundException
```

The hazard flow is stateful and layered end-to-end:
`HazardController` → `HazardService` → `HazardRepository` (in-memory
`ConcurrentHashMap`). `POST /hazards` creates + stores, `GET /hazards` lists (all or by
bbox), `POST /hazards/{id}/vote` increments the stored vote count.
