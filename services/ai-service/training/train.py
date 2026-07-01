"""SafePath AI — model training entrypoint (Phase 0 placeholder).

This is a RUNNABLE placeholder. It documents and stubs the reproducible pipeline
from `.claude/docs/07-risk-engine.md`; no data or model work happens yet.

Reproducible pipeline (each step becomes its own runnable script under training/):
    collect.py     build accidents.csv (curate real black spots + optional Gemini
                   news extraction). Columns: lat, lng, area, accident_count,
                   severity, cause, time_of_day, source.
    osm.py         fetch OSM road segments for the corridor bounding boxes
                   (OSMnx / Overpass) -> segments.parquet.
    features.py    snap accidents -> segments; engineer static + dynamic features.
    label.py       derive the 0-10 risk target (frequency x severity x context).
    synth.py       generate labeled synthetic segments to fill sparse areas
                   (disclosed as synthetic — honesty rule).
    train.py       train XGBoost + SHAP, evaluate with a GEOGRAPHIC hold-out
                   -> models/risk-xgb.ubj, models/feature_schema.json,
                      models/metrics.json.
    precompute.py  score every segment x time-bucket
                   -> models/precomputed_risk.parquet (fast heatmap path).

Run:
    python -m training.train
"""

from __future__ import annotations

import sys


def main() -> int:
    print(
        "TODO Phase 1: data collection -> feature engineering -> "
        "XGBoost train -> export artifact"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
