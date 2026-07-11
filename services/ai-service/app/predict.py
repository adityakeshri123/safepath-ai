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
    """Bucket a 0-10 score into a RiskLevel (<2 low, <4 medium, else high).

    Re-banded 2026-07 (kept in sync with app.scoring + training.label): LOW < 2.0,
    MEDIUM 2.0-<4.0, HIGH >= 4.0. The 0-10 numeric range is unchanged; only the
    band thresholds moved so "high" flags roads near real danger while 8-10 stays
    reserved for genuinely extreme spots.
    """
    if score < 2.0:
        return RiskLevel.LOW
    if score < 4.0:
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

    Delegates the code selection to `training.factors.rank_factor_codes` — the
    SINGLE source of truth shared with `training.precompute` (heatmap cell
    `factors`) and `training.export_seed` (Postgres seed) so `/predict`, the
    heatmap, and the DB never drift on which factors a point carries. This layer
    only maps the chosen (code, weight) pairs onto the `FactorDetail` shape.
    """
    from training.factors import rank_factor_codes

    contribs = model.shap_contributions(feature_row)
    nearest_cause = nearest.cause if nearest is not None else None
    chosen = rank_factor_codes(contribs, feature_row, nearest_cause, top_k)

    # No risk-increasing feature mapped → a genuinely low-risk point. Return no
    # factors instead of a blanket `accident_blackspot`, so a low-risk point never
    # claims to be near a hotspot and the explanation varies with the score.
    if not chosen:
        return []

    total = sum(w for _, w in chosen) or 1.0
    detail: list[FactorDetail] = []
    for code_str, w in chosen:
        try:
            code = FactorCode(code_str)
        except ValueError:  # pragma: no cover - rank_factor_codes only emits vocab
            continue
        detail.append(
            FactorDetail(code=code, weight=round(w / total, 4), label=FACTOR_LABELS[code])
        )
    return detail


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


def _parse_factors(raw: object) -> list[FactorCode]:
    """Parse a precomputed row's `factors` cell into a `list[FactorCode]`.

    Tolerant by contract (doc-04 §2): the column may be missing, NaN/None, or an
    empty string for a genuinely low-risk cell → `[]`. The stored form is a
    `;`-joined string of factor codes (matching the Postgres seed CSV); any token
    not in the fixed `FactorCode` vocabulary is skipped so an out-of-vocab value
    never breaks the response.
    """
    if raw is None:
        return []
    # pandas stores a missing value as float NaN (NaN != NaN) — treat as empty.
    if isinstance(raw, float) and raw != raw:
        return []
    text = str(raw).strip()
    if not text:
        return []
    codes: list[FactorCode] = []
    for token in text.split(";"):
        token = token.strip()
        if not token:
            continue
        try:
            code = FactorCode(token)
        except ValueError:
            continue  # skip anything outside the frozen vocabulary
        if code not in codes:
            codes.append(code)
    return codes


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

    has_factors = "factors" in subset.columns
    cells: list[HeatmapCell] = []
    for _, r in subset.iterrows():
        score = float(r["riskScore"])
        cells.append(
            HeatmapCell(
                h3=str(r["h3"]),
                riskScore=round(score, 1),
                riskLevel=level_for(score),
                # Top-N factor codes for offline on-device Gemma; [] when the
                # precompute has no factors column (legacy) or the cell is low-risk.
                factors=_parse_factors(r["factors"]) if has_factors else [],
            )
        )
    return cells
