# Phase 0 · Foundation (do first — unblocks every track)

**Status: ✅ COMPLETE** — verified locally via `docker compose up` (all 4 services healthy)
and end-to-end flow tests (see the Phase 0 PR).

**Goal:** anyone can clone, run `docker compose up`, and build against a stable contract
+ mock. No feature work until this is done.

## Ordered tasks

1. **Repo** `[system-architect]`
   - [x] Private GitHub repo `safepath-ai` (personal account).
   - [x] Branch strategy: `main` + `feature/<phase>` branches (see `/pre-push-review`).
   - [x] Root `README.md`, `.gitignore`, `.env.example`, `SETUP.md`, `Makefile`.

2. **Monorepo scaffold** (minimal but runnable) `[each persona]`
   - [x] `services/ai-service/` — FastAPI, `requirements.txt`, `Dockerfile`, `GET /health`
         + mock `/predict`, `/predict/heatmap`, `/model/info`.
   - [x] `services/road-intelligence-service/` — Spring Boot (Java 21, Maven), layered
         (controller/service/repository/domain/dto/util/exception), `Dockerfile`, actuator health.
   - [x] `apps/dashboard/` — Vite + React + TS, `Dockerfile`.
   - [x] `apps/android/` — native Android project (Kotlin, Jetpack Compose, MVVM).

3. **Freeze the API contract** `[system-architect + backend-engineer]`
   - [x] OpenAPI file (`services/road-intelligence-service/openapi.yaml`).
   - [x] Shared enums once: `riskLevel`, factor codes, `hazard type` (`domain/`).
   - [x] ai-service internal API documented (`docs/07-risk-engine.md`).
   - [x] Postman collections (per service, folder per controller) + env in the **Postman
         workspace** (source of truth; not stored in the repo).

4. **API mock** `[backend-engineer / frontend-engineer]`
   - [x] Stub Spring controllers return contract-accurate canned JSON for `/risk/score`,
         `/risk/heatmap`, `/route/safe`, `/hazards`, `/dashboard/*`. Hazards are stateful
         (in-memory repository): create → vote increments → 404 on unknown id.

5. **Infra** `[system-architect]`
   - [x] `docker-compose.yml`: `postgres` (PostGIS), `ai-service` (8000),
         `backend` (8080, health-gated `depends_on`), `dashboard` (5173).
   - [x] PostGIS init SQL (extensions, tables, spatial indexes, `created_at`/`updated_at`
         + `set_updated_at` trigger on every table).

## Dependencies
None. This is the root.

## Definition of done
- [x] `docker compose up` starts postgres + ai-service + backend + dashboard, health green.
- [x] A teammate on a fresh laptop can follow `SETUP.md` end-to-end. *(commands verified;
      Android app opens separately in Android Studio.)*
- [x] The mock returns valid JSON for every contract endpoint (flow-tested).
- [x] Shared enums exist in one place and are referenced by name in the contract.

## Deliverable / milestone
A running stack + a frozen contract + a working (stateful) mock. **Every other track can
now start in parallel.**
