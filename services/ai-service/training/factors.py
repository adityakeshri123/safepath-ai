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
