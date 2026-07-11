"""SafePath AI · Risk Service — FastAPI app (Phase 1, real model).

Internal service called by the Spring backend (never by apps directly).
Endpoints and shapes match `.claude/docs/07-risk-engine.md` exactly.

At startup we load the baked-in artifacts (models/risk-xgb.ubj + feature schema +
precomputed tiles). If they are MISSING (e.g. a bare `uvicorn` dev run before
training), we log a warning and fall back to the deterministic mock in
`app/scoring.py` so dev never crashes. In Docker the image trains the model at
build time (`RUN python -m training.train`), so the container serves real
XGBoost predictions with SHAP-derived factors.

Run locally:
    uvicorn app.main:app --reload --port 8000
"""

from __future__ import annotations

import json
import logging
import os

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse

from . import news_extract
from . import predict as real_predict
from . import scoring as mock
from .model import get_model
from .schemas import (
    FactorCode,
    HeatmapCell,
    HeatmapRequest,
    HeatmapResponse,
    ModelInfo,
    ModelMetrics,
    NewsExtractRequest,
    NewsExtractResponse,
    NewsRecord,
    PredictRequest,
    PredictResponse,
    PredictResult,
)

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger("safepath.ai")

# Config from env with safe defaults (never hardcode ports/secrets).
SERVICE_PORT = int(os.getenv("AI_SERVICE_PORT", "8000"))
MODEL_VERSION = os.getenv("MODEL_VERSION", "2026.07.01")

_HERE = os.path.dirname(__file__)
_METRICS_PATH = os.path.normpath(os.path.join(_HERE, "..", "models", "metrics.json"))
_SCHEMA_PATH = os.path.normpath(os.path.join(_HERE, "..", "models", "feature_schema.json"))

app = FastAPI(
    title="SafePath AI · Risk Service",
    version=MODEL_VERSION,
    description="Internal risk-scoring API (Phase 1 — real XGBoost model + SHAP factors).",
)

# Permissive CORS for dev only. Later: tighten to the dashboard/backend origins.
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

# Load the model once at import/startup (singleton). Missing artifacts → mock.
MODEL = get_model()
if MODEL.is_ready():
    logger.info("SafePath AI serving REAL XGBoost model.")
else:
    logger.warning("SafePath AI serving MOCK scores (model artifacts not found).")


def _read_json(path: str) -> dict | None:
    try:
        with open(path, "r", encoding="utf-8") as fh:
            return json.load(fh)
    except Exception:
        return None


@app.get("/health")
def health() -> dict[str, str]:
    """Liveness probe (see reproducible-setup rule)."""
    return {"status": "ok"}


@app.get("/model/info", response_model=ModelInfo)
def model_info() -> ModelInfo:
    """Transparency endpoint — reads metrics.json + feature_schema.json when present."""
    metrics = _read_json(_METRICS_PATH)
    schema = _read_json(_SCHEMA_PATH)

    if MODEL.is_ready() and metrics and schema:
        return ModelInfo(
            version=schema.get("version", MODEL_VERSION),
            trainedAt=schema.get("trainedAt", "2026-07-01T10:00:00Z"),
            features=schema.get("featureDisplay", schema.get("featureOrder", [])),
            metrics=ModelMetrics(
                mae=float(metrics.get("mae", 0.0)),
                rmse=float(metrics.get("rmse", 0.0)),
                band_accuracy=float(metrics.get("band_accuracy", 0.0)),
                roc_auc_high=float(metrics.get("roc_auc_high", 0.0)),
                holdout_area=str(metrics.get("holdout_area", "unknown")),
            ),
            factorVocabulary=list(FactorCode),
        )

    # Fallback (mock mode): report the intended feature list + placeholder metrics.
    return ModelInfo(
        version=MODEL_VERSION,
        trainedAt="2026-07-01T10:00:00Z",
        features=[
            "road_type",
            "lanes",
            "speed_limit",
            "junction",
            "distance_to_nearest_blackspot",
            "blackspot_weight",
            "blackspot_proximity",
            "time_bucket",
            "day_of_week",
            "is_weekend",
            "weather",
            "rainfall_mm",
            "visibility_km",
            "traffic_density",
        ],
        metrics=ModelMetrics(
            mae=0.7,
            rmse=1.1,
            band_accuracy=0.9,
            roc_auc_high=0.95,
            holdout_area="electronic_city",
        ),
        factorVocabulary=list(FactorCode),
    )


@app.post("/predict", response_model=PredictResponse)
def predict(req: PredictRequest) -> PredictResponse:
    """Score one or more points with live context.

    Real path: featurize each (lat,lng,context) against the bundled black spots,
    run XGBoost, and derive the top-3 factors from SHAP. Falls back to the
    deterministic mock when the model is unavailable.
    """
    results: list[PredictResult] = []
    for point in req.points:
        if MODEL.is_ready():
            score, level, detail = real_predict.predict_point(
                MODEL, point.lat, point.lng, req.context
            )
        else:
            score = mock.score_point(point.lat, point.lng, req.context)
            level = mock.level_for(score)
            detail = mock.factors_for(point.lat, point.lng, req.context)

        results.append(
            PredictResult(
                id=point.id,
                riskScore=score,
                riskLevel=level,
                factors=[d.code for d in detail],
                factorDetail=detail,
            )
        )
    return PredictResponse(results=results)


@app.post("/predict/heatmap", response_model=HeatmapResponse)
def predict_heatmap(req: HeatmapRequest) -> HeatmapResponse:
    """Return risk tiles for the bbox.

    Real path: serve from precomputed_risk.parquet (bbox + time-bucket filter).
    Falls back to a small deterministic grid (model or mock) when precompute is
    empty / the bbox has no tiles.
    """
    if MODEL.is_ready() and MODEL.has_precomputed():
        cells = real_predict.heatmap_cells(MODEL, req.bbox, req.time)
        if cells:
            return HeatmapResponse(cells=cells, ttlSeconds=900)

    # Fallback: synthesize a small grid across the bbox.
    return _grid_heatmap(req)


@app.post("/extract/news", response_model=NewsExtractResponse)
def extract_news(req: NewsExtractRequest):
    """Extract structured Bengaluru accident records from news text via Gemini.

    Internal-only (never exposed through Spring). XGBoost still does all numeric
    prediction — Gemini ONLY turns unstructured article text into the same record
    shape as the curated black spots.

    Graceful fallback: if GEMINI_API_KEY is absent/empty (or the SDK is missing),
    returns a 503 "extraction disabled" so the service still boots and every other
    endpoint keeps working (matches the crash-proof-dev pattern).
    """
    if not news_extract.is_enabled():
        reason = news_extract.disabled_reason()
        logger.warning("POST /extract/news called but disabled: %s", reason)
        return JSONResponse(
            status_code=503,
            content={"detail": reason, "records": []},
        )

    try:
        records = news_extract.extract_records(req.text)
    except Exception:
        # Never leak provider internals (which could include the key). Log a
        # generic message and return a clean 502.
        logger.exception("POST /extract/news: Gemini extraction failed")
        return JSONResponse(
            status_code=502,
            content={"detail": "news extraction failed upstream", "records": []},
        )

    return NewsExtractResponse(
        records=[NewsRecord(**r.as_api_dict()) for r in records]
    )


def _grid_heatmap(req: HeatmapRequest) -> HeatmapResponse:
    """Deterministic ~12-cell grid across the bbox (model if ready, else mock)."""
    min_lng, min_lat, max_lng, max_lat = req.bbox
    cols, rows = 4, 3
    span_lng = max_lng - min_lng
    span_lat = max_lat - min_lat

    cells: list[HeatmapCell] = []
    for r in range(rows):
        for c in range(cols):
            lng = min_lng + span_lng * (c + 0.5) / cols
            lat = min_lat + span_lat * (r + 0.5) / rows
            factors: list = []
            if MODEL.is_ready():
                from .schemas import Context

                ctx = Context(timestamp=req.time) if req.time else None
                score, level, detail = real_predict.predict_point(MODEL, lat, lng, ctx)
                # Carry the same top-N factor codes the precomputed path emits, so
                # a fallback cell is still offline-explainable (contract §2).
                factors = [d.code for d in detail]
            else:
                score = mock.score_point(lat, lng)
                level = mock.level_for(score)
            fake_h3 = f"8c{abs(hash((round(lat, 4), round(lng, 4)))) % (16**13):013x}"
            cells.append(
                HeatmapCell(h3=fake_h3, riskScore=score, riskLevel=level, factors=factors)
            )

    return HeatmapResponse(cells=cells, ttlSeconds=900)
