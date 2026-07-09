"""SafePath AI — synthesize road segments across the demo corridors.

We don't ship a live OSM download (no network at runtime, and the demo scope is
fixed). Instead we deterministically synthesize a grid of road segments across
each corridor bounding box (grid + jitter), and attach plausible STATIC features
to each segment:

    road_type, lanes, speed_limit, junction (flag),
    distance_to_nearest_blackspot (m), blackspot_weight (0-1)

The synthetic segments are DISCLOSED as synthetic (honesty rule, doc 03): they
fill the sparse space *between* the curated black spots so the whole map is
scored, while the black spots remain the real anchoring signal.

Everything is seeded so `python -m training.train` is fully reproducible.
"""

from __future__ import annotations

import random
from dataclasses import asdict, dataclass

from .blackspots import BlackSpot, load_blackspots
from .corridors import CORRIDORS, Corridor, haversine_m

# Static feature vocabularies (kept in sync with features.py encoders).
ROAD_TYPES = ["arterial", "highway", "residential", "service"]

# Per-road-type priors (illustrative). (lane_choices, speed_choices)
_ROAD_TYPE_PRIORS: dict[str, tuple[list[int], list[int]]] = {
    "highway": ([3, 4, 5], [60, 80, 100]),
    "arterial": ([2, 3, 4], [40, 50, 60]),
    "residential": ([1, 2], [30, 40]),
    "service": ([1, 2], [20, 30]),
}

# Grid resolution per corridor (cells per axis). More cells = denser map.
_GRID_N = 7
# Positional jitter as a fraction of a grid cell (keeps segments off a perfect
# lattice so distances vary realistically).
_JITTER_FRAC = 0.35


@dataclass(frozen=True)
class Segment:
    """A road segment: static ROAD-NETWORK attributes + the black-spot snap.

    The road-network attributes (geometry/midpoint, road_type, lanes, speed_limit,
    junction, ids) are intrinsic to the segment and are what the OSM parquet caches.
    The two black-spot columns below are NOT cached — they are (re)computed from the
    CURRENT `blackspots.csv` every time a segment is materialized (synthetic filler
    here, real OSM in `osm.load_segments`) via `snap_blackspot_features`, so the
    accident signal can never go stale relative to the committed road network.
    """

    seg_id: str
    corridor: str
    lat: float
    lng: float
    road_type: str
    lanes: int
    speed_limit: int
    junction: int  # 0/1 flag
    distance_to_nearest_blackspot: float  # metres — snapped from current blackspots
    blackspot_weight: float  # 0-1, weight of the nearest black spot (current set)


def nearest_blackspot(
    lat: float, lng: float, spots: tuple[BlackSpot, ...]
) -> tuple[float, BlackSpot]:
    """Return (distance_m, black_spot) for the nearest curated black spot."""
    best_d = float("inf")
    best: BlackSpot = spots[0]
    for s in spots:
        d = haversine_m(lat, lng, s.lat, s.lng)
        if d < best_d:
            best_d, best = d, s
    return best_d, best


def snap_blackspot_features(
    lat: float, lng: float, spots: tuple[BlackSpot, ...]
) -> tuple[float, float]:
    """Canonical black-spot snap → (distance_to_nearest_blackspot, blackspot_weight).

    This is THE single definition of the snap/rounding used everywhere the
    pipeline attaches black-spot proximity to a point (synthetic filler, real OSM
    segments, and any offline re-snap). The exact rounding — ``round(dist_m, 1)``
    metres and ``round(weight, 4)`` — is load-bearing: it is what produced the
    committed hold-out metrics, so keep it byte-for-byte.

    Callers pass the CURRENT ``load_blackspots()`` set, so every consumer that
    routes through here always reflects the current accident data. The road
    geometry that feeds `lat`/`lng` is decoupled from this — geometry is cached in
    the OSM parquet; these two columns are recomputed here on every load.
    """
    dist_m, nearest = nearest_blackspot(lat, lng, spots)
    return round(dist_m, 1), round(nearest.weight, 4)


def _segments_for_corridor(
    corridor: Corridor, spots: tuple[BlackSpot, ...], rng: random.Random
) -> list[Segment]:
    segs: list[Segment] = []
    min_lat, min_lng, max_lat, max_lng = corridor.bbox()
    dlat = (max_lat - min_lat) / _GRID_N
    dlng = (max_lng - min_lng) / _GRID_N
    for r in range(_GRID_N):
        for c in range(_GRID_N):
            # Grid cell centre + jitter.
            lat = min_lat + dlat * (r + 0.5) + rng.uniform(-_JITTER_FRAC, _JITTER_FRAC) * dlat
            lng = min_lng + dlng * (c + 0.5) + rng.uniform(-_JITTER_FRAC, _JITTER_FRAC) * dlng

            road_type = rng.choices(
                ROAD_TYPES, weights=[0.45, 0.15, 0.30, 0.10], k=1
            )[0]
            lanes_choices, speed_choices = _ROAD_TYPE_PRIORS[road_type]
            lanes = rng.choice(lanes_choices)
            speed_limit = rng.choice(speed_choices)
            junction = 1 if rng.random() < 0.22 else 0

            dist, weight = snap_blackspot_features(lat, lng, spots)
            segs.append(
                Segment(
                    seg_id=f"{corridor.key}_{r}_{c}",
                    corridor=corridor.key,
                    lat=round(lat, 6),
                    lng=round(lng, 6),
                    road_type=road_type,
                    lanes=lanes,
                    speed_limit=speed_limit,
                    junction=junction,
                    distance_to_nearest_blackspot=dist,
                    blackspot_weight=weight,
                )
            )
    return segs


def synthesize_segments(seed: int = 42) -> list[Segment]:
    """Deterministically synthesize segments across every corridor."""
    rng = random.Random(seed)
    spots = load_blackspots()
    segments: list[Segment] = []
    for corridor in CORRIDORS:
        segments.extend(_segments_for_corridor(corridor, spots, rng))
    return segments


def segments_as_dicts(segments: list[Segment]) -> list[dict]:
    return [asdict(s) for s in segments]


if __name__ == "__main__":  # pragma: no cover - manual smoke test
    segs = synthesize_segments()
    print(f"Synthesized {len(segs)} segments across {len(CORRIDORS)} corridors")
    print(segs[0])
