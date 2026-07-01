"""SafePath AI — real prediction orchestration (model + SHAP → API shapes).

Bridges the loaded XGBoost model (`app.model`) to the doc-07 response shapes:
  - `predict_point`  → PredictResult (riskScore/riskLevel/factors/factorDetail)
  - `heatmap_cells`  → HeatmapCell list served from precomputed tiles (bbox filter)

Top-3 factors are the model features with the largest |SHAP| contribution for
this point, mapped onto the fixed FactorCode vocabulary; weights are normalized
|SHAP| over the chosen factors. This keeps explanations stable for Gemma.
"""

from __future__ import annotations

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
    model: RiskModel, feature_row: dict[str, float], top_k: int = 3
) -> list[FactorDetail]:
    """Map the largest positive SHAP contributions onto FactorCode + weights."""
    from training.factors import feature_to_factor

    contribs = model.shap_contributions(feature_row)

    # Rank features by contribution to *increasing* risk (positive SHAP first,
    # then magnitude). Fallback importances are non-negative, which is fine.
    ranked = sorted(contribs.items(), key=lambda kv: kv[1], reverse=True)

    chosen: list[tuple[FactorCode, float]] = []
    seen: set[FactorCode] = set()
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
        if len(chosen) >= top_k:
            break

    # If nothing positive mapped (e.g. very low-risk point), fall back to the
    # single dominant black-spot factor so the response is never empty.
    if not chosen:
        chosen = [(FactorCode.ACCIDENT_BLACKSPOT, 1.0)]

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

    feature_row, _nearest, _dist = model.featurize(point_lat, point_lng, ts, weather, traffic)
    score = round(model.predict_score(feature_row), 1)
    detail = _factor_detail_from_shap(model, feature_row)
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
