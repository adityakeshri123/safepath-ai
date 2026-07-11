"""SafePath AI — precompute segment × time-bucket risk tiles for the heatmap.

Scores every synthesized segment across a representative context for each
time-of-day bucket, assigns each to an H3 cell, and writes
`models/precomputed_risk.parquet`. The FastAPI `/predict/heatmap` endpoint serves
straight from this file (bbox + time-bucket filter) — the fast map path.

Columns: h3, lat, lng, corridor, time_bucket, riskScore, riskLevel, factors.

`factors` is a ";"-joined string of the top-3 FactorCodes for the cell (empty for
a genuinely low-risk cell), computed with the SAME `training.factors.rank_factor_codes`
logic that `/predict` and the Postgres seed export use, so the heatmap tiles, the
`/predict` response, and the DB never disagree on a point's factors. The string form
mirrors `db/seed/precomputed_risk.csv` (`accident_blackspot;high_traffic`) and is
parsed back to a `list[FactorCode]` by `app/predict.py::heatmap_cells`.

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

    from .blackspots import load_blackspots
    from .factors import rank_factor_codes
    from .features import context_features, segment_static_dict
    from .label import level_for
    from .osm import load_segments
    from .synth import nearest_blackspot

    # Match train.py: real OSM segments + disclosed synthetic filler.
    segments = load_segments(seed=42, verbose=False)
    spots = load_blackspots()

    # Nearest black-spot cause per segment (bucket-independent) → lets the shared
    # `rank_factor_codes` refine a hotspot with its dominant cause, exactly as
    # `/predict` does. `nearest_blackspot` picks the same spot that produced the
    # segment's snapped `distance_to_nearest_blackspot`.
    nearest_cause_by_seg = {
        seg.seg_id: nearest_blackspot(seg.lat, seg.lng, spots)[1].cause for seg in segments
    }

    # SHAP explainer for factor attribution (same approach as export_seed); fall
    # back to broadcast gain importance so factors still rank if shap is missing.
    explainer = None
    fallback_importance = None
    try:
        import shap

        explainer = shap.TreeExplainer(model)
    except Exception as exc:  # pragma: no cover - shap fallback
        print(f"[precompute] SHAP unavailable ({exc}); using gain importance for factors")
        booster = model.get_booster()
        gain = booster.get_score(importance_type="gain")
        fallback_importance = np.asarray(
            [float(gain.get(f"f{i}", 0.0)) for i in range(len(feature_order))],
            dtype=float,
        )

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
            shap_values = np.tile(fallback_importance, (len(segments), 1))

        for i, seg in enumerate(segments):
            # Round FIRST, then band, so the stored riskScore and riskLevel never
            # disagree at a band boundary (e.g. 3.96 -> 4.0 must read "high", not
            # "medium"). Mirrors export_seed's round-then-level_for ordering.
            s = round(float(max(0.0, min(10.0, preds[i]))), 1)
            contribs = {
                feature_order[j]: float(shap_values[i][j]) for j in range(len(feature_order))
            }
            chosen = rank_factor_codes(
                contribs, feature_rows[i], nearest_cause_by_seg.get(seg.seg_id)
            )
            rows.append(
                {
                    "h3": _h3_index(seg.lat, seg.lng),
                    "lat": seg.lat,
                    "lng": seg.lng,
                    "corridor": seg.corridor,
                    "time_bucket": bucket,
                    "riskScore": s,
                    "riskLevel": level_for(s),
                    # ";"-joined top-3 factor codes (mirrors db/seed CSV); empty
                    # string for a genuinely low-risk cell.
                    "factors": ";".join(code for code, _w in chosen),
                }
            )

    df = pd.DataFrame.from_records(rows)

    # Collapse duplicate segments sharing an H3 cell per bucket → max risk (the
    # heatmap should show the worst risk in a cell). The `.first()` after the
    # descending-riskScore sort keeps the winning segment's `factors` too, so the
    # cell's factors describe the same segment its score came from.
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
