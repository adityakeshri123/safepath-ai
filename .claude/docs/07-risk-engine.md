# 07 · Risk Core Engine

The heart of SafePath AI: how we **collect data**, **train** the risk model, and
**expose it as an API** from the Python `ai-service`. Read alongside
[`03-data-and-model.md`](03-data-and-model.md) (data & model details).

## Principles

- **All ML is Python.** The engine lives entirely in `services/ai-service`.
- **Spring calls the AI service; apps never do.** (See `02-architecture.md`.)
- **Pre-trained + shipped.** We train **once** on a curated Bengaluru dataset and ship
  the model artifact. The nightly auto-refresh pipeline is **slideware**, not built.
- **Everything Dockerized.** `ai-service` has its own Dockerfile and is in `docker compose`.

## Data collection — one-shot, for the demo corridors

Target areas: HSR, Koramangala, Marathahalli, Bellandur, Electronic City + the ORR /
Silk Board / Sarjapur corridor (see `03-data-and-model.md`).

Three inputs, collected once and committed under `ai-service/data/`:

### 1. Accidents / black spots (the signal)
- **Curated CSV** — the reliable core. Compile real black spots from Bengaluru Traffic
  Police lists, MoRTH national black-spot list, data.gov.in, and news reports. Columns:
  `lat, lng, area, accident_count, severity, cause, time_of_day, source`.
- **AI-assisted news extraction (optional, high-value demo).** A `POST /extract/news`
  endpoint feeds a news article's text to **Gemini** and returns structured accident
  records. This makes the "we collect from news" story *real and demoable* without a
  full scraper. Fallback if it's flaky: pure manual curation.
- **Police-station live feed = slideware.** Show the diagram; say "in production this
  ingests directly from police/iRAD."

### 2. Road network (units + static features)
- **OSMnx / Overpass API** over each corridor's bounding box → road segments with
  `road_type, lanes, speed_limit, oneway, junction`. This defines the segments we score.

### 3. Context (dynamic features)
- Time-of-day buckets, day-of-week (derived).
- Weather / rainfall / visibility — synthetic or OpenWeather (optional).
- Traffic density — static prior per road-type × time, or Google Roads (optional).

## Pipeline (`ai-service/training/`)

```
collect.py       # build accidents.csv (curate + optional Gemini news extraction)
osm.py           # fetch OSM segments for the corridor bounding boxes → segments.parquet
features.py      # snap accidents→segments, engineer static+dynamic features
label.py         # derive 0–10 risk target (freq × severity × context)
synth.py         # generate labeled synthetic segments to fill sparse areas
train.py         # train XGBoost, SHAP, geo-holdout eval → models/risk-xgb.ubj + feature_schema.json
precompute.py    # score every segment × time-bucket → models/precomputed_risk.parquet (+ optional DB write)
```

Artifacts (committed / baked into the image):
- `models/risk-xgb.ubj` — the trained model.
- `models/feature_schema.json` — feature order/encoders (serving must match training).
- `models/precomputed_risk.parquet` — segment × time-bucket base scores (fast heatmap).
- `models/metrics.json` — MAE/RMSE + holdout results (shown in the pitch).

## AI service API (`ai-service/app/`) — internal, called by Spring

Base URL (in-cluster): `http://ai-service:8000`. FastAPI + Uvicorn. **Not public.**

### `GET /health` → `{ "status": "ok" }`

### `GET /model/info`
Transparency for the demo.
```json
{
  "version": "2026.07.01",
  "trainedAt": "2026-07-01T10:00:00Z",
  "features": ["road_type", "lanes", "speed_limit", "accident_count", "time_bucket", "..."],
  "metrics": { "mae": 0.7, "rmse": 1.1, "band_accuracy": 0.94, "roc_auc_high": 0.97, "holdout_area": "electronic_city" },
  "factorVocabulary": ["poor_lighting", "heavy_truck_traffic", "..."]
}
```

### `POST /predict`
Score one or more points/segments with live context. Returns SHAP factors.
```json
// request
{
  "points": [ { "id": "seg_123", "lat": 12.9116, "lng": 77.6412 } ],
  "context": { "timestamp": "2026-07-01T21:30:00+05:30", "weather": "rain", "trafficDensity": "high" }
}
// response
{
  "results": [
    {
      "id": "seg_123",
      "riskScore": 8.7,
      "riskLevel": "high",
      "factors": ["poor_lighting", "heavy_truck_traffic", "rain"],
      "factorDetail": [
        { "code": "poor_lighting", "weight": 0.34, "label": "Poor lighting" },
        { "code": "heavy_truck_traffic", "weight": 0.28, "label": "Heavy truck traffic" }
      ]
    }
  ]
}
```

### `POST /predict/heatmap`
Fast path from `precomputed_risk.parquet` for the map overlay.
```json
// request  { "bbox": [77.60,12.90,77.68,12.96], "time": "2026-07-01T21:30:00+05:30" }
// response { "cells": [ { "h3": "8c...", "riskScore": 7.2, "riskLevel": "high" } ], "ttlSeconds": 900 }
```

### `POST /extract/news` (optional, demo)
```json
// request  { "text": "A speeding truck hit a two-wheeler near Marathahalli bridge at 11pm..." }
// response { "records": [ { "area": "Marathahalli", "lat": 12.956, "lng": 77.701, "time_of_day": "night", "severity": "fatal", "cause": "overspeeding" } ] }
```

## How Spring uses it

Spring's public `POST /api/v1/risk/score` and `GET /api/v1/risk/heatmap`
(see `04-api-spec.md`) are thin wrappers:

```
App → Spring /api/v1/risk/score → (AiServiceClient) → ai-service /predict → shape response → App
```

Spring adds: auth/rate-limit, merging **active community hazards** into the score,
caching heatmap tiles, and combining risk with Google Directions for `/route/safe`.
Spring owns Postgres (segments, hazards); the AI service owns the model + precompute.

## Docker

`services/ai-service/Dockerfile` (python:3.11-slim, install `requirements.txt`, copy
`app/` + `models/`, run `uvicorn app.main:app --host 0.0.0.0 --port 8000`).

`docker-compose.yml` services: `postgres` (PostGIS), `ai-service` (8000),
`backend` (8080, depends_on ai-service + postgres), `dashboard` (5173). One
`docker compose up` runs the whole stack; Android connects to the backend separately.

## Build order for the engine

1. Define corridor bounding boxes.
2. `collect.py` → `accidents.csv` (curate; optionally wire Gemini extraction).
3. `osm.py` → segments for those boxes.
4. `features.py` + `label.py` + `synth.py` → training table.
5. `train.py` → model + schema + SHAP + geo-holdout metrics.
6. `precompute.py` → precomputed risk tiles.
7. `app/` FastAPI loads artifacts; expose `/health /model/info /predict /predict/heatmap`.
8. Dockerize + add to compose; Spring `AiServiceClient` calls it.

Milestone: `curl ai-service:8000/predict` returns a real risk score + factors for a
Bengaluru point, and the app overlay shows real colored risk.
