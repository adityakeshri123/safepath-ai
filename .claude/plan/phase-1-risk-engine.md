# Phase 1 · Risk Engine (the spine)

**Goal:** a real risk score flows data → model → ai-service → backend → map overlay.
This is the core of the product. Detailed engine spec: [`../docs/07-risk-engine.md`](../docs/07-risk-engine.md).

## Ordered tasks

### B · Platform — data & model `[ai-ml-engineer]`
1. [ ] Define corridor bounding boxes (HSR, Koramangala, Marathahalli, Bellandur ORR,
       Electronic City + Silk Board/Sarjapur).
2. [ ] `collect.py` → `accidents.csv` (curate real black spots; optionally wire Gemini
       `POST /extract/news`).
3. [ ] `osm.py` → road segments for the boxes (OSMnx/Overpass) → `segments.parquet`.
4. [ ] `features.py` + `label.py` → training table (static + dynamic features, 0–10 target).
5. [ ] `synth.py` → labeled synthetic segments to fill sparse areas.
6. [ ] `train.py` → XGBoost + SHAP + **geographic hold-out** eval → `models/risk-xgb.ubj`,
       `feature_schema.json`, `metrics.json`.
7. [ ] `precompute.py` → `precomputed_risk.parquet` (segment × time-bucket).

### B · Platform — ai-service `[ai-ml-engineer]`
8. [ ] FastAPI loads artifacts; implement `GET /model/info`, `POST /predict`,
       `POST /predict/heatmap` (shapes in doc 07).
9. [ ] Dockerize; add to compose. Prove with a `curl` returning score + factors.

### B · Platform — backend `[backend-engineer]`
10. [ ] `AiServiceClient` (HTTP) + config for ai-service URL.
11. [ ] Public `POST /api/v1/risk/score` → calls `/predict`, shapes response per contract.
12. [ ] Public `GET /api/v1/risk/heatmap` → reads precomputed tiles / calls `/predict/heatmap`;
        cache tiles.

### A · App — map + overlay `[android-engineer + ui-ux-designer]` — ✅ code-complete (run in Android Studio)
13. [x] App screen with Google Maps embedded (feature 1).
14. [x] Fetch `/risk/heatmap` and draw the 🟢🟡🔴 overlay (feature 2); community hazards as markers.

## Dependencies
Phase 0 (contract + mock + scaffold). App track uses the mock until backend #11–12 land.

## Definition of done
- `curl ai-service/predict` returns a real risk score + SHAP factors for a Bengaluru point.
- `GET /api/v1/risk/heatmap` returns tiles for the demo area.
- App opens → map shows real colored risk zones over the corridors.

## Deliverable / milestone
**Open the app → the map shows real, model-predicted risk over Bengaluru.**
