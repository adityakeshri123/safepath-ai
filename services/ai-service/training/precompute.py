"""SafePath AI — precompute segment × time-bucket risk tiles for the heatmap.

Scores every synthesized segment across a representative context for each
time-of-day bucket, assigns each to an H3 cell, and writes
`models/precomputed_risk.parquet`. The FastAPI `/predict/heatmap` endpoint serves
straight from this file (bbox + time-bucket filter) — the fast map path.

Columns: h3, lat, lng, corridor, time_bucket, riskScore, riskLevel.

Deterministic: same segments (seeded synth) + same model → same tiles.
"""

from __future__ import annotations

import os

# H3 resolution for the heatmap overlay (~8 covers ~0.7 km² hexes; good city zoom).
H3_RESOLUTION = 8

# Representative context per time bucket for precompute (weather/traffic priors).
# (hour, weekday, weather, traffic)
_BUCKET_CONTEXTS = {
    "morning": (8, 1, "clear", "high"),
    "afternoon": (14, 1, "clear", "medium"),
    "evening": (18, 1, "clear", "high"),
    "night": (23, 1, "clear", "low"),
}


def _models_dir() -> str:
    return os.path.join(os.path.dirname(__file__), "..", "models")


def _h3_index(lat: float, lng: float, res: int = H3_RESOLUTION) -> str:
    """H3 cell for (lat, lng). Falls back to a stable pseudo-index if h3 is absent."""
    try:
        import h3

        # h3 v4 API
        if hasattr(h3, "latlng_to_cell"):
            return h3.latlng_to_cell(lat, lng, res)
        # h3 v3 API
        return h3.geo_to_h3(lat, lng, res)  # type: ignore[attr-defined]
    except Exception:  # pragma: no cover - h3 fallback
        import hashlib

        key = f"{round(lat, 4)}:{round(lng, 4)}:{res}"
        digest = hashlib.sha256(key.encode()).hexdigest()
        return f"8c{int(digest, 16) % (16 ** 13):013x}"


def precompute_and_write(model, feature_order) -> int:
    """Score segments × time buckets with `model` and write the parquet. Returns row count."""
    import numpy as np
    import pandas as pd

    from .features import context_features, segment_static_dict
    from .label import level_for
    from .osm import load_segments

    # Match train.py: real OSM segments + disclosed synthetic filler.
    segments = load_segments(seed=42, verbose=False)

    rows: list[dict] = []
    for bucket, (hour, weekday, weather, traffic) in _BUCKET_CONTEXTS.items():
        ts = f"2026-07-0{weekday + 1}T{hour:02d}:00:00+05:30"
        ctx = context_features(ts, weather, traffic)
        feats = []
        meta = []
        for seg in segments:
            stat = segment_static_dict(seg)
            row = {**stat, **ctx}
            feats.append([float(row[name]) for name in feature_order])
            meta.append(seg)
        preds = model.predict(np.asarray(feats, dtype=float))
        for seg, score in zip(meta, preds):
            s = float(max(0.0, min(10.0, score)))
            rows.append(
                {
                    "h3": _h3_index(seg.lat, seg.lng),
                    "lat": seg.lat,
                    "lng": seg.lng,
                    "corridor": seg.corridor,
                    "time_bucket": bucket,
                    "riskScore": round(s, 1),
                    "riskLevel": level_for(s),
                }
            )

    df = pd.DataFrame.from_records(rows)

    # Collapse duplicate segments sharing an H3 cell per bucket → max risk (the
    # heatmap should show the worst risk in a cell).
    df = (
        df.sort_values("riskScore", ascending=False)
        .groupby(["h3", "time_bucket"], as_index=False)
        .first()
    )

    models_dir = _models_dir()
    os.makedirs(models_dir, exist_ok=True)
    out_path = os.path.join(models_dir, "precomputed_risk.parquet")
    try:
        df.to_parquet(out_path, index=False)
    except Exception as exc:  # pragma: no cover - pyarrow fallback
        out_path = os.path.join(models_dir, "precomputed_risk.json")
        df.to_json(out_path, orient="records")
        print(f"[precompute] parquet unavailable ({exc}); wrote {out_path}")
    return len(df)
