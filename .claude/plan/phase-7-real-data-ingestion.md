# Phase 7 · Real Data Ingestion (LAST — optional, post-demo)

**Status: not started (deliberately last).** The hackathon demo runs on curated + synthetic
Bengaluru data (Phase 1). This phase replaces/augments it with **real** data and retrains —
a credibility upgrade, done only after the end-to-end demo works. Needs **network + API keys**.

**Goal:** swap the data source under the *same* pipeline (`collect → features → label → train
→ precompute`) so the model learns from real Bengaluru accident/road data.

## Ordered tasks `[ai-ml-engineer]`

1. [ ] **Gemini news extraction** — implement + wire `POST /extract/news`: article text →
       structured `{area, lat, lng, date, severity, cause}`; append to the accident dataset.
       (Needs `GEMINI_API_KEY`.)
2. [ ] **OSM Overpass** (`osm.py`) — fetch the real road network for the corridors
       (road_type, lanes, speed_limit, junctions) → replace synthetic segment attributes.
3. [ ] **Government / open data** — ingest a real geotagged source (MoRTH black-spot list /
       data.gov.in / Bengaluru Traffic Police / iRAD) as ground-truth accident points.
4. [ ] **Weather/traffic** (optional) — OpenWeather + Google Roads for real context features.
5. [ ] **Retrain + compare** — retrain on the real table; report metrics vs the synthetic
       baseline (geo hold-out); update `models/metrics.json`.
6. [ ] **(Slideware→real, optional)** a scheduled refresh job (nightly retrain) if time allows.

## Dependencies
Everything else (Phases 1–6). This is the last, opt-in phase.

## Definition of done
- The model is trained on at least one **real** Bengaluru data source (not only synthetic).
- Metrics reported vs the synthetic baseline; pipeline unchanged except the data source.
- Requires documented API keys in `.env` (`GEMINI_API_KEY`, `GOOGLE_MAPS_*`, weather).

## Note
Only the **data source** changes here — the model, `ai-service` serving, and the backend
wiring built in Phase 1 stay the same.
