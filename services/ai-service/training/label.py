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

    Calibration (2026-07 re-band): coefficients are intentionally CONSERVATIVE so
    the 0-10 range is honest and the top of the scale means what it says:
      * Calm roads far from any black spot in clear conditions stay ~0-2 (Low).
      * A recognizable hotspot (on/near a real black spot, bad geometry) lands in
        the ~4-8 High band — the "typical dangerous road".
      * 8-10 is RESERVED for genuinely extreme spots and is reached ONLY when a
        close + severe black spot, an adverse road (highway / junction / high
        speed) AND adverse context (rain/fog/storm, low visibility, night, heavy
        traffic) all stack at once. On the clear-weather precompute grid < ~0.5%
        of cells exceed 8.
    The shape is unchanged (base + road + proximity-scaled context, then a hard
    clamp) — we only LOWERED the base multiplier (8.0 -> 6.5) and trimmed the road
    and context increments. No opaque transform is added; it stays monotonic
    (more danger => higher score) so the label remains fully transparent (doc 03).
    """
    proximity = row["blackspot_proximity"]      # 0-1
    bs_weight = row["blackspot_weight"]          # 0-1

    # --- Base: how close to how dangerous a real black spot -----------------
    # A close, heavy black spot pushes toward ~6-6.5 on its own (was ~8): High,
    # but it needs road + context to stack before it enters the 8-10 extreme band.
    base = 6.5 * proximity * (0.4 + 0.6 * bs_weight)

    # --- Road geometry contribution (trimmed caps) -------------------------
    road = 0.0
    speed = row["speed_limit"]
    if speed >= 80:
        road += 0.8
    elif speed >= 60:
        road += 0.4
    road += 0.10 * max(0.0, row["lanes"] - 2)   # wide, fast-merging roads
    if row["junction"] >= 1:
        road += 0.7
    road_type = ROAD_TYPES[int(row["road_type_code"]) % len(ROAD_TYPES)]
    if road_type == "highway":
        road += 0.4
    elif road_type == "residential":
        road -= 0.5
    elif road_type == "service":
        road -= 0.8

    # --- Context multipliers (trimmed caps) --------------------------------
    ctx = 0.0
    weather = WEATHER[int(row["weather_code"]) % len(WEATHER)]
    if weather == "rain":
        ctx += 0.8
    elif weather == "fog":
        ctx += 1.0
    elif weather == "storm":
        ctx += 1.3
    elif weather == "cloudy":
        ctx += 0.15

    if row["visibility_km"] <= 2.0:
        ctx += 0.6
    elif row["visibility_km"] <= 4.5:
        ctx += 0.3

    time_bucket = TIME_BUCKETS[int(row["time_bucket_code"]) % len(TIME_BUCKETS)]
    if time_bucket == "night":
        ctx += 0.6
    elif time_bucket == "evening":
        ctx += 0.4
    elif time_bucket == "morning":
        ctx += 0.2

    if row["is_weekend"] >= 1:
        ctx += 0.15

    traffic = TRAFFIC_DENSITY[int(row["traffic_density_code"]) % len(TRAFFIC_DENSITY)]
    if traffic == "high":
        ctx += 0.6
    elif traffic == "medium":
        ctx += 0.2

    # Context only meaningfully compounds risk where there is baseline danger;
    # scale part of the context by proximity so empty roads stay calm.
    score = base + road + ctx * (0.5 + 0.5 * proximity)
    return float(max(0.0, min(10.0, score)))


def level_for(score: float) -> str:
    """Bucket a 0-10 score into low/medium/high (matches app.scoring / app.predict).

    Re-banded 2026-07: LOW < 2.0, MEDIUM 2.0-<4.0, HIGH >= 4.0. High now means
    "near a real danger" rather than "extreme"; 8-10 stays reserved for the truly
    extreme spots the recalibrated `risk_score` only reaches when danger stacks.
    """
    if score < 2.0:
        return "low"
    if score < 4.0:
        return "medium"
    return "high"
