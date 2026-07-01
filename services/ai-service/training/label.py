"""SafePath AI — derive the 0-10 risk target (transparent label function).

The label is a TRANSPARENT function of the nearest curated black spot's weight,
the segment's road attributes, and the request context multipliers. It is NOT a
black box: risk near a real Bengaluru black spot is high, decays with distance,
and is amplified by rain / poor visibility / high traffic / high-speed roads /
junctions — exactly the honest "historically grounded" story in doc 03.

To avoid the "synthesize a formula then re-learn it" trap, `train.py` adds a
small amount of seeded noise so the model must GENERALIZE the relationship
rather than invert an exact equation, and evaluation is a geographic hold-out.

`risk_score(...)` operates on the SAME encoded feature row used for training and
serving, so the target is reproducible from features alone.
"""

from __future__ import annotations

from .features import (
    ROAD_TYPES,
    TIME_BUCKETS,
    TRAFFIC_DENSITY,
    WEATHER,
)


def risk_score(row: dict[str, float]) -> float:
    """Transparent 0-10 risk from an encoded feature row (see features.py).

    Components (all illustrative, deterministic):
      base       proximity-weighted black-spot danger (the dominant driver)
      road       high-speed / multi-lane / junction road geometry
      context    time-of-day, weekend, weather, visibility, traffic multipliers
    """
    proximity = row["blackspot_proximity"]      # 0-1
    bs_weight = row["blackspot_weight"]          # 0-1

    # --- Base: how close to how dangerous a real black spot -----------------
    # A close, heavy black spot pushes toward ~7-8 on its own.
    base = 8.0 * proximity * (0.4 + 0.6 * bs_weight)

    # --- Road geometry contribution ----------------------------------------
    road = 0.0
    speed = row["speed_limit"]
    if speed >= 80:
        road += 1.2
    elif speed >= 60:
        road += 0.6
    road += 0.15 * max(0.0, row["lanes"] - 2)   # wide, fast-merging roads
    if row["junction"] >= 1:
        road += 1.0
    road_type = ROAD_TYPES[int(row["road_type_code"]) % len(ROAD_TYPES)]
    if road_type == "highway":
        road += 0.6
    elif road_type == "residential":
        road -= 0.6
    elif road_type == "service":
        road -= 1.0

    # --- Context multipliers ------------------------------------------------
    ctx = 0.0
    weather = WEATHER[int(row["weather_code"]) % len(WEATHER)]
    if weather == "rain":
        ctx += 1.1
    elif weather == "fog":
        ctx += 1.4
    elif weather == "storm":
        ctx += 1.8
    elif weather == "cloudy":
        ctx += 0.2

    if row["visibility_km"] <= 2.0:
        ctx += 0.8
    elif row["visibility_km"] <= 4.5:
        ctx += 0.4

    time_bucket = TIME_BUCKETS[int(row["time_bucket_code"]) % len(TIME_BUCKETS)]
    if time_bucket == "night":
        ctx += 0.9
    elif time_bucket == "evening":
        ctx += 0.6
    elif time_bucket == "morning":
        ctx += 0.3

    if row["is_weekend"] >= 1:
        ctx += 0.2

    traffic = TRAFFIC_DENSITY[int(row["traffic_density_code"]) % len(TRAFFIC_DENSITY)]
    if traffic == "high":
        ctx += 0.8
    elif traffic == "medium":
        ctx += 0.3

    # Context only meaningfully compounds risk where there is baseline danger;
    # scale part of the context by proximity so empty roads stay calm.
    score = base + road + ctx * (0.5 + 0.5 * proximity)
    return float(max(0.0, min(10.0, score)))


def level_for(score: float) -> str:
    """Bucket a 0-10 score into low/medium/high (matches app.scoring)."""
    if score < 4.0:
        return "low"
    if score < 7.0:
        return "medium"
    return "high"
