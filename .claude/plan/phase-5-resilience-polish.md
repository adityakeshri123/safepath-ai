# Phase 5 · Resilience & Polish

**Goal:** offline fallback (feature 6) + the polish that makes the demo feel real.

## Ordered tasks

### A · App — offline `[android-engineer]`
1. [x] Cache risk tiles for the current city in Room; serve from cache when offline (honor
       `ttlSeconds`).
2. [x] Cache the last computed routes.
3. [x] Queue offline hazard reports (with `clientId`) and sync when back online.
4. [x] Confirm Gemma explanations/voice work fully offline (already on-device).

### All — polish `[all personas]`
5. [x] Loading / empty / error states everywhere (app + dashboard).
6. [x] Seed a clean, deterministic **demo dataset** so a fresh checkout demos well.
7. [ ] (Optional) wire real weather/traffic context into `/risk/score`; keep mockable if risky.
       *Deliberately skipped — real weather/traffic needs API keys (Phase 7); the contract's
       optional `context.weather`/`trafficDensity` fields already flow through when supplied.*
8. [x] Sensible defaults, sane copy, consistent icons/colors across surfaces.

## Dependencies
Phases 1–4 (there must be something to cache and polish).

## Definition of done
- Toggle airplane mode → map, risk, routes, and Gemma all still work from cache.
- A hazard reported offline syncs and appears once back online.
- Fresh clone + seed → the whole demo runs without hunting for data.

## Deliverable / milestone
**Airplane-mode demo works end-to-end**, and the app/dashboard feel finished, not
hackathon-rough.
