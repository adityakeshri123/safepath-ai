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


class HeatmapResponse(BaseModel):
    cells: list[HeatmapCell]
    ttlSeconds: int = Field(..., description="Suggested client cache TTL in seconds.")


# --------------------------------------------------------------------------- #
# /model/info — response model
# --------------------------------------------------------------------------- #
class ModelMetrics(BaseModel):
    mae: float
    rmse: float
    holdout_area: str


class ModelInfo(BaseModel):
    version: str
    trainedAt: str
    features: list[str]
    metrics: ModelMetrics
    factorVocabulary: list[FactorCode]
