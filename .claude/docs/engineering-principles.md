# Engineering Principles (shared by all personas)

Every persona in `.claude/agents/` follows these. When a decision isn't covered here,
defer to `system-architect`.

## Firm rules

1. **All AI/ML is Python**, isolated in `services/ai-service` (FastAPI). Java has zero ML.
2. **All backend/business logic is Spring Boot** (`road-intelligence-service`).
3. **Apps call only Spring.** Spring calls `ai-service`. Never app → ai-service.
4. **Everything runs on Docker** — `docker compose up` must bring up the whole stack.
5. **Contract-first** — `04-api-spec.md` (public) and `07-risk-engine.md` (ai-service) are
   the source of truth. Build against a mock before the live service exists.
6. **XGBoost predicts, Gemma explains.** Never use an LLM as the numeric predictor.

## Cross-cutting decisions

- **Precompute offline, adjust online.** Heavy scoring is precomputed; requests do cheap
  context adjustment. Keeps the demo fast.
- **Shared vocabularies** (risk levels, factor codes, hazard types) live in the API spec
  and must match on every side (Python, Java, Android, React).
- **Demoability beats completeness.** Every phase ends in something you can show. Prefer
  one polished path over many broken ones.
- **Be honest for judges.** Disclose synthetic data; validate with geographic hold-out;
  never claim a capability we faked without saying so in the pitch.
- **Bengaluru demo scope.** Real, recognizable corridors (Silk Board, Marathahalli,
  Bellandur ORR, Electronic City, HSR, Koramangala).

## Definition of done (any layer)

- Runs via Docker / documented run command.
- Matches the API contract (types + enums).
- Has a sensible loading / empty / error state (UI) or error response (services).
- Has seed/demo data so it works in a clean checkout.
- Doesn't leak a lower layer's concern upward (no ML in Java, no business logic in apps).

## Design standards — scalable & extensible, not production-hardened

We are **not** deploying to production, so skip prod-only concerns (HA, autoscaling, full
auth/RBAC, secret managers, monitoring, load testing). But the *design* must still be
scalable, extensible, and industry-standard:

- **Versioned, contract-driven REST** (`/api/v1`), typed DTOs, OpenAPI-described.
- **Stateless services**; DB (Postgres/PostGIS) is the source of truth; config via env vars.
- **Clean layering** and stable contracts so new features slot in without breaking consumers.
- **Shared vocabularies** (enums) defined once and reused everywhere.
- Prefer simple, proven tech over clever infra. Optimize for a fast, credible build — not
  for scale we won't hit during the hackathon.

## Reproducible setup (rule)

Anyone must be able to clone and run on a fresh laptop. Every service and feature MUST:

- **Run via `docker compose up`** — no undocumented manual steps.
- **Declare all config in `.env.example`** with safe defaults; read config from env — never
  hardcode secrets, URLs, or ports.
- **Expose a health check** (`/health` or `/actuator/health`).
- **Document its manual run command** in `SETUP.md` (Sections 5–6).
- Use **service names** for in-cluster URLs (`http://ai-service:8000`), not `localhost`.

If you add or change a service, update `docker-compose.yml`, `.env.example`, and `SETUP.md`
in the same change. `system-architect` enforces this.

## Changing the API contract (rule)

The API contract is the source of truth with several mirrors that MUST move together in the
SAME change. When you add/change/remove an endpoint, request/response field, or enum value:

1. `.claude/docs/04-api-spec.md` (public API) and/or `07-risk-engine.md` (ai-service).
2. `services/road-intelligence-service/openapi.yaml`.
3. Backend `dto/` records, `controller/` + `service/`, `domain/` enums.
4. **Postman workspace collections** (the source of truth) — folder per controller; update
   via the Postman app or MCP (collections are NOT kept in the repo).
5. Consumers: dashboard `src/api/client.ts` + `types.ts`; the Android typed client (Phase 1+).
6. Shared enums (riskLevel, factor codes, hazard type) stay IDENTICAL everywhere
   (Java `domain/`, Python `schemas.py`, TS `types.ts`, OpenAPI, docs).

A change that updates code but not the docs/OpenAPI/Postman is incomplete. Use the
`/update-api-contract` skill; `system-architect` enforces it.

## Before you push / raise a PR (rule)

Minimal quality gate — always, on every branch:

1. **Self-review the diff.** `git diff main...HEAD`. Read every change. Remove debug prints,
   dead/commented code, and stray TODOs. No secrets, keys, or `.env` committed. Each change
   is in the layer it belongs to.
2. **Run what tests exist (minimal setup)** for each area you touched:
   - ai-service: `pytest` if present, else `python -m py_compile app/*.py`.
   - backend: `./mvnw -q test` if tests exist, else `./mvnw -q compile`.
   - dashboard: `npm run build` (typecheck) and `npm test` if present.
   - android: `./gradlew testDebugUnitTest` if tests exist, else `assembleDebug`.
   - infra touched: `docker compose config` (and `docker compose up` if feasible).
   Tests are minimal early on — run what's there; don't block on absent tests, but the build
   MUST succeed. If a toolchain isn't installed, say so in the PR rather than skip silently.
3. **Contract in sync** — if you touched any API, complete the `/update-api-contract` checklist.
4. **Update the plan + design doc** — tick the phase checkboxes, and append a dated entry to
   the Design Log (and refresh the DB diagram / flows) in `08-detailed-design.md`.
5. **Push + PR** — push the `feature/<phase>` branch; open a PR whose description says
   *what changed, why, and how you verified it* (tests/build run + results), linking the phase.

Use the `/pre-push-review` skill to run this gate.
