---
name: update-api-contract
description: Checklist for changing the SafePath AI API contract so every mirror stays in sync — docs, OpenAPI, backend DTOs/controllers, Postman collections, and the Android/dashboard clients. Use whenever adding, changing, or removing an endpoint, a request/response field, or a shared enum value.
---

# Update the API contract

The contract is the source of truth with several mirrors that MUST change together in ONE
change. A code-only change that skips the docs/OpenAPI/Postman is incomplete.

## Steps
1. **Docs** — update `.claude/docs/04-api-spec.md` (public `/api/v1`) and/or
   `.claude/docs/07-risk-engine.md` (ai-service internal API).
2. **OpenAPI** — update `services/road-intelligence-service/openapi.yaml` to match.
3. **Backend** — update `dto/` records, `controller/` + `service/`, and `domain/` enums.
4. **Postman** — update the collections in the **Postman workspace** (the source of truth;
   not stored in the repo): correct folder-per-controller, request method/URL/headers/body/
   example, via the Postman app or MCP.
5. **Consumers** — update the dashboard `apps/dashboard/src/api/client.ts` + `types.ts`, and
   the Android typed API client (Phase 1+).
6. **Shared enums** — riskLevel (low|medium|high), factor codes, hazard type: keep IDENTICAL
   across docs, OpenAPI, Java `domain/`, Python `app/schemas.py`, and TS `types.ts`.

## Verify
- JSON field names are camelCase everywhere; enum values are lowercase.
- The Postman request body matches the OpenAPI request schema.
- No consumer references a removed/renamed field.

See `engineering-principles.md → Changing the API contract`.
