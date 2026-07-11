"""SafePath AI — deterministic SEED EXPORT (training pipeline → Postgres CSVs).

Runs the same seeded (seed=42) pipeline that backs the model and heatmap, then
writes THREE CSVs whose columns EXACTLY match the Postgres schema in
`db/init.sql` so the backend can load them into Postgres on a fresh volume
(see `.claude/docs/08-detailed-design.md` §3 data storage, §4 schema).

The ai-service stays DB-FREE: this module only writes flat CSVs (stdlib `csv`,
UTF-8, proper quoting). It never talks to Postgres.

Outputs (default dir = env `SEED_OUT` or `/export`):

  black_spot.csv        columns match db.black_spot:
      id,name,area,corridor,lat,lng,accident_count,fatal,grievous,minor,
      danger_weight,cause,source
    One row per curated black spot (source column forced to "curated").
    `danger_weight` = BlackSpot.weight (severity-weighted danger, 0..1).
    `grievous` maps from the curated CSV's `serious` column.

  road_segment.csv      columns match db.road_segment:
      id,corridor,lat,lng,road_type,lanes,speed_limit,junction,
      distance_to_nearest_blackspot,blackspot_weight
    One row per synthesized segment (synth.py). `junction` as true/false.

  precomputed_risk.csv  columns match db.precomputed_risk:
      segment_id,time_bucket,risk_score,risk_level,factors,h3
    The MODEL's scored grid × time buckets — the SAME data that backs
    `/predict/heatmap` (per-segment, NOT H3-collapsed, so segment_id is a valid
    FK into road_segment). Scoring needs the trained model; if
    `models/risk-xgb.ubj` is missing we train it first. `factors` is the top
    SHAP-derived FactorCodes (same mapping the /predict endpoint uses) joined
    with ";" (avoids clashing with the CSV comma); `risk_level` = low|medium|high.

Column → schema mapping notes (kept deliberately explicit for reviewers):
  - black_spot.source is always "curated" (schema comment: source='curated' now).
  - black_spot.grievous ← curated `serious` (schema uses grievous/MoRTH naming).
  - precomputed_risk.segment_id ← Segment.seg_id  (FK → road_segment.id).

Deterministic: same seed (42) + same model → identical CSVs on every machine.

Run standalone:
    python -m training.export_seed --out <dir>     # default: $SEED_OUT or /export

Or let training.train call it automatically when $SEED_OUT is set (Docker build).
"""

from __future__ import annotations

import argparse
import csv
import os
import sys

# Heavy deps (numpy/xgboost/pandas) are imported lazily inside functions so that
# importing this module for py_compile / static checks stays dependency-free.

SEED = 42

# Time bucket → representative context, mirrored from precompute.py so the seed
# precomputed_risk rows line up with the heatmap tiles the model serves.
# (hour, weekday, weather, traffic)
_BUCKET_CONTEXTS = {
    "morning": (8, 1, "clear", "high"),
    "afternoon": (14, 1, "clear", "medium"),
    "evening": (18, 1, "clear", "high"),
    "night": (23, 1, "clear", "low"),
}

# How many top factor codes to record per precomputed row (matches /predict top-3).
_TOP_FACTORS = 3

# ---- CSV headers: EXACT db/init.sql column names + order (authoritative). ----
BLACK_SPOT_COLUMNS = [
    "id",
    "name",
    "area",
    "corridor",
    "lat",
    "lng",
    "accident_count",
    "fatal",
    "grievous",
    "minor",
    "danger_weight",
    "cause",
    "source",
]

ROAD_SEGMENT_COLUMNS = [
    "id",
    "corridor",
    "lat",
    "lng",
    "road_type",
    "lanes",
    "speed_limit",
    "junction",
    "distance_to_nearest_blackspot",
    "blackspot_weight",
]

PRECOMPUTED_RISK_COLUMNS = [
    "segment_id",
    "time_bucket",
    "risk_score",
    "risk_level",
    "factors",
    "h3",
]


def _models_dir() -> str:
    return os.path.normpath(os.path.join(os.path.dirname(__file__), "..", "models"))


def _model_path() -> str:
    return os.path.join(_models_dir(), "risk-xgb.ubj")


def default_out_dir() -> str:
    """Resolve the default export dir: $SEED_OUT, else /export."""
    return os.environ.get("SEED_OUT") or "/export"


# --------------------------------------------------------------------------- #
# Black spots → black_spot.csv
# --------------------------------------------------------------------------- #
def _blackspot_id(spot, index: int) -> str:
    """Stable id for a curated spot: corridor + zero-padded index.

    The curated CSV has no explicit id column, so we derive a deterministic one
    (same order every run) that is also a valid TEXT primary key.
    """
    return f"bs_{spot.corridor}_{index:02d}"


def build_black_spot_rows() -> list[dict]:
    """Rows for black_spot.csv (one per curated black spot)."""
    from .blackspots import load_blackspots

    spots = load_blackspots()
    rows: list[dict] = []
    for i, spot in enumerate(spots):
        rows.append(
            {
                "id": _blackspot_id(spot, i),
                "name": spot.area,
                "area": spot.area,
                "corridor": spot.corridor,
                "lat": spot.lat,
                "lng": spot.lng,
                "accident_count": spot.accident_count,
                "fatal": spot.fatal,
                # schema column is `grievous`; curated source calls it `serious`.
                "grievous": spot.serious,
                "minor": spot.minor,
                "danger_weight": round(spot.weight, 6),
                "cause": spot.cause,
                # schema comment: source='curated' now (real sources in Phase 7).
                "source": "curated",
            }
        )
    return rows


# --------------------------------------------------------------------------- #
# Segments → road_segment.csv
# --------------------------------------------------------------------------- #
def build_road_segment_rows() -> list:
    """Return (rows, segments): rows for road_segment.csv + the Segment objects."""
    from .osm import load_segments

    # Real OSM segments + disclosed synthetic filler (same set train.py used).
    segments = load_segments(seed=SEED, verbose=False)
    rows: list[dict] = []
    for seg in segments:
        rows.append(
            {
                "id": seg.seg_id,
                "corridor": seg.corridor,
                "lat": seg.lat,
                "lng": seg.lng,
                "road_type": seg.road_type,
                "lanes": seg.lanes,
                "speed_limit": seg.speed_limit,
                # BOOLEAN column → true/false literals.
                "junction": "true" if seg.junction else "false",
                "distance_to_nearest_blackspot": seg.distance_to_nearest_blackspot,
                "blackspot_weight": seg.blackspot_weight,
            }
        )
    return rows, segments


# --------------------------------------------------------------------------- #
# Model-scored grid × time buckets → precomputed_risk.csv
# --------------------------------------------------------------------------- #
def _load_or_train_model(feature_order_out: list):
    """Load models/risk-xgb.ubj; train the pipeline first if it is missing.

    Returns (model, feature_order).
    """
    import xgboost as xgb

    from .features import FEATURE_ORDER

    if not os.path.exists(_model_path()):
        print(f"[export_seed] model missing at {_model_path()}; training first ...")
        from .train import main as train_main

        rc = train_main()
        if rc != 0 or not os.path.exists(_model_path()):
            raise RuntimeError("training did not produce models/risk-xgb.ubj")

    model = xgb.XGBRegressor()
    model.load_model(_model_path())
    feature_order_out[:] = list(FEATURE_ORDER)
    return model, list(FEATURE_ORDER)


def _top_factor_codes(shap_row, feature_order, feature_row, nearest_cause=None, top_k=_TOP_FACTORS):
    """Rank features by +SHAP → FactorCodes via the shared `rank_factor_codes`.

    `shap_row` is the SHAP value array (or importance vector) for this row,
    aligned with `feature_order`; `nearest_cause` is the dominant cause of the
    segment's nearest curated black spot (for the hotspot refinement). Delegates
    to `training.factors.rank_factor_codes` — the SAME selection `/predict`
    (app/predict.py) and the heatmap precompute (training/precompute.py) use, so
    the seed CSV never drifts from the parquet. Returns an ordered, de-duped list
    of factor code strings (empty for a genuinely low-risk row).
    """
    from .factors import rank_factor_codes

    contribs = {feature_order[i]: float(shap_row[i]) for i in range(len(feature_order))}
    chosen = rank_factor_codes(contribs, feature_row, nearest_cause, top_k)
    return [code for code, _weight in chosen]


def build_precomputed_risk_rows() -> list[dict]:
    """Score every segment × time bucket with the model → precomputed_risk rows.

    Same segments (seeded synth) + same model as `/predict/heatmap`, but kept
    per-segment (NOT H3-collapsed) so `segment_id` is a valid FK.
    """
    import numpy as np

    from .blackspots import load_blackspots
    from .features import context_features, segment_static_dict
    from .label import level_for
    from .osm import load_segments
    from .precompute import _h3_index
    from .synth import nearest_blackspot

    feature_order: list[str] = []
    model, feature_order = _load_or_train_model(feature_order)

    # SHAP explainer for factor attribution; fall back to schema/gain importance.
    explainer = None
    fallback_importance = None
    try:
        import shap

        explainer = shap.TreeExplainer(model)
    except Exception as exc:  # pragma: no cover - shap fallback
        print(f"[export_seed] SHAP unavailable ({exc}); using gain importance for factors")
        booster = model.get_booster()
        gain = booster.get_score(importance_type="gain")
        fallback_importance = np.asarray(
            [float(gain.get(f"f{i}", 0.0)) for i in range(len(feature_order))],
            dtype=float,
        )

    segments = load_segments(seed=SEED, verbose=False)

    # Nearest black-spot cause per segment (bucket-independent) → same hotspot
    # refinement `/predict` and `precompute` apply, so the seed factors match.
    spots = load_blackspots()
    nearest_cause_by_seg = {
        seg.seg_id: nearest_blackspot(seg.lat, seg.lng, spots)[1].cause for seg in segments
    }

    rows: list[dict] = []
    for bucket, (hour, weekday, weather, traffic) in _BUCKET_CONTEXTS.items():
        ts = f"2026-07-0{weekday + 1}T{hour:02d}:00:00+05:30"
        ctx = context_features(ts, weather, traffic)

        feature_rows: list[dict] = []
        vectors: list[list[float]] = []
        for seg in segments:
            stat = segment_static_dict(seg)
            row = {**stat, **ctx}
            feature_rows.append(row)
            vectors.append([float(row[name]) for name in feature_order])

        arr = np.asarray(vectors, dtype=float)
        preds = model.predict(arr)

        if explainer is not None:
            shap_values = explainer.shap_values(arr)
        else:
            # Broadcast the fallback importance to every row (stable ranking).
            shap_values = np.tile(fallback_importance, (len(segments), 1))

        for i, seg in enumerate(segments):
            score = float(max(0.0, min(10.0, preds[i])))
            score = round(score, 1)
            codes = _top_factor_codes(
                shap_values[i],
                feature_order,
                feature_rows[i],
                nearest_cause_by_seg.get(seg.seg_id),
            )
            rows.append(
                {
                    "segment_id": seg.seg_id,
                    "time_bucket": bucket,
                    "risk_score": score,
                    "risk_level": level_for(score),
                    # ";"-joined factor codes → survives CSV comma cleanly.
                    "factors": ";".join(codes),
                    "h3": _h3_index(seg.lat, seg.lng),
                }
            )
    return rows


# --------------------------------------------------------------------------- #
# Writer
# --------------------------------------------------------------------------- #
def _write_csv(path: str, columns: list[str], rows: list[dict]) -> None:
    """Write rows to `path` with a header, using csv stdlib (proper quoting)."""
    with open(path, "w", encoding="utf-8", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=columns, extrasaction="raise")
        writer.writeheader()
        writer.writerows(rows)


def export_seed(out_dir: str | None = None) -> dict[str, int]:
    """Run the pipeline and write the three seed CSVs. Returns {file: row_count}."""
    out = out_dir or default_out_dir()
    os.makedirs(out, exist_ok=True)

    print(f"[export_seed] exporting seed CSVs to {out} ...")

    black_spot_rows = build_black_spot_rows()
    road_segment_rows, _segments = build_road_segment_rows()
    precomputed_rows = build_precomputed_risk_rows()

    files = {
        "black_spot.csv": (BLACK_SPOT_COLUMNS, black_spot_rows),
        "road_segment.csv": (ROAD_SEGMENT_COLUMNS, road_segment_rows),
        "precomputed_risk.csv": (PRECOMPUTED_RISK_COLUMNS, precomputed_rows),
    }

    counts: dict[str, int] = {}
    for name, (columns, rows) in files.items():
        path = os.path.join(out, name)
        _write_csv(path, columns, rows)
        counts[name] = len(rows)
        print(f"[export_seed] wrote {path} ({len(rows)} rows)")

    return counts


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        prog="training.export_seed",
        description="Export deterministic seed CSVs matching db/init.sql.",
    )
    parser.add_argument(
        "--out",
        default=default_out_dir(),
        help="Output directory (default: $SEED_OUT or /export).",
    )
    args = parser.parse_args(argv)

    export_seed(args.out)
    print("[export_seed] DONE.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
