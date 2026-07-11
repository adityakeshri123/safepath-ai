"""SafePath AI — model training entrypoint (Phase 1, REAL pipeline).

Runs the whole reproducible pipeline and writes all artifacts:

    synth   → segments across the demo corridors (grid + jitter, static features)
    features/label → training table (static + dynamic features, 0-10 target)
    train   → XGBoost regressor + SHAP + GEOGRAPHIC hold-out eval
    export  → models/risk-xgb.ubj, feature_schema.json, metrics.json
    precompute → models/precomputed_risk.parquet (segment × time-bucket tiles)
    seed export (optional) → db/seed CSVs when $SEED_OUT is set (see export_seed.py)

Everything is seeded (numpy + XGBoost + python `random`) so re-running produces
identical artifacts. No network is used.

When the `SEED_OUT` env var is set, the run ALSO writes the Postgres seed CSVs
(black_spot / road_segment / precomputed_risk) via `training.export_seed`, so a
Docker build can bake them out. `export_seed` is also runnable on its own:
`python -m training.export_seed --out <dir>`.

Run:
    python -m training.train
"""

from __future__ import annotations

import json
import os
import sys
from datetime import datetime, timezone

# Heavy deps are imported lazily inside main() so that importing this module for
# py_compile / static checks does not require xgboost/pandas to be installed.

SEED = 42

# Corridor held out from training to prove geographic generalization (doc 03).
HOLDOUT_CORRIDOR = "electronic_city"

# Time buckets and representative context used to expand each segment into rows.
# We sample a spread of (time_bucket, weather, traffic) so the model sees the
# full dynamic range during training.
_TRAIN_CONTEXTS = [
    # (hour, weekday, weather, traffic)
    (8, 0, "clear", "high"),      # weekday morning rush, clear
    (14, 2, "clear", "medium"),   # weekday afternoon
    (18, 4, "rain", "high"),      # weekday evening, rain
    (22, 5, "clear", "low"),      # weekend night
    (23, 2, "fog", "medium"),     # weekday late night, fog
    (19, 6, "cloudy", "high"),    # weekend evening
]


def _models_dir() -> str:
    return os.path.join(os.path.dirname(__file__), "..", "models")


def _iso_ts(dt: datetime) -> str:
    return dt.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def build_training_table():
    """Build the (X, y, corridor, rows) training table as a pandas DataFrame."""
    import pandas as pd

    from .features import (
        FEATURE_ORDER,
        context_features,
        segment_static_dict,
    )
    from .label import risk_score
    from .osm import load_segments

    # Real OSM segments where the committed parquet has them, seeded synthetic
    # filler elsewhere (both are `synth.Segment`, so the table shape is identical).
    segments = load_segments(seed=SEED)

    records: list[dict] = []
    for seg in segments:
        stat = segment_static_dict(seg)
        for (hour, weekday, weather, traffic) in _TRAIN_CONTEXTS:
            ts = f"2026-07-0{(weekday % 7) + 1}T{hour:02d}:00:00+05:30"
            ctx = context_features(ts, weather, traffic)
            row = {**stat, **ctx}
            row_ordered = {name: row[name] for name in FEATURE_ORDER}
            target = risk_score(row_ordered)
            rec = {**row_ordered, "corridor": seg.corridor, "target": target}
            records.append(rec)

    df = pd.DataFrame.from_records(records)
    return df, FEATURE_ORDER


def main() -> int:
    import numpy as np
    import xgboost as xgb
    from sklearn.metrics import (
        mean_absolute_error,
        mean_squared_error,
        roc_auc_score,
    )

    from .features import DECAY_M, FEATURE_DISPLAY, FEATURE_ORDER
    from .factors import FACTOR_VOCABULARY
    from .label import level_for

    np.random.seed(SEED)

    print("[train] building training table ...")
    df, feature_order = build_training_table()
    print(f"[train] {len(df)} rows across {df['corridor'].nunique()} corridors")

    # Seeded label noise so the model must GENERALIZE the relationship, not
    # invert the exact label formula (doc 03 anti-circularity note).
    rng = np.random.RandomState(SEED)
    noise = rng.normal(0.0, 0.35, size=len(df))
    y_all = np.clip(df["target"].to_numpy() + noise, 0.0, 10.0)
    X_all = df[feature_order].to_numpy(dtype=float)

    # --- Geographic hold-out: train on all corridors except HOLDOUT, test on it.
    is_holdout = (df["corridor"] == HOLDOUT_CORRIDOR).to_numpy()
    X_train, y_train = X_all[~is_holdout], y_all[~is_holdout]
    X_test, y_test = X_all[is_holdout], y_all[is_holdout]
    print(
        f"[train] geo hold-out '{HOLDOUT_CORRIDOR}': "
        f"train={len(X_train)} test={len(X_test)}"
    )

    params = dict(
        n_estimators=300,
        max_depth=5,
        learning_rate=0.08,
        subsample=0.9,
        colsample_bytree=0.9,
        random_state=SEED,
        objective="reg:squarederror",
        n_jobs=4,
    )

    # Hold-out model → honest metrics on the unseen corridor.
    holdout_model = xgb.XGBRegressor(**params)
    holdout_model.fit(X_train, y_train)
    pred_test = holdout_model.predict(X_test)
    mae = float(mean_absolute_error(y_test, pred_test))
    rmse = float(np.sqrt(mean_squared_error(y_test, pred_test)))
    print(f"[train] hold-out MAE={mae:.3f} RMSE={rmse:.3f}")

    # Also report in-sample fit on the training corridors (sanity signal).
    pred_train = holdout_model.predict(X_train)
    train_mae = float(mean_absolute_error(y_train, pred_train))

    # --- Demo accuracy metrics under the NEW bands (same geo hold-out) ------
    # These frame the model with the re-banded thresholds (LOW <2, MED 2-<4,
    # HIGH >=4) so the pitch can quote a single "accuracy %".
    _BANDS = ["low", "medium", "high"]
    true_bands = [level_for(float(v)) for v in y_test]
    pred_bands = [level_for(float(v)) for v in pred_test]

    band_accuracy = (
        float(np.mean([t == p for t, p in zip(true_bands, pred_bands)]))
        if len(true_bands)
        else 0.0
    )

    # 3x3 confusion matrix (rows = true band, cols = predicted band).
    confusion = {t: {p: 0 for p in _BANDS} for t in _BANDS}
    for t, p in zip(true_bands, pred_bands):
        confusion[t][p] += 1

    # ROC-AUC: "true High (score >= 4)" as the positive class, predicted score as
    # the ranker. Guard the degenerate single-class case (roc_auc needs both).
    y_true_high = (y_test >= 4.0).astype(int)
    if 0 < int(y_true_high.sum()) < len(y_true_high):
        roc_auc_high = float(roc_auc_score(y_true_high, pred_test))
    else:
        roc_auc_high = None  # only one class present in hold-out
    print(
        f"[train] band_accuracy={band_accuracy:.3f} "
        f"roc_auc_high={roc_auc_high if roc_auc_high is None else round(roc_auc_high, 3)}"
    )

    # Final shipped model: retrain on ALL corridors for the best coverage.
    print("[train] fitting final model on all corridors ...")
    final_model = xgb.XGBRegressor(**params)
    final_model.fit(X_all, y_all)

    models_dir = _models_dir()
    os.makedirs(models_dir, exist_ok=True)

    model_path = os.path.join(models_dir, "risk-xgb.ubj")
    final_model.save_model(model_path)
    print(f"[train] wrote {model_path}")

    # --- SHAP: global feature importance for transparency ------------------
    print("[train] computing SHAP values ...")
    shap_mean_abs: dict[str, float] = {}
    try:
        import shap

        explainer = shap.TreeExplainer(final_model)
        # Sample rows to keep SHAP fast + deterministic.
        sample_idx = rng.choice(len(X_all), size=min(500, len(X_all)), replace=False)
        shap_values = explainer.shap_values(X_all[sample_idx])
        mean_abs = np.abs(shap_values).mean(axis=0)
        shap_mean_abs = {
            feature_order[i]: float(mean_abs[i]) for i in range(len(feature_order))
        }
    except Exception as exc:  # pragma: no cover - SHAP fallback
        print(f"[train] SHAP unavailable ({exc}); falling back to gain importance")
        booster = final_model.get_booster()
        gain = booster.get_score(importance_type="gain")
        # Booster keys are f0, f1, ...
        for i, name in enumerate(feature_order):
            shap_mean_abs[name] = float(gain.get(f"f{i}", 0.0))

    # --- feature_schema.json (serving must match this) ---------------------
    trained_at = datetime.now(timezone.utc)
    version = trained_at.strftime("%Y.%m.%d")
    schema = {
        "version": version,
        "trainedAt": _iso_ts(trained_at),
        "featureOrder": feature_order,
        "featureDisplay": FEATURE_DISPLAY,
        "encoders": {
            "road_type": ["arterial", "highway", "residential", "service"],
            "time_bucket": ["morning", "afternoon", "evening", "night"],
            "weather": ["clear", "cloudy", "rain", "fog", "storm"],
            "traffic_density": ["low", "medium", "high"],
        },
        "decayMeters": DECAY_M,
        "shapMeanAbs": shap_mean_abs,
        "factorVocabulary": FACTOR_VOCABULARY,
    }
    schema_path = os.path.join(models_dir, "feature_schema.json")
    with open(schema_path, "w", encoding="utf-8") as fh:
        json.dump(schema, fh, indent=2)
    print(f"[train] wrote {schema_path}")

    # --- metrics.json ------------------------------------------------------
    metrics = {
        "version": version,
        "trainedAt": _iso_ts(trained_at),
        "mae": round(mae, 4),
        "rmse": round(rmse, 4),
        "train_mae": round(train_mae, 4),
        # Demo accuracy under the re-banded thresholds (LOW <2, MED 2-<4, HIGH >=4).
        "bands": {"low": "score < 2.0", "medium": "2.0 <= score < 4.0", "high": "score >= 4.0"},
        "band_accuracy": round(band_accuracy, 4),
        "confusion": confusion,
        "roc_auc_high": None if roc_auc_high is None else round(roc_auc_high, 4),
        "holdout_area": HOLDOUT_CORRIDOR,
        "n_rows": int(len(df)),
        "n_train_rows": int(len(X_train)),
        "n_holdout_rows": int(len(X_test)),
        "n_features": len(feature_order),
        "seed": SEED,
        "shapTopFeatures": sorted(
            shap_mean_abs.items(), key=lambda kv: kv[1], reverse=True
        )[:5],
    }
    metrics_path = os.path.join(models_dir, "metrics.json")
    with open(metrics_path, "w", encoding="utf-8") as fh:
        json.dump(metrics, fh, indent=2)
    print(f"[train] wrote {metrics_path}")

    # --- precompute the heatmap tiles --------------------------------------
    print("[train] precomputing heatmap tiles ...")
    from .precompute import precompute_and_write

    n_cells = precompute_and_write(final_model, feature_order)
    print(f"[train] wrote {n_cells} precomputed risk cells")

    # --- optional seed export (Docker build emits db/seed CSVs) -------------
    # When $SEED_OUT is set, also write the Postgres seed CSVs so a build can
    # bake them out. Kept optional so a plain `python -m training.train` still
    # only produces model artifacts; export_seed remains independently runnable.
    seed_out = os.environ.get("SEED_OUT")
    if seed_out:
        print(f"[train] SEED_OUT set → exporting seed CSVs to {seed_out} ...")
        from .export_seed import export_seed

        counts = export_seed(seed_out)
        print(f"[train] exported seed CSVs: {counts}")

    print("[train] DONE.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
