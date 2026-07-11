"""Pydantic v2 models + shared vocabularies for the SafePath AI risk service.

Shapes here are the source of truth described in `.claude/docs/07-risk-engine.md`.
The enums (`RiskLevel`, `FactorCode`) are *shared vocabularies* — they must match
the Spring / Android / React sides exactly (see engineering-principles.md).
"""

from __future__ import annotations

from enum import Enum

from pydantic import BaseModel, Field


# --------------------------------------------------------------------------- #
# Shared vocabularies (enums)
# --------------------------------------------------------------------------- #
class RiskLevel(str, Enum):
    """Bucketed risk band derived from the 0–10 risk score."""

    LOW = "low"
    MEDIUM = "medium"
    HIGH = "high"


class FactorCode(str, Enum):
    """Fixed factor vocabulary used for SHAP attributions and Gemma prompts.

    Keeping this closed lets explanations stay stable across every consumer.
    """

    POOR_LIGHTING = "poor_lighting"
    HEAVY_TRUCK_TRAFFIC = "heavy_truck_traffic"
    SHARP_CURVE = "sharp_curve"
    JUNCTION = "junction"
    HIGH_SPEED_ZONE = "high_speed_zone"
    RAIN = "rain"
    LOW_VISIBILITY = "low_visibility"
    HIGH_TRAFFIC = "high_traffic"
    ACCIDENT_BLACKSPOT = "accident_blackspot"
    NARROW_ROAD = "narrow_road"
    ACTIVE_HAZARD = "active_hazard"


# Human-readable labels for each factor code (used to build factorDetail).
FACTOR_LABELS: dict[FactorCode, str] = {
    FactorCode.POOR_LIGHTING: "Poor lighting",
    FactorCode.HEAVY_TRUCK_TRAFFIC: "Heavy truck traffic",
    FactorCode.SHARP_CURVE: "Sharp curve",
    FactorCode.JUNCTION: "Junction",
    FactorCode.HIGH_SPEED_ZONE: "High-speed zone",
    FactorCode.RAIN: "Rain",
    FactorCode.LOW_VISIBILITY: "Low visibility",
    FactorCode.HIGH_TRAFFIC: "High traffic",
    FactorCode.ACCIDENT_BLACKSPOT: "Accident black spot",
    FactorCode.NARROW_ROAD: "Narrow road",
    FactorCode.ACTIVE_HAZARD: "Active hazard",
}


# --------------------------------------------------------------------------- #
# /predict — request / response models
# --------------------------------------------------------------------------- #
class Point(BaseModel):
    """A single point/segment to score."""

    id: str = Field(..., description="Caller-supplied segment/point id, e.g. 'seg_123'.")
    lat: float = Field(..., description="Latitude in decimal degrees.")
    lng: float = Field(..., description="Longitude in decimal degrees.")


class Context(BaseModel):
    """Live context applied to every point in a predict request."""

    timestamp: str = Field(
        ..., description="ISO-8601 timestamp with offset, e.g. '2026-07-01T21:30:00+05:30'."
    )
    weather: str | None = Field(
        default=None, description="Optional weather label, e.g. 'rain', 'clear'."
    )
    trafficDensity: str | None = Field(
        default=None, description="Optional traffic density label, e.g. 'high', 'medium', 'low'."
    )


class PredictRequest(BaseModel):
    points: list[Point] = Field(..., description="One or more points/segments to score.")
    context: Context | None = Field(default=None, description="Optional live context.")


class FactorDetail(BaseModel):
    """A single weighted factor contributing to the score (SHAP-derived in Phase 1)."""

    code: FactorCode = Field(..., description="Factor code from the fixed vocabulary.")
    weight: float = Field(..., description="Relative contribution weight (0–1).")
    label: str = Field(..., description="Human-readable label for the factor.")


class PredictResult(BaseModel):
    id: str = Field(..., description="Echoes the input point id.")
    riskScore: float = Field(..., description="Risk score in [0, 10].")
    riskLevel: RiskLevel = Field(..., description="Bucketed risk band.")
    factors: list[FactorCode] = Field(..., description="Top factor codes for this point.")
    factorDetail: list[FactorDetail] = Field(
        ..., description="Weighted breakdown of the top factors."
    )


class PredictResponse(BaseModel):
    results: list[PredictResult]


# --------------------------------------------------------------------------- #
# /predict/heatmap — request / response models
# --------------------------------------------------------------------------- #
class HeatmapRequest(BaseModel):
    bbox: list[float] = Field(
        ...,
        min_length=4,
        max_length=4,
        description="Bounding box [minLng, minLat, maxLng, maxLat].",
    )
    time: str | None = Field(
        default=None, description="Optional ISO-8601 timestamp for the time bucket."
    )


class HeatmapCell(BaseModel):
    h3: str = Field(..., description="H3 cell index string.")
    riskScore: float = Field(..., description="Risk score in [0, 10].")
    riskLevel: RiskLevel = Field(..., description="Bucketed risk band.")
    factors: list[FactorCode] = Field(
        default_factory=list,
        description="Top factor codes for this cell; may be empty.",
    )


class HeatmapResponse(BaseModel):
    cells: list[HeatmapCell]
    ttlSeconds: int = Field(..., description="Suggested client cache TTL in seconds.")


# --------------------------------------------------------------------------- #
# /extract/news — request / response models (internal, Gemini-backed)
# --------------------------------------------------------------------------- #
class NewsExtractRequest(BaseModel):
    text: str = Field(..., description="Raw news-article text describing a Bengaluru road incident.")


class NewsRecord(BaseModel):
    """A single structured accident record extracted from news text.

    Shape matches `.claude/docs/07-risk-engine.md` `POST /extract/news` exactly.
    Severity/time_of_day are normalized to the same buckets used by blackspots.csv.
    """

    area: str = Field(..., description="Human-readable Bengaluru area/landmark, e.g. 'Marathahalli'.")
    lat: float = Field(..., description="Latitude in decimal degrees (Bengaluru corridor region).")
    lng: float = Field(..., description="Longitude in decimal degrees (Bengaluru corridor region).")
    time_of_day: str = Field(..., description="One of morning/evening/night/allday.")
    severity: str = Field(..., description="One of fatal/serious/minor.")
    cause: str = Field(..., description="Dominant contributing cause, e.g. 'overspeeding'.")


class NewsExtractResponse(BaseModel):
    records: list[NewsRecord] = Field(default_factory=list)


# --------------------------------------------------------------------------- #
# /model/info — response model
# --------------------------------------------------------------------------- #
class ModelMetrics(BaseModel):
    mae: float
    rmse: float
    # Band-classification accuracy (% of held-out segments put in the correct
    # low/med/high band) and ROC-AUC for "is this High-risk?" — the demo-facing
    # accuracy numbers. Defaulted so an older metrics.json without them still loads.
    band_accuracy: float = 0.0
    roc_auc_high: float = 0.0
    holdout_area: str


class ModelInfo(BaseModel):
    version: str
    trainedAt: str
    features: list[str]
    metrics: ModelMetrics
    factorVocabulary: list[FactorCode]
