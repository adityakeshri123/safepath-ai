"""SafePath AI — demo corridor bounding boxes and shared geo constants.

The demo targets a set of real, recognizable Bengaluru accident corridors (see
`.claude/docs/03-data-and-model.md`). Each corridor is a bounding box we
synthesize road segments across; the curated black spots in
`training/data/blackspots.csv` anchor the risk signal inside these boxes.

Bounding boxes are (min_lat, min_lng, max_lat, max_lng) in decimal degrees and
are deliberately generous so the whole demo map is populated. Coordinates are
curated / illustrative.

This module has NO heavy dependencies so both `training/` and `app/` can import
it (the serving layer reuses `haversine_m` / `bengaluru_bbox`).
"""

from __future__ import annotations

import math
from dataclasses import dataclass


@dataclass(frozen=True)
class Corridor:
    """A named demo corridor with its bounding box."""

    key: str
    name: str
    min_lat: float
    min_lng: float
    max_lat: float
    max_lng: float

    def bbox(self) -> tuple[float, float, float, float]:
        return (self.min_lat, self.min_lng, self.max_lat, self.max_lng)


# The six+ demo corridors. Keys match the `corridor` column in blackspots.csv.
CORRIDORS: list[Corridor] = [
    Corridor("silk_board_orr", "Silk Board / ORR", 12.9080, 77.6150, 12.9260, 77.6340),
    Corridor("marathahalli", "Marathahalli / ORR", 12.9480, 77.6900, 12.9660, 77.7120),
    Corridor("bellandur_orr", "Bellandur ORR", 12.9200, 77.6660, 12.9420, 77.6880),
    Corridor("electronic_city", "Electronic City / Hosur Rd", 12.8320, 77.6480, 12.8540, 77.6860),
    Corridor("hsr_layout", "HSR Layout", 12.9020, 77.6380, 12.9200, 77.6560),
    Corridor("koramangala", "Koramangala", 12.9220, 77.6180, 12.9420, 77.6360),
    Corridor("sarjapur_road", "Sarjapur Road", 12.8960, 77.6760, 12.9300, 77.6920),
    Corridor("kr_puram_orr", "KR Puram / ORR", 12.9880, 77.6880, 13.0060, 77.7140),
    Corridor("hebbal_orr", "Hebbal / ORR", 13.0280, 77.5880, 13.0440, 77.6060),
]

CORRIDOR_BY_KEY: dict[str, Corridor] = {c.key: c for c in CORRIDORS}


def bengaluru_bbox() -> tuple[float, float, float, float]:
    """Union bounding box (min_lat, min_lng, max_lat, max_lng) of all corridors."""
    return (
        min(c.min_lat for c in CORRIDORS),
        min(c.min_lng for c in CORRIDORS),
        max(c.max_lat for c in CORRIDORS),
        max(c.max_lng for c in CORRIDORS),
    )


def haversine_m(lat1: float, lng1: float, lat2: float, lng2: float) -> float:
    """Great-circle distance between two points in metres."""
    r = 6_371_000.0  # Earth radius, metres
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dphi = math.radians(lat2 - lat1)
    dlmb = math.radians(lng2 - lng1)
    a = math.sin(dphi / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dlmb / 2) ** 2
    return 2 * r * math.asin(math.sqrt(a))
