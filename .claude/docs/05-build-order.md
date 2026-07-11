# 05 · Build Order

Full product, built in dependency order. Phases are sequenced so the **API contract and
mock come first** — that lets the Android, dashboard, and backend tracks run in parallel
without waiting on each other. Within each phase, work is split across the 2–3 people.

## Ownership (2–3 people)

| Track | Owns | Sub-projects |
|-------|------|--------------|
| **A · App** | Driver experience | `apps/android` |
| **B · Platform** | Backend + data + model | `services/road-intelligence-service`, `services/ai-service` |
| **C · Web + Glue** | Dashboard, demo, integration, DevOps | `apps/dashboard`, docker, demo |

With 2 people: A takes the app; B takes platform + data + model; C's work is split
between them (dashboard is lower priority than the app for the demo).

## Phase 0 — Foundation (unblocks everyone) 🔒 do first

- [ ] Init Git monorepo with the layout from `CLAUDE.md`.
- [ ] Scaffold each sub-project (empty but runnable): Android project, Spring Boot app,
      React app, Python `ai-service` (FastAPI) with `requirements.txt`.
- [ ] **Freeze the API contract** (`04-api-spec.md`) → generate OpenAPI.
- [ ] **Stand up an API mock** (Postman mock server or a stub controller returning
      canned JSON) so App + Dashboard can build immediately.
- [ ] Define the shared **factor / risk-level / hazard enums** in one place.
- [ ] `docker-compose.yml` with Postgres+PostGIS.

## Phase 1 — Core vertical slice (the spine)

Goal: a real risk score flows from data → model → API → map.

- [ ] **B/Data**: ingest one city's black-spot data + OSM segments; `synth.py` to fill.
- [ ] **B/Model**: `train.py` → XGBoost + SHAP; export model + `feature_schema.json`.
- [ ] **B/AI**: `ai-service` (FastAPI) loads the model, serves `POST /predict` (score +
      SHAP factors) and `POST /predict/heatmap`; `precompute.py` builds the tiles. (`07-risk-engine.md`)
- [ ] **B/Backend**: Spring `POST /risk/score` + `GET /risk/heatmap` call the AI service /
      read precomputed tiles and shape the public API response.
- [ ] **A/App**: Android app with **Google Maps SDK** showing the map (feature 1).
- [ ] **A/App**: draw the **risk heatmap overlay** (feature 2) from `/risk/heatmap`.

✅ Milestone: open the app → map shows real colored risk zones.

## Phase 2 — The AI experience (the "wow")

- [ ] **A/App**: integrate **Gemma 4 E2B on-device** (feature 4) via MediaPipe LLM Inference.
- [ ] **A/App**: "⚠ High-risk ahead — Why?" tap → Gemma explains from API factors.
- [ ] **A/App**: **voice alerts** (feature 5) — TTS reads warnings; STT for "Ask AI".
- [ ] **A/App**: proximity trigger — warn as the driver *approaches* a high-risk segment.

✅ Milestone: drive toward a red zone → phone speaks a Gemma-generated warning.

## Phase 3 — Routing & community

- [ ] **B/Backend**: `POST /route/safe` (feature 8) — Directions `alternatives=true`,
      score each route by cumulative segment risk, flag the safest.
- [ ] **A/App**: "Fastest vs Safest" route picker with risk shown per route.
- [ ] **B/Backend**: hazard CRUD (`/hazards`) (feature 7) + feed active hazards into scoring.
- [ ] **A/App**: report-a-hazard button + show community hazards on the map.

✅ Milestone: request a route → see safer alternative; drop a hazard → it appears live.

## Phase 4 — Authority dashboard

- [ ] **C/Web**: React dashboard (feature 9) — city heatmap, top black spots, trend chart,
      hazard triage queue — all from `/dashboard/*`.

✅ Milestone: dashboard shows the same city's risk from the authority's point of view.

## Phase 5 — Resilience & polish

- [ ] **A/App**: **offline fallback** (feature 6) — cache risk tiles + routes in Room;
      queue offline hazard reports for sync; Gemma already works offline.
- [ ] Loading/empty/error states; sensible demo defaults; seed a clean demo dataset.
- [ ] Wire real weather/traffic context into `/risk/score` (or keep mocked if risky).

## Phase 6 — Demo & pitch

- [ ] Follow `06-demo-and-pitch.md`: scripted flow, fallback recording, pitch narrative.

---

## Dependency graph (what blocks what)

```
Phase 0 (contract + scaffold + mock)
   ├──> App track  (Maps → overlay → Gemma → voice → routes → offline)
   ├──> Backend    (model → /risk/score → /heatmap → /route → /hazards → /dashboard)
   └──> Dashboard  (builds on mock, then real /dashboard endpoints)

Model (B) ─────> /risk/score real data ─────> overlay shows *real* risk
```

App and Dashboard never block on Backend being *real* — they build against the **mock**
from Phase 0 and switch to the live API when it's ready.

## Guiding rules

- **Contract first.** No track waits on another; everyone codes to `04-api-spec.md`.
- **Precompute risk offline**, adjust cheaply online — keeps the API demo-fast.
- **Real data for one city**, synthetic to fill — never let data-hunting block a phase.
- **Gemma explains, XGBoost predicts** — don't blur the two.
- Every phase ends in a **demoable milestone**, so we always have something to show.
