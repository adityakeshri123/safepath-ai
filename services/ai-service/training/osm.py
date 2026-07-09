"""SafePath AI — REAL road-network ingestion from OpenStreetMap (Overpass API).

Phase 7, task 2. Replaces the *synthetic* road segments (`synth.py`) with **real**
OSM ways for the 9 Bengaluru demo corridors (`corridors.py`), while keeping the
downstream pipeline (features → label → train → precompute → export_seed)
working UNCHANGED in shape.

Design (repo rule: "collect once, commit, offline Docker build"):

  * `python -m training.osm` fetches real ways from the **Overpass API** over
    each corridor bounding box (plain HTTP via `requests` — we deliberately do
    NOT add the heavyweight `osmnx` dependency), maps OSM tags onto the SAME
    feature categories `synth.py` / `features.py` already use, and writes a
    single committed artifact `training/data/osm/segments.parquet` (+ the raw
    Overpass JSON per corridor under `training/data/osm/raw/` for provenance).
  * The training pipeline READS that committed parquet — Overpass is NEVER called
    on a Docker build. If the parquet is missing, or a corridor returns too few
    real ways, we fall back to the seeded synthetic filler (`synth.py`) and log
    clearly how many segments are REAL vs SYNTHETIC (honesty rule, doc 03).

The public entrypoint the pipeline uses is `load_segments(seed=...)`, which
returns a list of `synth.Segment` (the SAME dataclass), so nothing downstream
has to change: real OSM segments and synthetic filler are interchangeable rows.

Segment IDs
-----------
Real OSM segments get deterministic IDs derived from the OSM way id +
corridor: ``osm_<corridor>_<wayid>`` (a way can straddle multiple corridors, so
the corridor prefix keeps IDs unique and stable). Synthetic filler keeps the
existing ``<corridor>_<r>_<c>`` scheme from `synth.py`. IDs are stable across
runs because the committed parquet is the source of truth; re-fetching the same
OSM snapshot yields the same way ids.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import time

from .blackspots import load_blackspots
from .corridors import CORRIDORS, Corridor
from .synth import (
    ROAD_TYPES,
    Segment,
    _segments_for_corridor,  # reused for disclosed synthetic filler
    snap_blackspot_features,  # canonical black-spot snap (current accident data)
)

# --------------------------------------------------------------------------- #
# Parquet contract
# --------------------------------------------------------------------------- #
# The committed OSM parquet caches ONLY road-network attributes. The black-spot
# proximity columns (distance_to_nearest_blackspot, blackspot_weight) are
# deliberately NOT stored: they are recomputed from the CURRENT blackspots.csv in
# `load_segments` (via `synth.snap_blackspot_features`) every time segments are
# materialized. Baking them here previously coupled the road cache to the accident
# data, so appending a black spot silently trained on stale distances.
PARQUET_COLUMNS: list[str] = [
    "seg_id",
    "corridor",
    "lat",
    "lng",
    "road_type",
    "lanes",
    "speed_limit",
    "junction",
]

# --------------------------------------------------------------------------- #
# Overpass configuration
# --------------------------------------------------------------------------- #
# Public Overpass mirrors, tried in order (the first is the busiest / canonical).
# If one is rate-limited or busy we fall through to the next.
OVERPASS_ENDPOINTS: list[str] = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
]

# Overpass rejects the default requests/curl UA (HTTP 406) and asks for a
# descriptive one that identifies the client (their usage policy).
USER_AGENT = "SafePathAI/1.0 (Bengaluru road-safety hackathon; +https://github.com/keshriaditya123)"

# Per-request Overpass server-side timeout (seconds) baked into the QL query.
OVERPASS_QL_TIMEOUT = 90
# Client-side HTTP timeout (must exceed the QL timeout so we don't cut the server off).
HTTP_TIMEOUT = OVERPASS_QL_TIMEOUT + 30
# Retries per corridor on transient failure (busy dispatcher, 429, 504, network).
MAX_RETRIES = 4
# Base backoff (seconds); grows exponentially: 5, 10, 20, 40 ...
BACKOFF_BASE = 5.0
# Politeness delay between corridors so we don't hammer the free endpoint.
POLITE_DELAY = 3.0

# A corridor with fewer than this many usable real ways is backfilled with
# synthetic filler (and logged), so the map is never sparse.
MIN_REAL_SEGMENTS = 8

# Only these OSM `highway` classes are useful drivable roads for risk scoring.
# service/track/etc. are kept but mapped to the low-risk "service" bucket;
# footway/cycleway/steps/path/pedestrian are DROPPED (not drivable).
_DROP_HIGHWAY = {
    "footway", "cycleway", "steps", "path", "pedestrian", "corridor",
    "bridleway", "elevator", "construction", "proposed", "raceway",
    "bus_guideway", "escape", "platform",
}


# --------------------------------------------------------------------------- #
# OSM tag → existing feature-category mapping
# --------------------------------------------------------------------------- #
# Map OSM `highway=*` values onto the EXACT ROAD_TYPES vocabulary used by
# synth.py / features.py: ["arterial", "highway", "residential", "service"].
_HIGHWAY_TO_ROAD_TYPE: dict[str, str] = {
    # Grade-separated / high-speed → "highway"
    "motorway": "highway",
    "motorway_link": "highway",
    "trunk": "highway",
    "trunk_link": "highway",
    # Major through-roads → "arterial"
    "primary": "arterial",
    "primary_link": "arterial",
    "secondary": "arterial",
    "secondary_link": "arterial",
    "tertiary": "arterial",
    "tertiary_link": "arterial",
    # Local streets → "residential"
    "residential": "residential",
    "living_street": "residential",
    "unclassified": "residential",
    "road": "residential",
    # Access / service roads → "service"
    "service": "service",
    "track": "service",
}

# Per-road-type default speed limit (km/h) when OSM has no `maxspeed` tag.
# Matches the *upper* prior in synth.py's _ROAD_TYPE_PRIORS so labels stay in range.
_DEFAULT_SPEED: dict[str, int] = {
    "highway": 80,
    "arterial": 50,
    "residential": 30,
    "service": 20,
}

# Per-road-type default lane count when OSM has no `lanes` tag.
_DEFAULT_LANES: dict[str, int] = {
    "highway": 3,
    "arterial": 2,
    "residential": 2,
    "service": 1,
}


def _map_road_type(highway: str | None) -> str | None:
    """OSM highway tag → ROAD_TYPES bucket. Returns None to DROP the way."""
    if not highway:
        return None
    hw = highway.strip().lower()
    if hw in _DROP_HIGHWAY:
        return None
    return _HIGHWAY_TO_ROAD_TYPE.get(hw)  # None => unknown/non-drivable → drop


def _parse_lanes(raw: str | None, road_type: str) -> int:
    """Parse OSM `lanes` (e.g. '2', '3', '2;3') → int, with a road-type default."""
    if raw:
        # `lanes` can be "2", "1;2", "2|3" etc.; take the first numeric token.
        for tok in raw.replace("|", ";").split(";"):
            tok = tok.strip()
            try:
                v = int(float(tok))
                if v >= 1:
                    return min(v, 8)  # clamp absurd values
            except ValueError:
                continue
    return _DEFAULT_LANES[road_type]


def _parse_speed(raw: str | None, road_type: str) -> int:
    """Parse OSM `maxspeed` (e.g. '60', '60 km/h', 'IN:urban') → km/h int."""
    if raw:
        r = raw.strip().lower()
        # Named / country-code speeds we can't resolve numerically → default.
        if any(c.isdigit() for c in r):
            # Strip units; handle "60 km/h", "40mph", "60;80".
            first = r.replace("|", ";").split(";")[0].strip()
            digits = "".join(ch for ch in first if ch.isdigit())
            if digits:
                v = int(digits)
                if "mph" in first:
                    v = int(round(v * 1.60934))
                if 5 <= v <= 120:
                    return v
    return _DEFAULT_SPEED[road_type]


def _parse_junction(tags: dict) -> int:
    """Junction flag from OSM tags.

    OSM tags a *way* as `junction=roundabout|circular` for roundabouts. Individual
    crossing nodes aren't on the way tags, so this is a conservative flag: 1 when
    the way itself is a junction construct, else 0. (Node-level intersection
    detection would need the full graph; out of scope for this static extract.)
    """
    j = tags.get("junction")
    if j and j.strip().lower() in ("roundabout", "circular", "jughandle"):
        return 1
    return 0


def _parse_oneway(tags: dict) -> int:
    """Oneway flag (0/1) from OSM `oneway` tag. Used for provenance, not a feature."""
    v = (tags.get("oneway") or "").strip().lower()
    if v in ("yes", "true", "1", "-1", "reverse"):
        return 1
    return 0


def _way_midpoint(element: dict) -> tuple[float, float] | None:
    """Representative (lat, lng) for a way: the geometry midpoint node.

    Overpass `out geom;` attaches a `geometry` list of {lat, lon}. We take the
    middle vertex as the segment's point (stable + inside the way).
    """
    geom = element.get("geometry")
    if geom:
        mid = geom[len(geom) // 2]
        return float(mid["lat"]), float(mid["lon"])
    # Fallback to bounds centre if geometry was not returned.
    b = element.get("bounds")
    if b:
        return (
            (float(b["minlat"]) + float(b["maxlat"])) / 2.0,
            (float(b["minlon"]) + float(b["maxlon"])) / 2.0,
        )
    return None


def _in_bbox(lat: float, lng: float, corridor: Corridor) -> bool:
    lo_lat, lo_lng, hi_lat, hi_lng = corridor.bbox()
    return lo_lat <= lat <= hi_lat and lo_lng <= lng <= hi_lng


# --------------------------------------------------------------------------- #
# Paths
# --------------------------------------------------------------------------- #
def _osm_dir() -> str:
    return os.path.join(os.path.dirname(__file__), "data", "osm")


def _raw_dir() -> str:
    return os.path.join(_osm_dir(), "raw")


def _parquet_path() -> str:
    return os.path.join(_osm_dir(), "segments.parquet")


# --------------------------------------------------------------------------- #
# Overpass fetch (network) — only runs via `python -m training.osm`
# --------------------------------------------------------------------------- #
def _overpass_query(corridor: Corridor) -> str:
    """Build the Overpass QL for one corridor bbox.

    Fetches all `highway` ways in the box with tags + geometry. Overpass bbox
    order is (south, west, north, east) = (min_lat, min_lng, max_lat, max_lng).
    """
    min_lat, min_lng, max_lat, max_lng = corridor.bbox()
    return (
        f"[out:json][timeout:{OVERPASS_QL_TIMEOUT}];"
        f'way["highway"]({min_lat},{min_lng},{max_lat},{max_lng});'
        f"out tags geom;"
    )


def _looks_like_error_body(text: str) -> str | None:
    """Detect Overpass HTML/QL error payloads returned WITH HTTP 200.

    Returns an error message string if the body is an Overpass error page, else
    None. (Busy dispatcher / timeout errors come back as HTML, not JSON.)
    """
    head = text.lstrip()[:200].lower()
    if head.startswith("<?xml") or head.startswith("<!doctype") or head.startswith("<html"):
        # Extract the human-readable error if present.
        marker = "error"
        idx = text.lower().find(marker)
        if idx != -1:
            snippet = text[idx : idx + 200].replace("\n", " ")
            return f"Overpass returned an HTML error page: {snippet}"
        return "Overpass returned an HTML page instead of JSON (server busy?)"
    return None


def _fetch_corridor(session, corridor: Corridor) -> dict:
    """Fetch one corridor from Overpass with retries, backoff, and mirror failover.

    Returns the parsed Overpass JSON dict. Raises RuntimeError if every endpoint
    and retry is exhausted (caller decides whether to fall back to synthetic).
    """
    import requests  # local import so the module imports without requests present

    query = _overpass_query(corridor)
    last_err = "unknown error"

    for attempt in range(MAX_RETRIES):
        endpoint = OVERPASS_ENDPOINTS[attempt % len(OVERPASS_ENDPOINTS)]
        try:
            resp = session.post(
                endpoint,
                data={"data": query},
                headers={"User-Agent": USER_AGENT},
                timeout=HTTP_TIMEOUT,
            )
        except requests.RequestException as exc:
            last_err = f"network error via {endpoint}: {exc}"
            print(f"[osm]   {corridor.key}: {last_err} (attempt {attempt + 1}/{MAX_RETRIES})")
        else:
            # Rate limited / gateway busy → back off and retry (possibly another mirror).
            if resp.status_code in (429, 502, 503, 504):
                last_err = f"HTTP {resp.status_code} from {endpoint} (rate-limited/busy)"
                print(f"[osm]   {corridor.key}: {last_err} (attempt {attempt + 1}/{MAX_RETRIES})")
            elif resp.status_code != 200:
                last_err = f"HTTP {resp.status_code} from {endpoint}: {resp.text[:160]}"
                print(f"[osm]   {corridor.key}: {last_err} (attempt {attempt + 1}/{MAX_RETRIES})")
            else:
                body_err = _looks_like_error_body(resp.text)
                if body_err:
                    last_err = f"{body_err} (via {endpoint})"
                    print(f"[osm]   {corridor.key}: {last_err} (attempt {attempt + 1}/{MAX_RETRIES})")
                else:
                    try:
                        return resp.json()
                    except json.JSONDecodeError as exc:
                        last_err = f"invalid JSON from {endpoint}: {exc}"
                        print(f"[osm]   {corridor.key}: {last_err} (attempt {attempt + 1}/{MAX_RETRIES})")

        if attempt < MAX_RETRIES - 1:
            wait = BACKOFF_BASE * (2 ** attempt)
            print(f"[osm]   backing off {wait:.0f}s before retry ...")
            time.sleep(wait)

    raise RuntimeError(f"Overpass fetch failed for '{corridor.key}': {last_err}")


def _elements_to_network_rows(
    elements: list[dict],
    corridor: Corridor,
) -> list[dict]:
    """Convert Overpass way elements → ROAD-NETWORK-only rows for one corridor.

    Ways are clipped to the corridor bbox (Overpass returns ways that merely
    touch the box), non-drivable highways are dropped, and each surviving way's
    geometry midpoint + parsed road attributes become one row. Deduplicates on
    (corridor, way id).

    Black-spot proximity is INTENTIONALLY not computed or stored here — it is
    snapped from the current `blackspots.csv` in `load_segments`, so the cached
    parquet is pure road network and never goes stale when accident data changes.
    Returned rows carry exactly `PARQUET_COLUMNS`.
    """
    rows: list[dict] = []
    seen_ids: set[str] = set()
    for el in elements:
        if el.get("type") != "way":
            continue
        tags = el.get("tags") or {}
        road_type = _map_road_type(tags.get("highway"))
        if road_type is None:
            continue  # dropped (non-drivable / unknown highway class)

        point = _way_midpoint(el)
        if point is None:
            continue
        lat, lng = point
        if not _in_bbox(lat, lng, corridor):
            continue  # midpoint outside the corridor box → belongs to a neighbour

        way_id = el.get("id")
        seg_id = f"osm_{corridor.key}_{way_id}"
        if seg_id in seen_ids:
            continue
        seen_ids.add(seg_id)

        rows.append(
            {
                "seg_id": seg_id,
                "corridor": corridor.key,
                "lat": round(lat, 6),
                "lng": round(lng, 6),
                "road_type": road_type,
                "lanes": _parse_lanes(tags.get("lanes"), road_type),
                "speed_limit": _parse_speed(tags.get("maxspeed"), road_type),
                "junction": _parse_junction(tags),
            }
        )
    return rows


def fetch_and_write() -> dict[str, int]:
    """Fetch REAL OSM ways for every corridor, write parquet + raw JSON.

    NETWORK REQUIRED. This is the one-shot collector run by `python -m training.osm`.
    Returns {corridor_key: n_real_segments}. The committed parquet is what the
    offline Docker build / training pipeline then reads.

    The parquet holds ONLY road-network attributes (`PARQUET_COLUMNS`). Black-spot
    proximity is NOT baked in here — it is snapped from the current blackspots.csv
    in `load_segments`, so re-running `collect.py` never leaves this cache stale.
    """
    import pandas as pd
    import requests

    os.makedirs(_raw_dir(), exist_ok=True)

    session = requests.Session()
    all_rows: list[dict] = []
    per_corridor: dict[str, int] = {}

    for i, corridor in enumerate(CORRIDORS):
        print(f"[osm] fetching corridor {i + 1}/{len(CORRIDORS)}: {corridor.key} ({corridor.name})")
        data = _fetch_corridor(session, corridor)

        # Persist raw response for provenance / reproducibility.
        raw_path = os.path.join(_raw_dir(), f"{corridor.key}.json")
        with open(raw_path, "w", encoding="utf-8") as fh:
            json.dump(data, fh)
        elements = data.get("elements", [])

        rows = _elements_to_network_rows(elements, corridor)
        per_corridor[corridor.key] = len(rows)
        all_rows.extend(rows)
        print(
            f"[osm]   {corridor.key}: {len(elements)} raw ways → "
            f"{len(rows)} drivable segments"
        )

        if i < len(CORRIDORS) - 1:
            time.sleep(POLITE_DELAY)  # be polite to the free endpoint

    if not all_rows:
        raise RuntimeError(
            "Overpass returned zero usable segments across all corridors; "
            "refusing to write an empty parquet."
        )

    df = pd.DataFrame.from_records(all_rows, columns=PARQUET_COLUMNS)
    df = df.sort_values(["corridor", "seg_id"]).reset_index(drop=True)
    os.makedirs(_osm_dir(), exist_ok=True)
    df.to_parquet(_parquet_path(), index=False)
    print(f"[osm] wrote {len(df)} real segments (road-network attrs only) → {_parquet_path()}")

    total = len(all_rows)
    print(f"[osm] DONE. {total} real segments across {len(CORRIDORS)} corridors.")
    for key, n in per_corridor.items():
        flag = "" if n >= MIN_REAL_SEGMENTS else "  (below MIN_REAL_SEGMENTS → will be backfilled)"
        print(f"[osm]     {key}: {n} real{flag}")
    return per_corridor


# --------------------------------------------------------------------------- #
# Offline loader (used by the pipeline — reads the committed parquet, no network)
# --------------------------------------------------------------------------- #
def _load_real_segments(spots) -> list[Segment]:
    """Read committed real OSM segments (road-network attrs) and snap to `spots`.

    The parquet stores ONLY road geometry + attributes (`PARQUET_COLUMNS`). The two
    black-spot columns are (re)computed here from the CURRENT black-spot set via
    `snap_blackspot_features` — the byte-for-byte-identical snap the synthetic path
    uses — so the real OSM segments always reflect the current accident data with
    no manual re-snap step. Returns [] if the parquet is absent.

    Legacy parquets that still carry the two black-spot columns load fine: those
    stored columns are simply ignored and overwritten by the fresh snap.
    """
    path = _parquet_path()
    if not os.path.exists(path):
        return []
    import pandas as pd

    df = pd.read_parquet(path)
    segs: list[Segment] = []
    for rec in df.to_dict(orient="records"):
        lat = float(rec["lat"])
        lng = float(rec["lng"])
        dist, weight = snap_blackspot_features(lat, lng, spots)
        segs.append(
            Segment(
                seg_id=str(rec["seg_id"]),
                corridor=str(rec["corridor"]),
                lat=lat,
                lng=lng,
                road_type=str(rec["road_type"]),
                lanes=int(rec["lanes"]),
                speed_limit=int(rec["speed_limit"]),
                junction=int(rec["junction"]),
                distance_to_nearest_blackspot=dist,
                blackspot_weight=weight,
            )
        )
    return segs


def load_segments(seed: int = 42, verbose: bool = True) -> list[Segment]:
    """Return the pipeline's road segments: REAL OSM where available, synthetic filler elsewhere.

    Drop-in replacement for `synth.synthesize_segments(seed)`:
      * If `training/data/osm/segments.parquet` exists, use its real OSM segments.
      * For any corridor with fewer than MIN_REAL_SEGMENTS real segments (or none
        at all — e.g. parquet missing), append the seeded synthetic grid for that
        corridor (disclosed filler, doc 03 honesty rule).
      * If the parquet is entirely absent, this degrades to the pure-synthetic
        behaviour (identical to the old pipeline) so nothing breaks offline.

    Deterministic: same parquet + same blackspots.csv + same seed → same segment
    list every run. This is the SINGLE canonical load/feature path: it is the only
    thing that materializes segments (real OSM + synthetic filler) and it always
    snaps their black-spot columns to the CURRENT `blackspots.csv`, so `train.py`,
    `precompute.py`, and `export_seed.py` all reflect the current accident data
    with no manual re-snap step.
    """
    import random

    spots = load_blackspots()
    # Snap real OSM segments to the CURRENT black-spot set (parquet holds geometry
    # only), so appending a black spot is picked up here with no extra step.
    real = _load_real_segments(spots)
    real_by_corridor: dict[str, list[Segment]] = {}
    for s in real:
        real_by_corridor.setdefault(s.corridor, []).append(s)

    rng = random.Random(seed)  # single stream → matches synth.synthesize_segments order

    segments: list[Segment] = []
    n_real_total = 0
    n_synth_total = 0
    for corridor in CORRIDORS:
        real_here = real_by_corridor.get(corridor.key, [])
        # Always advance the RNG per corridor so synthetic filler for a given
        # corridor is identical whether or not earlier corridors had real data.
        synth_here = _segments_for_corridor(corridor, spots, rng)
        if len(real_here) >= MIN_REAL_SEGMENTS:
            segments.extend(real_here)
            n_real_total += len(real_here)
            if verbose:
                print(f"[osm] {corridor.key}: {len(real_here)} REAL segments")
        else:
            segments.extend(synth_here)
            n_synth_total += len(synth_here)
            if verbose:
                why = "no parquet / too few real ways" if not real_here else f"only {len(real_here)} real"
                print(f"[osm] {corridor.key}: {len(synth_here)} SYNTHETIC filler ({why})")

    if verbose:
        source = "real OSM parquet + synthetic filler" if real else "pure synthetic (no OSM parquet)"
        print(
            f"[osm] segments loaded: {n_real_total} real + {n_synth_total} synthetic "
            f"= {len(segments)} total  [{source}]"
        )
    return segments


# --------------------------------------------------------------------------- #
# CLI
# --------------------------------------------------------------------------- #
def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="training.osm",
        description="Fetch real OSM road segments for the Bengaluru corridors (one-shot).",
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="Don't fetch; just report what the committed parquet contains.",
    )
    args = parser.parse_args(argv)

    if args.check:
        segs = _load_real_segments(load_blackspots())
        print(f"[osm] committed parquet: {len(segs)} real segments at {_parquet_path()}")
        if segs:
            from collections import Counter

            by_corr = Counter(s.corridor for s in segs)
            for key, n in sorted(by_corr.items()):
                print(f"[osm]     {key}: {n}")
        return 0

    print("[osm] one-shot Overpass fetch for the 9 Bengaluru corridors ...")
    print(f"[osm] endpoints: {OVERPASS_ENDPOINTS}")
    try:
        fetch_and_write()
    except RuntimeError as exc:
        print(f"[osm] FETCH FAILED: {exc}", file=sys.stderr)
        print(
            "[osm] No parquet was written. Re-run in a NETWORKED environment:\n"
            "[osm]     python -m training.osm\n"
            "[osm] The pipeline still trains offline on synthetic filler until this succeeds.",
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
