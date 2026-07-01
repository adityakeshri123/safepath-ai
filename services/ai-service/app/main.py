"""SafePath AI · Risk Service — FastAPI app (Phase 0 skeleton).

Internal service called by the Spring backend (never by apps directly).
Endpoints and shapes match `.claude/docs/07-risk-engine.md` exactly. In Phase 0
predictions are DETERMINISTIC MOCKS (see app/scoring.py); no real model is loaded.

Run locally:
    uvicorn app.main:app --reload --port 8000
"""

from __future__ import annotations

import os

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from .schemas import (
    FactorCode,
    HeatmapCell,
    HeatmapRequest,
    HeatmapResponse,
    ModelInfo,
    ModelMetrics,
    PredictRequest,
    PredictResponse,
    PredictResult,
    RiskLevel,
)
from .scoring import factors_for, level_for, score_point

# Config from env with safe defaults (never hardcode ports/secrets).
SERVICE_PORT = int(os.getenv("AI_SERVICE_PORT", "8000"))
MODEL_VERSION = os.getenv("MODEL_VERSION", "2026.07.01")

app = FastAPI(
    title="SafePath AI · Risk Service",
    version=MODEL_VERSION,
    description="Internal risk-scoring API (Phase 0 skeleton — canned/mock predictions).",
)

# Permissive CORS for dev only. Phase 1+: tighten to the dashboard/backend origins.
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.get("/health")
def health() -> dict[str, str]:
    """Liveness probe (see reproducible-setup rule)."""
    return {"status": "ok"}


@app.get("/model/info", response_model=ModelInfo)
def model_info() -> ModelInfo:
    """Transparency endpoint for the demo.

    # TODO Phase 1: read version/trainedAt/metrics from models/metrics.json and
    #   the feature list from models/feature_schema.json.
    """
    return ModelInfo(
        version=MODEL_VERSION,
        trainedAt="2026-07-01T10:00:00Z",
        features=[
            "road_type",
            "lanes",
            "speed_limit",
            "oneway",
            "junction",
            "accident_count",
            "severity",
            "time_bucket",
            "day_of_week",
            "weather",
            "traffic_density",
        ],
        metrics=ModelMetrics(mae=0.7, rmse=1.1, holdout_area="electronic_city"),
        factorVocabulary=list(FactorCode),
    )


@app.post("/predict", response_model=PredictResponse)
def predict(req: PredictRequest) -> PredictResponse:
    """Score one or more points with live context.

    Phase 0: deterministic mock scores + plausible factors (app/scoring.py).
    # TODO Phase 1: XGBoost prediction + SHAP-derived factors.
    """
    results: list[PredictResult] = []
    for point in req.points:
        score = score_point(point.lat, point.lng, req.context)
        detail = factors_for(point.lat, point.lng, req.context)
        results.append(
            PredictResult(
                id=point.id,
                riskScore=score,
                riskLevel=level_for(score),
                factors=[d.code for d in detail],
                factorDetail=detail,
            )
        )
    return PredictResponse(results=results)


@app.post("/predict/heatmap", response_model=HeatmapResponse)
def predict_heatmap(req: HeatmapRequest) -> HeatmapResponse:
    """Return a small deterministic risk grid across the bbox.

    Phase 0: ~12 synthesised cells with fake H3 strings.
    # TODO Phase 1: read models/precomputed_risk.parquet and emit real H3 cells.
    """
    min_lng, min_lat, max_lng, max_lat = req.bbox

    cols, rows = 4, 3  # 12 cells
    span_lng = max_lng - min_lng
    span_lat = max_lat - min_lat

    cells: list[HeatmapCell] = []
    for r in range(rows):
        for c in range(cols):
            # Cell centre.
            lng = min_lng + span_lng * (c + 0.5) / cols
            lat = min_lat + span_lat * (r + 0.5) / rows
            score = score_point(lat, lng)
            # Fake but stable H3-looking index for the demo overlay.
            fake_h3 = f"8c{abs(hash((round(lat, 4), round(lng, 4)))) % (16**13):013x}"
            cells.append(
                HeatmapCell(
                    h3=fake_h3,
                    riskScore=score,
                    riskLevel=level_for(score),
                )
            )

    return HeatmapResponse(cells=cells, ttlSeconds=900)
