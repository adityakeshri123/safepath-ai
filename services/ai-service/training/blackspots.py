"""SafePath AI — curated black-spot loader (shared by training + serving).

Reads `training/data/blackspots.csv` (the committed ground-truth signal) using
only the stdlib `csv` module so it works even where pandas is unavailable (the
serving layer imports this too). Lines beginning with `#` are comments.

Each black spot carries a `weight` in [0, 1] derived from its accident count and
severity mix — a transparent proxy for "how dangerous is this spot". That weight
is the core driver of both the training label and the runtime feature
`distance_to_nearest_blackspot` / `blackspot_weight`.
"""

from __future__ import annotations

import csv
import os
from dataclasses import dataclass
from functools import lru_cache

# Severity weights: a fatal crash counts far more than a minor one.
_FATAL_W = 5.0
_SERIOUS_W = 2.0
_MINOR_W = 1.0

# Normalization anchor for the severity-weighted score → [0, 1]. Chosen so the
# worst curated spot (Silk Board, raw ~278) sits near ~0.95 and typical spots
# spread across the range. Illustrative, deterministic.
_SEVERITY_NORM = 293.0


@dataclass(frozen=True)
class BlackSpot:
    lat: float
    lng: float
    area: str
    corridor: str
    accident_count: int
    fatal: int
    serious: int
    minor: int
    cause: str
    time_of_day: str
    source: str

    @property
    def severity_score(self) -> float:
        """Severity-weighted accident load (raw, unnormalized)."""
        return (
            self.fatal * _FATAL_W
            + self.serious * _SERIOUS_W
            + self.minor * _MINOR_W
        )

    @property
    def weight(self) -> float:
        """Danger weight in [0, 1] (severity-weighted load, normalized)."""
        return min(1.0, self.severity_score / _SEVERITY_NORM)


def _default_csv_path() -> str:
    """Path to the committed black-spot CSV, resolved relative to this file."""
    return os.path.join(os.path.dirname(__file__), "data", "blackspots.csv")


@lru_cache(maxsize=4)
def load_blackspots(csv_path: str | None = None) -> tuple[BlackSpot, ...]:
    """Load and cache curated black spots. Comment lines (`#`) are skipped."""
    path = csv_path or _default_csv_path()
    spots: list[BlackSpot] = []
    with open(path, "r", encoding="utf-8", newline="") as fh:
        rows = (line for line in fh if not line.lstrip().startswith("#"))
        reader = csv.DictReader(rows)
        for row in reader:
            spots.append(
                BlackSpot(
                    lat=float(row["lat"]),
                    lng=float(row["lng"]),
                    area=row["area"].strip(),
                    corridor=row["corridor"].strip(),
                    accident_count=int(row["accident_count"]),
                    fatal=int(row["fatal"]),
                    serious=int(row["serious"]),
                    minor=int(row["minor"]),
                    cause=row["cause"].strip(),
                    time_of_day=row["time_of_day"].strip(),
                    source=row["source"].strip(),
                )
            )
    if not spots:
        raise ValueError(f"No black spots loaded from {path}")
    return tuple(spots)
