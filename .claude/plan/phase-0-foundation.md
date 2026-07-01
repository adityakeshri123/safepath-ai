# Phase 0 · Foundation (do first — unblocks every track)

**Goal:** anyone can clone, run `docker compose up`, and build against a stable contract
+ mock. No feature work until this is done.

## Ordered tasks

1. **Repo** `[system-architect]`
   - [x] Private GitHub repo `safepath-ai` (personal account).
   - [ ] Branch strategy: `main` + short-lived feature branches.
   - [ ] Root `README.md`, `.gitignore`, `.env.example`, `SETUP.md`, `Makefile`.

2. **Monorepo scaffold** (minimal but runnable) `[each persona]`
   - [ ] `services/ai-service/` — FastAPI hello-world, `requirements.txt`, `Dockerfile`,
         `app/main.py` with `GET /health`.
   - [ ] `services/road-intelligence-service/` — Spring Boot init (Java 21, Maven),
         `Dockerfile`, health endpoint.
   - [ ] `apps/dashboard/` — Vite + React + TS, `Dockerfile`.
   - [ ] `apps/android/` — native Android project (Kotlin, Jetpack Compose, MVVM).

3. **Freeze the API contract** `[system-architect + backend-engineer]`
   - [ ] Write the OpenAPI file from `docs/04-api-spec.md`.
   - [ ] Define shared enums once: `riskLevel`, factor codes, `hazard type`.
   - [ ] Document ai-service internal API from `docs/07-risk-engine.md`.

4. **API mock** `[backend-engineer / frontend-engineer]`
   - [ ] Stand up a mock (Postman mock server or stub Spring controllers) returning canned
         JSON for `/risk/score`, `/risk/heatmap`, `/route/safe`, `/hazards`, `/dashboard/*`.

5. **Infra** `[system-architect]`
   - [ ] `docker-compose.yml`: `postgres` (PostGIS), `ai-service` (8000),
         `backend` (8080, `depends_on` postgres + ai-service), `dashboard` (5173).
   - [ ] PostGIS init SQL (extensions + empty tables).

## Dependencies
None. This is the root.

## Definition of done
- `docker compose up` starts postgres + ai-service + backend + dashboard with health checks green.
- A teammate on a **fresh laptop** can follow `SETUP.md` end-to-end and reach every health check green.
- The mock returns valid JSON for every contract endpoint.
- Shared enums exist in one place and are referenced by name in the contract.

## Deliverable / milestone
A running (empty) stack + a frozen contract + a working mock. **Every other track can now
start in parallel.**
