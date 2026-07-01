"""SafePath AI — feature engineering (shared by training AND serving).

This module is the single source of truth for how a (segment, context) pair
becomes the model's numeric feature vector. Training builds the table with these
helpers; the FastAPI service imports the SAME helpers so serving matches training
exactly (the "serving must match training" rule).

Feature vector (order fixed by FEATURE_ORDER, also written to feature_schema.json):

  Static (per segment):
    road_type_code                encoded ROAD_TYPES index
    lanes                         int
    speed_limit                   km/h
    junction                      0/1
    distance_to_nearest_blackspot metres
    blackspot_weight              0-1 danger weight of nearest black spot
    blackspot_proximity           exp(-dist / DECAY_M), 0-1  (feature the model
                                  leans on for "near a real hotspot")

  Dynamic (per request/context):
    time_bucket_code              0..3 (morning/afternoon/evening/night)
    day_of_week                   0..6 (Mon=0)
    is_weekend                    0/1
    weather_code                  encoded WEATHER index
    rainfall_mm                   derived from weather (mm)
    visibility_km                 derived from weather (km)
    traffic_density_code          0..2 (low/medium/high)

Only stdlib + the arg dict are used here so the serving layer needs no pandas to
featurize a single point.
"""

from __future__ import annotations

import math
from datetime import datetime

from .blackspots import BlackSpot
from .corridors import haversine_m
from .synth import Segment

# --------------------------------------------------------------------------- #
# Encoders / vocabularies (kept in sync with synth.py + feature_schema.json)
# --------------------------------------------------------------------------- #
ROAD_TYPES = ["arterial", "highway", "residential", "service"]
TIME_BUCKETS = ["morning", "afternoon", "evening", "night"]
WEATHER = ["clear", "cloudy", "rain", "fog", "storm"]
TRAFFIC_DENSITY = ["low", "medium", "high"]

# Distance decay for blackspot proximity feature (metres). ~300 m e-folding.
DECAY_M = 300.0

# Weather → (rainfall_mm, visibility_km) priors (illustrative, deterministic).
_WEATHER_PRIORS: dict[str, tuple[float, float]] = {
    "clear": (0.0, 10.0),
    "cloudy": (0.0, 8.0),
    "rain": (12.0, 4.0),
    "fog": (0.0, 1.5),
    "storm": (30.0, 2.0),
}

# The fixed feature order. Serving MUST build vectors in this exact order.
FEATURE_ORDER: list[str] = [
    "road_type_code",
    "lanes",
    "speed_limit",
    "junction",
    "distance_to_nearest_blackspot",
    "blackspot_weight",
    "blackspot_proximity",
    "time_bucket_code",
    "day_of_week",
    "is_weekend",
    "weather_code",
    "rainfall_mm",
    "visibility_km",
    "traffic_density_code",
]

# Human-readable feature list for /model/info (doc-07 style).
FEATURE_DISPLAY: list[str] = [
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
]


def _index(vocab: list[str], value: str | None, default: int = 0) -> int:
    if value is None:
        return default
    v = value.strip().lower()
    return vocab.index(v) if v in vocab else default


def time_bucket_from_hour(hour: int) -> str:
    """Map an hour-of-day (0-23) to a coarse time bucket."""
    if 5 <= hour < 11:
        return "morning"
    if 11 <= hour < 16:
        return "afternoon"
    if 16 <= hour < 21:
        return "evening"
    return "night"


def parse_timestamp(timestamp: str | None) -> tuple[int, int]:
    """Return (hour, weekday Mon=0) from an ISO-8601 string.

    Falls back to a fixed default (evening, Wednesday) when absent/unparseable so
    serving never crashes on bad input.
    """
    if not timestamp:
        return 18, 2
    ts = timestamp.strip().replace("Z", "+00:00")
    try:
        dt = datetime.fromisoformat(ts)
    except ValueError:
        return 18, 2
    return dt.hour, dt.weekday()


def context_features(
    timestamp: str | None,
    weather: str | None,
    traffic_density: str | None,
) -> dict[str, float]:
    """Encode the dynamic (per-request) context into numeric features."""
    hour, weekday = parse_timestamp(timestamp)
    bucket = time_bucket_from_hour(hour)
    weather_key = (weather or "clear").strip().lower()
    if weather_key not in WEATHER:
        weather_key = "clear"
    rainfall_mm, visibility_km = _WEATHER_PRIORS[weather_key]
    return {
        "time_bucket_code": float(TIME_BUCKETS.index(bucket)),
        "day_of_week": float(weekday),
        "is_weekend": 1.0 if weekday >= 5 else 0.0,
        "weather_code": float(WEATHER.index(weather_key)),
        "rainfall_mm": float(rainfall_mm),
        "visibility_km": float(visibility_km),
        "traffic_density_code": float(_index(TRAFFIC_DENSITY, traffic_density, default=1)),
    }


def static_features(
    road_type: str,
    lanes: int,
    speed_limit: int,
    junction: int,
    distance_to_nearest_blackspot: float,
    blackspot_weight: float,
) -> dict[str, float]:
    """Encode the static (per-segment) features."""
    proximity = math.exp(-distance_to_nearest_blackspot / DECAY_M)
    return {
        "road_type_code": float(_index(ROAD_TYPES, road_type)),
        "lanes": float(lanes),
        "speed_limit": float(speed_limit),
        "junction": float(junction),
        "distance_to_nearest_blackspot": float(distance_to_nearest_blackspot),
        "blackspot_weight": float(blackspot_weight),
        "blackspot_proximity": round(proximity, 6),
    }


def build_feature_row(
    segment_static: dict[str, float], context: dict[str, float]
) -> dict[str, float]:
    """Merge static + dynamic into one row (dict keyed by FEATURE_ORDER)."""
    row = {**segment_static, **context}
    return {name: row[name] for name in FEATURE_ORDER}


def row_to_vector(row: dict[str, float]) -> list[float]:
    """Order a feature row into the fixed FEATURE_ORDER vector."""
    return [float(row[name]) for name in FEATURE_ORDER]


# --------------------------------------------------------------------------- #
# Serving convenience: featurize a raw (lat, lng, context) request point.
# --------------------------------------------------------------------------- #
def featurize_point(
    lat: float,
    lng: float,
    spots: tuple[BlackSpot, ...],
    timestamp: str | None = None,
    weather: str | None = None,
    traffic_density: str | None = None,
    road_type: str = "arterial",
    lanes: int = 3,
    speed_limit: int = 50,
    junction: int = 0,
) -> tuple[dict[str, float], BlackSpot, float]:
    """Featurize a runtime point from (lat, lng, context) + bundled black spots.

    Since the standalone service has no OSM/DB, static road attributes for an
    arbitrary point default to a typical arterial and are refined only by the
    nearest curated black spot (which is what actually drives risk). Returns the
    ordered feature row, the nearest black spot, and the distance in metres.
    """
    best_d = float("inf")
    nearest: BlackSpot = spots[0]
    for s in spots:
        d = haversine_m(lat, lng, s.lat, s.lng)
        if d < best_d:
            best_d, nearest = d, s

    stat = static_features(
        road_type=road_type,
        lanes=lanes,
        speed_limit=speed_limit,
        junction=junction,
        distance_to_nearest_blackspot=best_d,
        blackspot_weight=nearest.weight,
    )
    ctx = context_features(timestamp, weather, traffic_density)
    return build_feature_row(stat, ctx), nearest, best_d


def segment_static_dict(segment: Segment) -> dict[str, float]:
    """Static feature dict for a synthesized Segment."""
    return static_features(
        road_type=segment.road_type,
        lanes=segment.lanes,
        speed_limit=segment.speed_limit,
        junction=segment.junction,
        distance_to_nearest_blackspot=segment.distance_to_nearest_blackspot,
        blackspot_weight=segment.blackspot_weight,
    )
