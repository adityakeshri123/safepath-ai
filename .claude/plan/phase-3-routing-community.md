# Phase 3 · Routing & Community

**Goal:** route around danger and let drivers crowdsource live hazards.

> **Status update:** the hazard **backend** (CRUD + merge-into-risk + Postgres persistence)
> already landed in **Phase 1**. Phase 3 remaining = **safer-route** (backend `/route/safe`
> + app route UI) and the **app-side hazard UX** (report button, show hazards on the map).

## Ordered tasks

### B · Platform — safer route `[backend-engineer]`
1. [ ] `POST /api/v1/route/safe`: call Google Directions with `alternatives=true`.
2. [ ] Score each candidate route by aggregating segment risk along its polyline
       (reuse the risk engine); flag the recommended route by `preference`.

### A · App — route UI `[android-engineer + ui-ux-designer]`
3. [ ] "Fastest vs Safest" picker; show ETA, distance, and cumulative risk per route.
4. [ ] Draw the chosen route with risky sub-segments highlighted.

### B · Platform — hazards `[backend-engineer]` — ✅ DONE in Phase 1
5. [x] `POST /hazards`, `GET /hazards?bbox`, `POST /hazards/{id}/vote` (feature 7). *(Phase 1; now Postgres-persisted.)*
6. [x] Merge **active hazards** into `/risk/score` — within 150m: +2.0 score, `active_hazard` factor. *(Phase 1.)*

### A · App — hazard UX `[android-engineer + ui-ux-designer]`
7. [ ] "Report hazard" button (type + optional note); one-tap while safe.
8. [ ] Show community hazards on the map; reflect them in nearby risk.

## Dependencies
Phase 1 (risk engine + backend). Route scoring reuses the model.

## Definition of done
- `/route/safe` returns fastest + safest with per-route risk; safest is flagged.
- A submitted hazard appears for other clients and nudges nearby risk up.

## Deliverable / milestone
**Request a route → see a safer alternative; drop a hazard → it appears live and affects
the map.**
