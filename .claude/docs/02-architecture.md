# 02 · Architecture

## System overview

```
        ┌──────────────────────────────┐        ┌──────────────────────────────┐
        │   ANDROID DRIVER APP (Kotlin) │        │   REACT DASHBOARD (police/gov)│
        │   Maps SDK · risk overlay     │        │   heatmap · analytics ·       │
        │   Gemma 3 1B (on-device)      │        │   hazard triage               │
        │   voice (TTS/STT) · Room cache│        │                               │
        └───────────────┬───────────────┘        └───────────────┬───────────────┘
                        │  HTTPS  /api/v1/...                     │  /api/v1/...
                        └───────────────────┬─────────────────────┘
                                            ▼
        ┌───────────────────────────────────────────────────────────────────┐
        │        road-intelligence-service  (Spring Boot, Java)               │
        │        orchestration · DB · routing · hazards · dashboard           │
        │                                                                     │
        │  RiskController   RouteScorer         HazardService   DashboardSvc  │
        │      │            (Directions API          │              │         │
        │      │             + risk)                 │              │         │
        └──────┼──────────────────┬──────────────────┼──────────────┼─────────┘
               │ HTTP             │                  │              │
               ▼                  ▼                  ▼              ▼
   ┌───────────────────────┐  ┌──────────────┐  ┌──────────────────────────┐
   │  ai-service (Python)  │  │ Google Maps  │  │  PostgreSQL + PostGIS     │
   │  FastAPI              │  │ Directions/  │  │  segments · accidents ·   │
   │  loads XGBoost model  │  │ Roads API    │  │  hazards · precomputed    │
   │  + SHAP → factors     │  └──────────────┘  │  risk tiles               │
   │  /predict /heatmap    │                    └──────────────────────────┘
   └───────────▲───────────┘
               │ loads artifact
   ┌───────────┴─────────────────────────────────────────────┐
   │  TRAINING PIPELINE  (Python, in ai-service/training)      │
   │  collect(news + govt + OSM) → feature-eng → train XGBoost │
   │  → SHAP → export model + precompute risk tiles            │
   └───────────▲───────────────────────────────────────────────┘
               │
   ┌───────────┴───────────────────────────────────┐
   │  Data sources (see doc 03)                     │
   │  Bengaluru black spots, news, data.gov.in,     │
   │  OSM roads, weather                            │
   └────────────────────────────────────────────────┘
```

## The two-brain principle

| Brain | Component | Input | Output |
|-------|-----------|-------|--------|
| **Predictive** | XGBoost, served by the Python **ai-service** | structured features (accidents, road type, time, weather…) | risk score 0–10 + top SHAP factors |
| **Language** | Gemma 3 1B (on-device, Android) | risk score + factors (from API) | natural-language warning / answer to "why?" |

The AI service returns **structured factors**, not prose. Gemma runs *on the phone* so
explanations and the "Ask AI" feature work offline and privately, and it directly
showcases on-device DeepMind models.

## Service split (firm)

```
Apps  ──►  Spring Boot (backend logic)  ──►  Python ai-service (all ML)
                    │
                    ├──►  PostgreSQL + PostGIS  (state)
                    └──►  Google Maps APIs      (directions, roads)
```

- **All ML is Python**, isolated in `ai-service`. Java carries **zero** ML dependencies.
- **Apps never call `ai-service`** — only Spring does. This keeps auth, rate-limiting,
  and orchestration in one place and the ML service internal.
- See [`07-risk-engine.md`](07-risk-engine.md) for the ai-service API and pipeline.

## How a risk score is produced (data flow)

1. Roads are divided into **segments** (OSM ways) and a **grid** (H3 hexes) for heatmaps.
2. Offline, the training pipeline joins accidents → segments, engineers features, trains
   XGBoost, and **precomputes base risk per segment × time-bucket**.
3. At request time Spring calls `ai-service /predict` (or reads precomputed tiles) and
   adjusts for live context (time, weather, active hazards) → final score + factors.
4. Spring returns the public response; the app renders color + asks Gemma to explain.

> Precompute the heavy part offline; adjust cheaply online. Keeps the API demo-fast.

## Component responsibilities

- **`apps/android`** — driver experience. Maps rendering, overlay, voice, on-device
  Gemma, offline cache. Talks only to Spring.
- **`services/road-intelligence-service`** — the platform. Orchestration, route scoring
  (wraps Google Directions), hazard CRUD, dashboard queries, DB. **Calls ai-service for
  risk scores.** No ML code.
- **`services/ai-service`** — all ML. Data collection + training (offline) and the
  FastAPI inference API (online). Owns the model artifact and SHAP factors.
- **`apps/dashboard`** — authority view. Read-heavy; same Spring API.

## Tech stack

| Layer | Choice | Notes |
|-------|--------|-------|
| Driver app | Kotlin, Jetpack Compose, MVVM | Google Maps SDK for Android |
| On-device AI | Gemma 3 1B via MediaPipe LLM Inference (or llama.cpp) | quantized, offline |
| Voice | Android `TextToSpeech` + `SpeechRecognizer` | hands-free |
| Local storage | Room (SQLite) | offline risk tiles + routes |
| Backend | Spring Boot, Java 21, Maven | REST `/api/v1`; no ML deps |
| AI service | Python 3.11, **FastAPI**, Uvicorn | serves XGBoost + SHAP |
| DB | PostgreSQL + PostGIS | spatial queries for segments/heatmap |
| Model | XGBoost (LightGBM fallback) | trained + served in Python |
| Explainability | SHAP | top-N factors per prediction |
| Data tooling | OSMnx / Overpass, pandas, (optional) Gemini for news extraction | |
| Dashboard | React + Vite + TypeScript + map lib (Google Maps JS / MapLibre) | |
| External APIs | Google Maps SDK, Directions, Roads; OpenWeather; OSM | |
| Infra | Docker Compose (postgres + ai-service + backend + dashboard) | Android runs separately |

## Model serving — a dedicated Python AI service (firm decision)

The trained XGBoost model is served by a **FastAPI app** (`services/ai-service`); the
Spring backend calls it over HTTP. This keeps Java free of ML dependencies and lets the
ML owner work entirely in Python. API + pipeline: [`07-risk-engine.md`](07-risk-engine.md).

*(Rejected: ONNX-in-JVM and XGBoost4J — both drag ML into Java for no hackathon benefit.)*

## Offline fallback strategy

- App caches **risk tiles** for the current city (Room) and the last computed routes.
- Gemma is **already on-device**, so explanations/voice never need network.
- Community hazards submitted offline are **queued and synced** when back online.
