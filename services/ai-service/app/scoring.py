"""Deterministic mock scoring helpers for the Phase 0 skeleton.

Everything here is FAKE but *stable and varied*: the same lat/lng always yields
the same score and factors, and nearby points differ. This lets the rest of the
stack (Spring, dashboard, Android) integrate against realistic shapes before the
real model exists.

# TODO Phase 1: replace with loaded XGBoost model + SHAP.
#   - Load models/risk-xgb.ubj + models/feature_schema.json at startup.
#   - Build the feature vector from OSM static features + live context.
#   - Predict the 0–10 score with XGBoost; derive factors from SHAP values
#     mapped onto the fixed FactorCode vocabulary.
#   - Heatmap should read models/precomputed_risk.parquet, not synthesise a grid.
"""

from __future__ import annotations

import hashlib

from .schemas import (
    FACTOR_LABELS,
    Context,
    FactorCode,
    FactorDetail,
    RiskLevel,
)

# Candidate factors, ordered so the hash can pick a plausible, stable subset.
# TODO Phase 1: these come from SHAP attributions, not a static pool.
_FACTOR_POOL: list[FactorCode] = [
    FactorCode.POOR_LIGHTING,
    FactorCode.HEAVY_TRUCK_TRAFFIC,
    FactorCode.SHARP_CURVE,
    FactorCode.JUNCTION,
    FactorCode.HIGH_SPEED_ZONE,
    FactorCode.HIGH_TRAFFIC,
    FactorCode.ACCIDENT_BLACKSPOT,
    FactorCode.NARROW_ROAD,
]


def _stable_hash(*parts: object) -> int:
    """Return a deterministic non-negative int from the given parts."""
    key = "|".join(str(p) for p in parts)
    digest = hashlib.sha256(key.encode("utf-8")).hexdigest()
    return int(digest, 16)


def score_point(lat: float, lng: float, context: Context | None = None) -> float:
    """Deterministic pseudo risk score in [0, 10] from rounded coordinates.

    Rounding to 4 decimals (~11 m) keeps a point stable while letting a segment
    vary from its neighbours. Live context nudges the score up, mimicking how
    the real model will adjust for weather / traffic.

    # TODO Phase 1: replace with XGBoost prediction on the real feature vector.
    """
    base = _stable_hash(round(lat, 4), round(lng, 4)) % 1001  # 0..1000
    score = base / 100.0  # 0.0 .. 10.0

    if context is not None:
        if context.weather and context.weather.lower() in {"rain", "fog", "storm"}:
            score += 1.2
        if context.trafficDensity and context.trafficDensity.lower() == "high":
            score += 0.8

    return round(min(score, 10.0), 1)


def level_for(score: float) -> RiskLevel:
    """Bucket a 0–10 score into a RiskLevel (<2 low, <4 medium, else high).

    Re-banded 2026-07 to match app.predict + training.label: LOW < 2.0,
    MEDIUM 2.0-<4.0, HIGH >= 4.0. Numeric range stays 0–10; only bands moved.
    """
    if score < 2.0:
        return RiskLevel.LOW
    if score < 4.0:
        return RiskLevel.MEDIUM
    return RiskLevel.HIGH


def factors_for(
    lat: float, lng: float, context: Context | None = None
) -> list[FactorDetail]:
    """Pick 2–3 deterministic, plausible factors with descending weights.

    Weather / traffic context deterministically injects the matching factor
    (rain, high_traffic) so explanations line up with the score bump.

    # TODO Phase 1: derive from SHAP values; weights = normalised |shap|.
    """
    seed = _stable_hash("factors", round(lat, 4), round(lng, 4))
    count = 2 + (seed % 2)  # 2 or 3

    chosen: list[FactorCode] = []

    # Context-driven factors first, if present.
    if context is not None:
        if context.weather and context.weather.lower() == "rain":
            chosen.append(FactorCode.RAIN)
        if context.trafficDensity and context.trafficDensity.lower() == "high":
            chosen.append(FactorCode.HIGH_TRAFFIC)

    # Fill the rest from the static pool, deterministically and without repeats.
    idx = seed % len(_FACTOR_POOL)
    while len(chosen) < count:
        candidate = _FACTOR_POOL[idx % len(_FACTOR_POOL)]
        if candidate not in chosen:
            chosen.append(candidate)
        idx += 1

    chosen = chosen[:count]

    # Assign descending, deterministic weights that sum to <= 1.
    weights = [0.34, 0.28, 0.19][: len(chosen)]
    return [
        FactorDetail(code=code, weight=weight, label=FACTOR_LABELS[code])
        for code, weight in zip(chosen, weights)
    ]
