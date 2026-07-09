"""SafePath AI — REAL accident-data collection (Phase 7, tasks 1 & 3).

Appends real, geotagged Bengaluru accident rows to
`training/data/blackspots.csv`, keeping the SAME schema the curated core uses so
`blackspots.py` / `features.py` / the whole pipeline stay unchanged. Two inputs:

  * ``--gov``  (default): government / open accident data. We ingest the
    **Bengaluru Traffic Police (BTP) station-wise crash counts** published on the
    OpenCity urban-data portal (a CKAN mirror of BTP's open data). This is a REAL,
    keyless, downloadable CSV of per-police-station fatal / non-fatal / total
    crash counts. It is *geotagged by jurisdiction* (station), not per-incident —
    we honestly map each BTP station that lies inside one of our 9 corridors
    (`corridors.py`) to that corridor's black-spot centroid and derive a
    fatal / serious / minor mix from the real fatal + non-fatal counts. Stations
    outside every corridor are dropped (Bengaluru-only + corridor-clip rule).

  * ``--news <file>``: run the SAME Gemini extraction used by the FastAPI
    ``POST /extract/news`` endpoint (`app/news_extract.py`) over a file of news
    article texts and append the structured records as ``source=news`` rows. If
    ``GEMINI_API_KEY`` is unset this path is skipped with a clear message (the
    gov path still runs).

Honesty rules (docs 03, 07):
  * No fabrication. If a live source can't be reached we log the EXACT dataset +
    URL we targeted and write NOTHING. `--gov` caches the raw download under
    `training/data/gov/` for provenance ("collect once, commit").
  * Dedup against existing rows (same corridor + coords within a small radius) so
    re-running is idempotent and gov rows don't shadow the curated core.
  * We log real-vs-curated counts at the end.

CLI:
    python -m training.collect                 # gov ingest (default)
    python -m training.collect --gov           # explicit gov ingest
    python -m training.collect --news news.txt # Gemini news extraction
    python -m training.collect --gov --news news.txt
    python -m training.collect --dry-run       # fetch + report, don't write
"""

from __future__ import annotations

import argparse
import csv
import os
import sys
from dataclasses import dataclass

from .corridors import CORRIDOR_BY_KEY, Corridor, haversine_m

# --------------------------------------------------------------------------- #
# Paths
# --------------------------------------------------------------------------- #
_HERE = os.path.dirname(__file__)
_BLACKSPOTS_CSV = os.path.join(_HERE, "data", "blackspots.csv")
_GOV_DIR = os.path.join(_HERE, "data", "gov")

# Existing header (kept identical to blackspots.csv — do NOT change the schema).
_FIELDS = [
    "lat", "lng", "area", "corridor", "accident_count",
    "fatal", "serious", "minor", "cause", "time_of_day", "source",
]

# Dedup radius: a new gov/news point within this distance of an existing row in
# the SAME corridor is treated as a duplicate of a known black spot.
_DEDUP_RADIUS_M = 350.0


# --------------------------------------------------------------------------- #
# Government / open-data source: BTP station-wise crashes (OpenCity CKAN mirror)
# --------------------------------------------------------------------------- #
# Real, keyless CSV: "Station-wise Total Crashes and Fatal Crashes 2024",
# dataset `bengaluru-road-crashes-data`, published by Bengaluru Traffic Police
# on https://data.opencity.in . Columns:
#   Zone, Sub-division, Station, 2024-Non Fatal, 2024-Fatal crashes, 2024-Total crashes
GOV_SOURCE_NAME = "Bengaluru Traffic Police — Station-wise Total & Fatal Crashes 2024 (OpenCity)"
GOV_SOURCE_URL = (
    "https://data.opencity.in/dataset/94e986d6-7836-4a8e-aa3f-273bee4ea795/"
    "resource/e59bc255-7b94-49df-b934-9b40fb2cc741/download/"
    "74e645e3-85d2-4d81-a133-4f346f87fdd6.csv"
)
GOV_RAW_FILENAME = "btp_station_wise_crashes_2024.csv"

# DATA_GOV_IN_API_KEY is read from env only if present (blank in this repo). The
# OpenCity source above is fully keyless, so we prefer it. Kept for provenance.
DATA_GOV_IN_API_KEY = (os.getenv("DATA_GOV_IN_API_KEY") or "").strip()

# Map the BTP station names that fall inside our 9 corridors → corridor key.
# Only stations whose jurisdiction overlaps a corridor bbox are kept; everything
# else in the citywide list is dropped (Bengaluru corridor-clip rule). Each
# station is honestly attributed to its corridor's known black-spot location.
_STATION_TO_CORRIDOR: dict[str, str] = {
    "hsr layout": "hsr_layout",
    "electronic city": "electronic_city",
    "bellanduru": "bellandur_orr",
    "k r puram": "kr_puram_orr",
    "hebbala": "hebbal_orr",
    "madivala": "silk_board_orr",     # Madivala PS jurisdiction covers Silk Board Jn
    "mahadevapura": "marathahalli",   # Mahadevapura PS covers the Marathahalli/ORR stretch
    "whitefield": "marathahalli",     # Whitefield PS abuts the Marathahalli ORR corridor
}


@dataclass(frozen=True)
class GovRow:
    """A parsed, corridor-mapped government accident record."""

    corridor: str
    station: str
    non_fatal: int
    fatal: int
    total: int


def _gov_dir() -> str:
    os.makedirs(_GOV_DIR, exist_ok=True)
    return _GOV_DIR


def _download_gov_csv(url: str) -> str | None:
    """Fetch the gov CSV to the raw cache. Returns the local path, or None.

    Uses the same lightweight `requests` client as osm.py. If DATA_GOV_IN_API_KEY
    is present it's attached as a query param (harmless for the keyless OpenCity
    mirror; useful if the URL is later swapped for a data.gov.in resource API).
    """
    try:
        import requests
    except Exception as exc:  # pragma: no cover - requests is a pinned dep
        print(f"[collect] requests not available: {exc}", file=sys.stderr)
        return None

    params = {}
    if DATA_GOV_IN_API_KEY:
        params["api-key"] = DATA_GOV_IN_API_KEY

    try:
        resp = requests.get(url, params=params or None, timeout=60)
        resp.raise_for_status()
    except Exception as exc:
        print(f"[collect] gov download FAILED: {exc}", file=sys.stderr)
        return None

    if not resp.content or len(resp.content) < 32:
        print("[collect] gov download returned an empty / tiny body", file=sys.stderr)
        return None

    raw_path = os.path.join(_gov_dir(), GOV_RAW_FILENAME)
    with open(raw_path, "wb") as fh:
        fh.write(resp.content)
    print(f"[collect] cached raw gov CSV → {raw_path} ({len(resp.content)} bytes)")
    return raw_path


def _int(value: str) -> int:
    """Parse an int that may carry thousands separators / stray whitespace."""
    v = (value or "").strip().replace(",", "").replace('"', "")
    if not v or not v.lstrip("-").isdigit():
        return 0
    return int(v)


def _parse_gov_csv(path: str) -> list[GovRow]:
    """Parse the BTP station-wise CSV → corridor-mapped rows (aggregate totals).

    Rolls up multiple stations that map to the same corridor. Skips the running
    "Total" rows and any station outside our corridors.
    """
    by_corridor: dict[str, dict[str, int]] = {}
    kept_stations: dict[str, list[str]] = {}
    with open(path, "r", encoding="utf-8-sig", newline="") as fh:
        reader = csv.DictReader(fh)
        # Column names in the real file (kept resilient to minor header drift).
        for row in reader:
            station = (row.get("Station") or "").strip()
            if not station or station.lower().endswith("total") or station.lower() == "total":
                continue
            key = _STATION_TO_CORRIDOR.get(station.lower())
            if key is None:
                continue
            non_fatal = _int(row.get("2024-Non Fatal", ""))
            fatal = _int(row.get("2024-Fatal crashes", ""))
            total = _int(row.get("2024-Total crashes", "")) or (non_fatal + fatal)
            acc = by_corridor.setdefault(key, {"non_fatal": 0, "fatal": 0, "total": 0})
            acc["non_fatal"] += non_fatal
            acc["fatal"] += fatal
            acc["total"] += total
            kept_stations.setdefault(key, []).append(station)

    out: list[GovRow] = []
    for key, acc in by_corridor.items():
        out.append(
            GovRow(
                corridor=key,
                station=", ".join(sorted(set(kept_stations[key]))),
                non_fatal=acc["non_fatal"],
                fatal=acc["fatal"],
                total=acc["total"],
            )
        )
    return out


def _corridor_centroid(c: Corridor) -> tuple[float, float]:
    return ((c.min_lat + c.max_lat) / 2, (c.min_lng + c.max_lng) / 2)


def _gov_row_to_blackspot(gov: GovRow) -> dict | None:
    """Convert an aggregated GovRow → a blackspots.csv row dict (source=gov).

    Places the point at the corridor centroid (jurisdiction-level geotag — we do
    NOT invent a spurious per-incident coordinate). The real fatal count maps
    straight to `fatal`; the real non-fatal count is split serious/minor 40/60
    (a transparent, documented proxy — BTP only publishes fatal vs non-fatal).
    """
    c = CORRIDOR_BY_KEY.get(gov.corridor)
    if c is None:
        return None
    lat, lng = _corridor_centroid(c)
    fatal = gov.fatal
    serious = round(gov.non_fatal * 0.40)
    minor = gov.non_fatal - serious
    return {
        "lat": round(lat, 6),
        "lng": round(lng, 6),
        "area": f"{c.name} (BTP {gov.station} PS jurisdiction)",
        "corridor": gov.corridor,
        "accident_count": gov.total,
        "fatal": fatal,
        "serious": serious,
        "minor": minor,
        "cause": "reported_crashes",
        "time_of_day": "allday",
        "source": "gov",
    }


# --------------------------------------------------------------------------- #
# blackspots.csv read / dedup / append
# --------------------------------------------------------------------------- #
def _read_existing_rows() -> list[dict]:
    """Read existing data rows (skips `#` comment lines). Empty list if absent."""
    if not os.path.exists(_BLACKSPOTS_CSV):
        return []
    with open(_BLACKSPOTS_CSV, "r", encoding="utf-8", newline="") as fh:
        rows = (line for line in fh if not line.lstrip().startswith("#"))
        return list(csv.DictReader(rows))


def _is_duplicate(new_row: dict, existing: list[dict]) -> bool:
    """True if `new_row` is within _DEDUP_RADIUS_M of an existing row in the
    same corridor (idempotent re-runs; gov points shouldn't shadow curated)."""
    nlat, nlng = float(new_row["lat"]), float(new_row["lng"])
    ncorr = new_row["corridor"]
    for row in existing:
        if row.get("corridor") != ncorr:
            continue
        try:
            d = haversine_m(nlat, nlng, float(row["lat"]), float(row["lng"]))
        except (TypeError, ValueError):
            continue
        if d <= _DEDUP_RADIUS_M:
            return True
    return False


def _append_rows(new_rows: list[dict]) -> None:
    """Append rows to blackspots.csv (no header — the file already has one)."""
    with open(_BLACKSPOTS_CSV, "a", encoding="utf-8", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=_FIELDS)
        for row in new_rows:
            writer.writerow({k: row.get(k, "") for k in _FIELDS})


def _source_counts(rows: list[dict]) -> dict[str, int]:
    counts: dict[str, int] = {}
    for row in rows:
        src = (row.get("source") or "").strip()
        # Group curated provenance tags (btp_blackspot/morth_blackspot/news_report)
        # under "curated"; keep our new gov/news tags explicit.
        bucket = src if src in ("gov", "news") else "curated"
        counts[bucket] = counts.get(bucket, 0) + 1
    return counts


# --------------------------------------------------------------------------- #
# Collectors
# --------------------------------------------------------------------------- #
def collect_gov(dry_run: bool = False) -> list[dict]:
    """Ingest the BTP station-wise gov source → new source=gov rows (deduped)."""
    print(f"[collect] gov source: {GOV_SOURCE_NAME}")
    print(f"[collect] gov URL:    {GOV_SOURCE_URL}")
    if DATA_GOV_IN_API_KEY:
        print("[collect] DATA_GOV_IN_API_KEY present (attached as query param).")
    else:
        print("[collect] DATA_GOV_IN_API_KEY blank — using the keyless OpenCity mirror.")

    path = _download_gov_csv(GOV_SOURCE_URL)
    if path is None:
        print(
            "[collect] NO usable gov rows: could not download the source above.\n"
            "[collect] Re-run in a NETWORKED environment. Nothing was written.",
            file=sys.stderr,
        )
        return []

    gov_rows = _parse_gov_csv(path)
    if not gov_rows:
        print(
            "[collect] NO usable gov rows: the CSV downloaded but no BTP station\n"
            "[collect] mapped into a corridor (header drift or empty file?).",
            file=sys.stderr,
        )
        return []

    print(f"[collect] parsed {len(gov_rows)} corridor-mapped gov aggregates:")
    for g in sorted(gov_rows, key=lambda r: r.corridor):
        print(
            f"[collect]     {g.corridor:16s} total={g.total:4d} fatal={g.fatal:3d} "
            f"nonfatal={g.non_fatal:4d}  [{g.station}]"
        )

    existing = _read_existing_rows()
    candidates = [r for g in gov_rows if (r := _gov_row_to_blackspot(g)) is not None]
    kept = [r for r in candidates if not _is_duplicate(r, existing)]
    skipped = len(candidates) - len(kept)
    if skipped:
        print(f"[collect] {skipped} gov row(s) skipped as duplicates of existing rows.")

    if not kept:
        print("[collect] all gov rows already present — nothing new to append.")
        return []

    if dry_run:
        print(f"[collect] DRY RUN: would append {len(kept)} gov row(s).")
        return kept

    _append_rows(kept)
    print(f"[collect] appended {len(kept)} source=gov row(s) to blackspots.csv")
    return kept


def collect_news(news_file: str, dry_run: bool = False) -> list[dict]:
    """Extract accident records from a file of article texts (source=news)."""
    # Import here so the gov path never depends on the Gemini SDK.
    import app.news_extract as news_extract

    if not news_extract.is_enabled():
        print(
            f"[collect] news path SKIPPED — {news_extract.disabled_reason()}",
            file=sys.stderr,
        )
        return []

    if not os.path.exists(news_file):
        print(f"[collect] news file not found: {news_file}", file=sys.stderr)
        return []

    with open(news_file, "r", encoding="utf-8") as fh:
        content = fh.read()

    # Articles are separated by blank lines (a `---` line also splits). Each block
    # is sent to Gemini independently so multi-article files work.
    blocks = _split_articles(content)
    print(f"[collect] news: {len(blocks)} article block(s) to extract from {news_file}")

    existing = _read_existing_rows()
    new_rows: list[dict] = []
    seen_new: list[dict] = []
    for i, block in enumerate(blocks, 1):
        try:
            records = news_extract.extract_records(block)
        except Exception as exc:
            print(f"[collect] news block {i}: extraction error ({exc}); skipping", file=sys.stderr)
            continue
        print(f"[collect] news block {i}: {len(records)} record(s) extracted")
        for rec in records:
            row = _news_record_to_blackspot(rec)
            if _is_duplicate(row, existing) or _is_duplicate(row, seen_new):
                continue
            new_rows.append(row)
            seen_new.append(row)

    if not new_rows:
        print("[collect] news: no new (non-duplicate) records to append.")
        return []

    if dry_run:
        print(f"[collect] DRY RUN: would append {len(new_rows)} news row(s).")
        return new_rows

    _append_rows(new_rows)
    print(f"[collect] appended {len(new_rows)} source=news row(s) to blackspots.csv")
    return new_rows


def _split_articles(content: str) -> list[str]:
    """Split a text file into article blocks on blank lines / `---` separators."""
    raw_blocks: list[str] = []
    current: list[str] = []
    for line in content.splitlines():
        if line.strip() in ("", "---"):
            if current:
                raw_blocks.append("\n".join(current).strip())
                current = []
        else:
            current.append(line)
    if current:
        raw_blocks.append("\n".join(current).strip())
    return [b for b in raw_blocks if b]


def _news_record_to_blackspot(rec) -> dict:
    """Map an ExtractedRecord → a blackspots.csv row dict (source=news).

    Severity → the one-hot fatal/serious/minor columns (a news item is a single
    reported incident). accident_count = 1 (one reported crash).
    """
    fatal = 1 if rec.severity == "fatal" else 0
    serious = 1 if rec.severity == "serious" else 0
    minor = 1 if rec.severity == "minor" else 0
    return {
        "lat": round(rec.lat, 6),
        "lng": round(rec.lng, 6),
        "area": rec.area,
        "corridor": rec.corridor,
        "accident_count": 1,
        "fatal": fatal,
        "serious": serious,
        "minor": minor,
        "cause": rec.cause,
        "time_of_day": rec.time_of_day,
        "source": "news",
    }


# --------------------------------------------------------------------------- #
# CLI
# --------------------------------------------------------------------------- #
def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="training.collect",
        description="Collect REAL Bengaluru accident data (gov open data + Gemini news).",
    )
    parser.add_argument("--gov", action="store_true", help="Ingest the BTP gov open-data source.")
    parser.add_argument(
        "--news", metavar="FILE",
        help="Extract source=news rows from a file of article texts (needs GEMINI_API_KEY).",
    )
    parser.add_argument(
        "--dry-run", action="store_true",
        help="Fetch + report but do NOT write to blackspots.csv.",
    )
    args = parser.parse_args(argv)

    # Default (no flags) = gov ingest, matching the pipeline's `collect` step.
    run_gov = args.gov or not args.news

    appended: list[dict] = []
    if run_gov:
        appended += collect_gov(dry_run=args.dry_run)
    if args.news:
        appended += collect_news(args.news, dry_run=args.dry_run)

    # Report final real-vs-curated counts.
    final_rows = _read_existing_rows()
    counts = _source_counts(final_rows)
    total = sum(counts.values())
    print(
        "[collect] blackspots.csv now: "
        + ", ".join(f"{k}={v}" for k, v in sorted(counts.items()))
        + f"  (total={total})"
    )
    print(f"[collect] this run appended {len(appended)} new row(s).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
