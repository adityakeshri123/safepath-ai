# Phase 4 · Police / Government Dashboard

**Goal:** the authority's view — city-wide risk + analytics + hazard triage (feature 9).

## Ordered tasks

### B · Platform — dashboard API `[backend-engineer]` — ✅ DONE (Phase 0 mock → Phase 1 Postgres-backed)
1. [x] `GET /dashboard/summary` (high-risk count, active hazards, top black spots, trend). *(reads from Postgres.)*
2. [x] `GET /dashboard/heatmap` + `GET /dashboard/hazards?status=active`. *(reads from Postgres.)*

### C · Web — dashboard UI `[frontend-engineer + ui-ux-designer]`
3. [ ] Typed API client aligned to the contract; build against the mock first.
4. [ ] City **risk heatmap** (Google Maps JS / MapLibre) with the same 🟢🟡🔴 semantics.
5. [ ] **Top black spots** table (name, risk, accident count) — drill into a segment.
6. [ ] **Trend** chart (avg risk over time).
7. [ ] **Hazard triage queue** — list active reports; mark reviewed/resolved.

## Dependencies
Phase 1 (risk + heatmap + Postgres). Hazards are already real (Phase 1), so the triage queue
uses live data. **Phase 4 is now primarily the React UI build-out** — the backend API is done.

## Definition of done
- Dashboard loads the demo city's heatmap, top black spots, a trend line, and hazards.
- Colors/labels match the driver app exactly (consistency).

## Deliverable / milestone
**The same Bengaluru risk, seen from the authority's side — heatmap + analytics + the
hazard we just filed in the app.**
