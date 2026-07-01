"""SafePath AI — real model loading + inference for the serving layer.

Loads the baked-in artifacts at startup:
  - models/risk-xgb.ubj           XGBoost regressor
  - models/feature_schema.json    feature order / encoders (serving == training)
  - models/precomputed_risk.parquet  segment × time-bucket heatmap tiles

If ANY artifact is missing (e.g. `uvicorn` dev run before training), the loader
logs a warning and `is_ready()` returns False so `app/main.py` transparently
falls back to the deterministic mock in `app/scoring.py`. Dev never crashes.

Featurization at runtime reuses the SAME code as training (`training.features`)
so a served prediction matches how the model was trained. For an arbitrary
(lat, lng) the standalone service has no OSM/DB, so static road attributes
default to a typical arterial and risk is driven by the nearest CURATED black
spot (distance_to_nearest_blackspot / blackspot_weight / blackspot_proximity).
"""

from __future__ import annotations

import json
import logging
import os
from typing import Any

logger = logging.getLogger("safepath.model")

# Resolve artifact paths relative to this file (…/ai-service/app/model.py).
_HERE = os.path.dirname(__file__)
_MODELS_DIR = os.path.normpath(os.path.join(_HERE, "..", "models"))
_MODEL_PATH = os.path.join(_MODELS_DIR, "risk-xgb.ubj")
_SCHEMA_PATH = os.path.join(_MODELS_DIR, "feature_schema.json")
_PARQUET_PATH = os.path.join(_MODELS_DIR, "precomputed_risk.parquet")
_JSON_PATH = os.path.join(_MODELS_DIR, "precomputed_risk.json")


class RiskModel:
    """Holds the loaded XGBoost model, schema, black spots, and precomputed tiles."""

    def __init__(self) -> None:
        self.model: Any = None
        self.schema: dict[str, Any] | None = None
        self.feature_order: list[str] = []
        self.blackspots: tuple = ()
        self.precomputed: Any = None  # pandas DataFrame or None
        self._explainer: Any = None
        self._np: Any = None
        self._load()

    # ------------------------------------------------------------------ #
    def is_ready(self) -> bool:
        return self.model is not None and bool(self.feature_order)

    def has_precomputed(self) -> bool:
        return self.precomputed is not None and len(self.precomputed) > 0

    # ------------------------------------------------------------------ #
    def _load(self) -> None:
        try:
            self.blackspots = self._load_blackspots()
        except Exception as exc:
            logger.warning("Could not load curated black spots: %s", exc)
            self.blackspots = ()

        if not (os.path.exists(_MODEL_PATH) and os.path.exists(_SCHEMA_PATH)):
            logger.warning(
                "Model artifacts missing (%s / %s). Falling back to mock scoring. "
                "Run `python -m training.train` to build them.",
                _MODEL_PATH,
                _SCHEMA_PATH,
            )
            return

        try:
            with open(_SCHEMA_PATH, "r", encoding="utf-8") as fh:
                self.schema = json.load(fh)
            self.feature_order = list(self.schema.get("featureOrder", []))

            import numpy as np
            import xgboost as xgb

            self._np = np
            model = xgb.XGBRegressor()
            model.load_model(_MODEL_PATH)
            self.model = model
            logger.info("Loaded XGBoost model with %d features", len(self.feature_order))
        except Exception as exc:
            logger.warning("Failed to load model/schema (%s). Using mock scoring.", exc)
            self.model = None
            self.feature_order = []
            return

        # SHAP explainer is optional; degrade to gain-based importance if absent.
        try:
            import shap

            self._explainer = shap.TreeExplainer(self.model)
        except Exception as exc:
            logger.info("SHAP explainer unavailable (%s); using model gain fallback.", exc)
            self._explainer = None

        self._load_precomputed()

    def _load_blackspots(self):
        from training.blackspots import load_blackspots

        return load_blackspots()

    def _load_precomputed(self) -> None:
        try:
            import pandas as pd

            if os.path.exists(_PARQUET_PATH):
                self.precomputed = pd.read_parquet(_PARQUET_PATH)
            elif os.path.exists(_JSON_PATH):
                self.precomputed = pd.read_json(_JSON_PATH)
            else:
                logger.info("No precomputed heatmap tiles found.")
        except Exception as exc:
            logger.warning("Could not load precomputed tiles (%s).", exc)
            self.precomputed = None

    # ------------------------------------------------------------------ #
    def featurize(
        self,
        lat: float,
        lng: float,
        timestamp: str | None,
        weather: str | None,
        traffic_density: str | None,
    ):
        """Return (feature_row, nearest_blackspot, distance_m) for a point."""
        from training.features import featurize_point

        return featurize_point(
            lat=lat,
            lng=lng,
            spots=self.blackspots,
            timestamp=timestamp,
            weather=weather,
            traffic_density=traffic_density,
        )

    def predict_score(self, feature_row: dict[str, float]) -> float:
        """Run the model on one feature row → clamped 0-10 score."""
        vec = [[float(feature_row[name]) for name in self.feature_order]]
        arr = self._np.asarray(vec, dtype=float)
        pred = float(self.model.predict(arr)[0])
        return max(0.0, min(10.0, pred))

    def shap_contributions(self, feature_row: dict[str, float]) -> dict[str, float]:
        """Return {feature_name: shap_value} for one row.

        Uses a TreeExplainer when available; otherwise falls back to signed
        contribution ≈ gain-importance * (feature deviation), which still yields
        a stable ranking for the top-factor mapping.
        """
        vec = [[float(feature_row[name]) for name in self.feature_order]]
        arr = self._np.asarray(vec, dtype=float)

        if self._explainer is not None:
            try:
                vals = self._explainer.shap_values(arr)[0]
                return {
                    self.feature_order[i]: float(vals[i])
                    for i in range(len(self.feature_order))
                }
            except Exception as exc:  # pragma: no cover
                logger.debug("SHAP failed at runtime (%s); using schema fallback.", exc)

        # Fallback: use the offline shapMeanAbs from the schema as importance.
        importances = {}
        if self.schema:
            importances = self.schema.get("shapMeanAbs", {})
        return {name: float(importances.get(name, 0.0)) for name in self.feature_order}


# Module-level singleton, loaded once at import (startup).
_MODEL: RiskModel | None = None


def get_model() -> RiskModel:
    global _MODEL
    if _MODEL is None:
        _MODEL = RiskModel()
    return _MODEL
