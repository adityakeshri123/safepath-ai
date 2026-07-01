# SafePath AI — Detailed Execution Plan

This folder is the **granular, ordered execution plan**. It's the detailed version of the
high-level [`../docs/05-build-order.md`](../docs/05-build-order.md). Each phase file lists
ordered tasks with an owner persona, dependencies, and a definition of done.

> **App framework: native Android (Kotlin + Jetpack Compose)** — decided. Chosen for the
> most reliable on-device Gemma (official MediaPipe LLM Inference) and the strongest
> native-Google story.

## Design standards (important)

We are **not** deploying to production, so we skip prod-hardening (HA, full auth, secrets
management, monitoring, load). But every design must be **scalable, extensible, and
industry-standard**:

- Versioned REST (`/api/v1`), typed DTOs, OpenAPI-described, shared enums.
- Clean layering per service; no cross-layer leakage (no ML in Java, no logic in apps).
- Config via env vars; stateless services; DB as the source of truth.
- Contracts stable enough that new features slot in without breaking consumers.

## The order (master sequence)

| # | Phase | Goal | Milestone |
|---|-------|------|-----------|
| 0 | [Foundation](phase-0-foundation.md) | Repo, scaffold, contract, mock, Docker | `docker compose up` runs; mock returns JSON |
| 1 | [Risk Engine](phase-1-risk-engine.md) | Data → model → ai-service → backend → map overlay | App shows **real** colored risk over Bengaluru |
| 2 | [AI Experience](phase-2-ai-experience.md) | On-device Gemma + voice + proximity alerts | Approach red zone → phone **speaks** the warning |
| 3 | [Routing & Community](phase-3-routing-community.md) | Safer route + hazard reporting | Safer route shown; dropped hazard appears live |
| 4 | [Dashboard](phase-4-dashboard.md) | Police/govt web dashboard | City risk + hazards from authority's view |
| 5 | [Resilience & Polish](phase-5-resilience-polish.md) | Offline fallback + states + seed data | Airplane-mode demo works end-to-end |
| 6 | [Demo & Pitch](phase-6-demo.md) | Rehearse, backup, seed, pitch | Rehearsed 3-min demo + fallback recording |
| 7 | [Real Data Ingestion](phase-7-real-data-ingestion.md) | **(LAST, optional)** swap curated+synthetic for real data (Gemini/OSM/gov) + retrain | Model trained on real Bengaluru data; metrics vs synthetic baseline |

> Phases 0–6 are the hackathon build (demo runs on curated+synthetic data). **Phase 7 is
> the post-demo real-data upgrade** — deliberately last; needs network + API keys.

## How it parallelizes (after Phase 0)

```
Phase 0 (contract + mock + scaffold)  ── unblocks everyone ──┐
                                                             │
Track B (Platform: ai-service + backend)  ─ P1 model/API ─ P3 routing/hazards ─ P4 dashboard API
Track A (App)                             ─ P1 map/overlay ─ P2 Gemma/voice ─ P3 route UI ─ P5 offline
Track C (Web + Glue)                      ─ mock/devops ──────────────────── P4 dashboard UI ─ P6 demo
```

Tracks build against the **mock** from Phase 0 and switch to the live API when ready — no
track blocks another.

## Ownership (2–3 people)

| Track | Owns | Personas |
|-------|------|----------|
| **A · App** | Driver experience | `android-engineer`, `ui-ux-designer` |
| **B · Platform** | AI service + backend + data + model | `ai-ml-engineer`, `backend-engineer`, `system-architect` |
| **C · Web + Glue** | Dashboard, DevOps, demo | `frontend-engineer`, `ui-ux-designer` |

With 2 people: A takes the app; B takes the platform; C's work folds into whoever has room
(dashboard is lower priority than the app for the demo).

## Working conventions

- Branch off `main` per feature; small PRs or trunk-based — team's call (hackathon speed).
- Keep the API contract (`../docs/04-api-spec.md`, `../docs/07-risk-engine.md`) as the
  source of truth; change the contract before the code.
- **When the contract changes**, update all its mirrors together — `openapi.yaml`, backend
  DTOs/controllers, the Postman workspace collections, and the Android/dashboard clients
  (`/update-api-contract` skill; `../docs/engineering-principles.md → Changing the API contract`).
- **Before pushing / raising a PR**, self-review the diff and run whatever tests/build exist
  (`/pre-push-review` skill; `../docs/engineering-principles.md → Before you push / raise a PR`).
- Every phase must end in a demoable milestone.
