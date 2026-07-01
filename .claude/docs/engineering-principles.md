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
