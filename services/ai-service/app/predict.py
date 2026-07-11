"""SafePath AI — real prediction orchestration (model + SHAP → API shapes).

Bridges the loaded XGBoost model (`app.model`) to the doc-07 response shapes:
  - `predict_point`  → PredictResult (riskScore/riskLevel/factors/factorDetail)
  - `heatmap_cells`  → HeatmapCell list served from precomputed tiles (bbox filter)

Top-3 factors are the model features with the largest |SHAP| contribution for
this point, mapped onto the fixed FactorCode vocabulary; weights are normalized
|SHAP| over the chosen factors. This keeps explanations stable for Gemma.
"""

from __future__ import annotations

from typing import TYPE_CHECKING

from .model import RiskModel
from .schemas import (
    FACTOR_LABELS,
    Context,
    FactorCode,
    FactorDetail,
    HeatmapCell,
    PredictResult,
    RiskLevel,
)

if TYPE_CHECKING:
    from training.blackspots import BlackSpot


def level_for(score: float) -> RiskLevel:
    """Bucket a 0-10 score into a RiskLevel (<4 low, <7 medium, else high)."""
    if score < 4.0:
        return RiskLevel.LOW
    if score < 7.0:
        return RiskLevel.MEDIUM
    return RiskLevel.HIGH


def _time_bucket(timestamp: str | None) -> str:
    from training.features import parse_timestamp, time_bucket_from_hour

    hour, _ = parse_timestamp(timestamp)
    return time_bucket_from_hour(hour)


def _factor_detail_from_shap(
    model: RiskModel,
    feature_row: dict[str, float],
    nearest: "BlackSpot | None" = None,
    top_k: int = 3,
) -> list[FactorDetail]:
    """Map the largest positive SHAP contributions onto FactorCode + weights.

    Only features that PUSH THIS POINT'S RISK UP (positive SHAP) and resolve to a
    factor for this row are kept, so the returned factors genuinely reflect what
    makes THIS point risky — not a fixed list. A point near a real black spot is
    additionally refined with that spot's dominant cause (junction / heavy truck
    / speed …) so hotspots don't all read identically. A low-risk point with no
    risk-increasing feature returns NO factors, rather than a misleading blanket
    black-spot factor (the old behaviour that made every cell read the same).
    """
    from training.factors import cause_to_factor, feature_to_factor

    contribs = model.shap_contributions(feature_row)

    # Rank features by contribution to *increasing* risk (positive SHAP first,
    # then magnitude). Fallback importances are non-negative, which is fine.
    ranked = sorted(contribs.items(), key=lambda kv: kv[1], reverse=True)

    chosen: list[tuple[FactorCode, float]] = []
    seen: set[FactorCode] = set()
    near_blackspot = False
    for feature_name, shap_val in ranked:
        if shap_val <= 0:
            continue
        code_str = feature_to_factor(feature_name, feature_row)
        if code_str is None:
            continue
        try:
            code = FactorCode(code_str)
        except ValueError:
            continue
        if code in seen:
            continue
        seen.add(code)
        chosen.append((code, abs(float(shap_val))))
        if code == FactorCode.ACCIDENT_BLACKSPOT:
            near_blackspot = True
        if len(chosen) >= top_k:
            break

    # Refine a "near a black spot" explanation with the spot's dominant cause so
    # each hotspot surfaces a specific factor (Silk Board → high_traffic, a
    # junction spot → junction) alongside the generic `accident_blackspot`.
    if near_blackspot and nearest is not None and len(chosen) < top_k:
        cause_code = cause_to_factor(nearest.cause)
        if cause_code is not None:
            try:
                code = FactorCode(cause_code)
            except ValueError:
                code = None
            if code is not None and code not in seen:
                # Secondary weight sits below the primary black-spot contribution.
                secondary = chosen[0][1] * 0.5 if chosen else 1.0
                chosen.append((code, secondary))
                seen.add(code)

    # No risk-increasing feature mapped → a genuinely low-risk point (e.g. far
    # from any black spot, clear conditions). Return no factors instead of a
    # blanket `accident_blackspot`, so a low-risk cell never claims to be near a
    # hotspot and the explanation varies cell-to-cell with the score.
    if not chosen:
        return []

    total = sum(w for _, w in chosen) or 1.0
    return [
        FactorDetail(code=code, weight=round(w / total, 4), label=FACTOR_LABELS[code])
        for code, w in chosen
    ]


def predict_point(
    model: RiskModel, point_lat: float, point_lng: float, context: Context | None
) -> tuple[float, RiskLevel, list[FactorDetail]]:
    """Featurize + score one point with the real model. Returns (score, level, detail)."""
    ts = context.timestamp if context else None
    weather = context.weather if context else None
    traffic = context.trafficDensity if context else None

    feature_row, nearest, _dist = model.featurize(point_lat, point_lng, ts, weather, traffic)
    score = round(model.predict_score(feature_row), 1)
    detail = _factor_detail_from_shap(model, feature_row, nearest)
    return score, level_for(score), detail


def heatmap_cells(
    model: RiskModel, bbox: list[float], time: str | None
) -> list[HeatmapCell]:
    """Serve heatmap cells from precomputed tiles, filtered by bbox + time bucket."""
    if not model.has_precomputed():
        return []

    min_lng, min_lat, max_lng, max_lat = bbox
    bucket = _time_bucket(time)
    df = model.precomputed

    mask = (
        (df["lat"] >= min_lat)
        & (df["lat"] <= max_lat)
        & (df["lng"] >= min_lng)
        & (df["lng"] <= max_lng)
        & (df["time_bucket"] == bucket)
    )
    subset = df[mask]

    # If the requested bucket has nothing in the bbox, retry ignoring the bucket.
    if len(subset) == 0:
        subset = df[
            (df["lat"] >= min_lat)
            & (df["lat"] <= max_lat)
            & (df["lng"] >= min_lng)
            & (df["lng"] <= max_lng)
        ]

    cells: list[HeatmapCell] = []
    for _, r in subset.iterrows():
        score = float(r["riskScore"])
        cells.append(
            HeatmapCell(
                h3=str(r["h3"]),
                riskScore=round(score, 1),
                riskLevel=level_for(score),
            )
        )
    return cells
