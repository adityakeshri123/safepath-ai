"""SafePath AI — map model features/SHAP contributions onto the FactorCode vocab.

SHAP tells us WHICH feature pushed a prediction up; the product needs a stable,
closed factor vocabulary (doc 03/04) so on-device Gemma prompts stay fixed. This
module resolves a (feature_name, feature_row) pair to a FactorCode string,
picking the contextually correct code for polysemous features (e.g. a
`weather_code` contribution becomes `rain` vs `low_visibility` vs `active_hazard`
depending on the actual weather value).

Kept dependency-free (returns plain strings) so both training and the FastAPI
layer can import it. The strings match app.schemas.FactorCode values exactly.
"""

from __future__ import annotations

from .features import ROAD_TYPES, TRAFFIC_DENSITY, WEATHER

# FactorCode string values (mirror app/schemas.py FactorCode — keep in sync).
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

# The full closed vocabulary (order = doc 03 listing).
FACTOR_VOCABULARY: list[str] = [
    POOR_LIGHTING,
    HEAVY_TRUCK_TRAFFIC,
    SHARP_CURVE,
    JUNCTION,
    HIGH_SPEED_ZONE,
    RAIN,
    LOW_VISIBILITY,
    HIGH_TRAFFIC,
    ACCIDENT_BLACKSPOT,
    NARROW_ROAD,
    ACTIVE_HAZARD,
]


def feature_to_factor(feature_name: str, row: dict[str, float]) -> str | None:
    """Resolve a model feature (given the row context) to a FactorCode string.

    Returns None if the feature has no meaningful factor mapping for this row
    (e.g. a clear-weather `weather_code` contribution), so the caller can skip it
    and fall through to the next-most-important SHAP feature.
    """
    if feature_name in ("blackspot_proximity", "blackspot_weight", "distance_to_nearest_blackspot"):
        return ACCIDENT_BLACKSPOT

    if feature_name == "junction":
        return JUNCTION if row.get("junction", 0) >= 1 else None

    if feature_name == "speed_limit":
        return HIGH_SPEED_ZONE if row.get("speed_limit", 0) >= 60 else None

    if feature_name == "lanes":
        return NARROW_ROAD if row.get("lanes", 3) <= 1 else None

    if feature_name == "road_type_code":
        rt = ROAD_TYPES[int(row.get("road_type_code", 0)) % len(ROAD_TYPES)]
        if rt == "highway":
            return HIGH_SPEED_ZONE
        if rt in ("residential", "service"):
            return NARROW_ROAD
        return None

    if feature_name in ("weather_code", "rainfall_mm"):
        weather = WEATHER[int(row.get("weather_code", 0)) % len(WEATHER)]
        if weather in ("rain", "storm"):
            return RAIN
        if weather == "fog":
            return LOW_VISIBILITY
        return None

    if feature_name == "visibility_km":
        return LOW_VISIBILITY if row.get("visibility_km", 10.0) <= 4.5 else None

    if feature_name in ("time_bucket_code", "day_of_week", "is_weekend"):
        # Night / low-light-hours contribution.
        return POOR_LIGHTING if int(row.get("time_bucket_code", 0)) == 3 else None

    if feature_name == "traffic_density_code":
        td = TRAFFIC_DENSITY[int(row.get("traffic_density_code", 1)) % len(TRAFFIC_DENSITY)]
        if td == "high":
            return HIGH_TRAFFIC
        return None

    return None


# Map a curated black spot's dominant `cause` (blackspots.csv) onto a factor
# code. Lets a point NEAR a real hotspot surface a SPOT-SPECIFIC secondary
# factor (junction vs heavy truck vs speed) instead of every hotspot reading as
# the generic `accident_blackspot`. Kept as a small closed table so the factor
# vocabulary stays fixed (doc 03/04) and Gemma prompts stay stable.
_CAUSE_TO_FACTOR: dict[str, str] = {
    "junction_conflict": JUNCTION,
    "congestion_merge": HIGH_TRAFFIC,
    "lane_merge": HIGH_TRAFFIC,
    "heavy_truck_traffic": HEAVY_TRUCK_TRAFFIC,
    "overspeeding": HIGH_SPEED_ZONE,
    "high_speed_zone": HIGH_SPEED_ZONE,
    "narrow_road": NARROW_ROAD,
}


def cause_to_factor(cause: str | None) -> str | None:
    """Resolve a curated black spot's dominant cause to a FactorCode string.

    Returns None for generic/aggregate causes (e.g. `reported_crashes`,
    `pedestrian`) that have no specific factor in the closed vocabulary — the
    caller then just keeps the generic `accident_blackspot`.
    """
    if not cause:
        return None
    return _CAUSE_TO_FACTOR.get(cause.strip().lower())


def rank_factor_codes(
    contribs: dict[str, float],
    feature_row: dict[str, float],
    nearest_cause: str | None = None,
    top_k: int = 3,
) -> list[tuple[str, float]]:
    """Rank feature SHAP contributions → ordered (factor_code, weight) pairs.

    SINGLE SOURCE OF TRUTH for the top-N factor selection used everywhere in the
    stack, so all three surfaces agree on the factors for a given point:
      * ``/predict``          — ``app.predict._factor_detail_from_shap`` (weights → factorDetail)
      * ``/predict/heatmap``  — ``training.precompute`` (per-cell ``factors``)
      * Postgres seed         — ``training.export_seed`` (``precomputed_risk.factors``)

    Only features that PUSH RISK UP (positive SHAP) and resolve to a FactorCode for
    this row are kept (via ``feature_to_factor``), de-duped, and truncated to
    ``top_k``. When the point sits near a real black spot (``ACCIDENT_BLACKSPOT``
    was chosen) and a slot is free, the spot's dominant ``cause`` is appended as a
    secondary factor so a hotspot surfaces a spot-specific code (junction /
    heavy_truck / high_speed) alongside the generic black-spot one.

    ``weight`` is the ``|SHAP|`` that drove the code (secondary cause = 0.5× the
    top contribution). Returns an EMPTY list for a genuinely low-risk point (no
    risk-increasing feature), so callers surface no factors rather than a
    misleading blanket black-spot factor.
    """
    ranked = sorted(contribs.items(), key=lambda kv: kv[1], reverse=True)

    chosen: list[tuple[str, float]] = []
    seen: set[str] = set()
    near_blackspot = False
    for feature_name, shap_val in ranked:
        if shap_val <= 0:
            continue
        code = feature_to_factor(feature_name, feature_row)
        if code is None or code in seen:
            continue
        seen.add(code)
        chosen.append((code, abs(float(shap_val))))
        if code == ACCIDENT_BLACKSPOT:
            near_blackspot = True
        if len(chosen) >= top_k:
            break

    # Refine "near a black spot" with the spot's dominant cause (secondary factor).
    if near_blackspot and nearest_cause is not None and len(chosen) < top_k:
        cause_code = cause_to_factor(nearest_cause)
        if cause_code is not None and cause_code not in seen:
            secondary = chosen[0][1] * 0.5 if chosen else 1.0
            chosen.append((cause_code, secondary))
            seen.add(cause_code)

    return chosen
