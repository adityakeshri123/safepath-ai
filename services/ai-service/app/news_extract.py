"""SafePath AI — Gemini-backed news → structured accident-record extraction.

Phase 7, task 1. Shared by the FastAPI endpoint (`POST /extract/news`) and the
one-shot collector (`python -m training.collect --news <file>`), so serving and
CLI run the SAME extraction + normalization + Bengaluru-clipping logic.

Design / honesty rules (docs 03, 07 + engineering-principles):
  * XGBoost predicts; Gemini only *extracts structured facts from news text*. This
    is NOT a numeric predictor — it turns unstructured articles into the same
    row shape as the curated black spots.
  * Uses the CURRENT Google Gen AI Python SDK (`google-genai`, import
    `from google import genai`). The legacy `google-generativeai` package is
    deliberately NOT used.
  * The model is configurable via `GEMINI_MODEL` (default: a current cheap flash
    model). The key is read from `GEMINI_API_KEY` — NEVER printed, logged, or
    hardcoded.
  * Graceful fallback: if the key is absent/empty OR the SDK isn't installed,
    extraction is DISABLED (`is_enabled()` → False). Callers turn that into a
    503-style response / a skipped collector step so the service still boots.
  * Structured-output discipline: Gemini is constrained to a fixed record schema
    (`response_mime_type=application/json` + a JSON `response_schema`). We then
    re-validate/normalize every field on OUR side (coerce severity + time_of_day
    to the known buckets, drop records outside the Bengaluru corridor region).
"""

from __future__ import annotations

import json
import logging
import os
from dataclasses import dataclass

logger = logging.getLogger("safepath.ai.news")

# --------------------------------------------------------------------------- #
# Config (env only — never hardcode secrets)
# --------------------------------------------------------------------------- #
# Current cheap flash model in the Gemini Developer API (verified via context7:
# /googleapis/python-genai examples use gemini-2.5-flash). Override with env.
DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"

# Normalization vocabularies (must match blackspots.csv + the engine buckets).
TIME_BUCKETS = ("morning", "evening", "night", "allday")
SEVERITY_LEVELS = ("fatal", "serious", "minor")


def _api_key() -> str:
    """GEMINI_API_KEY from env, stripped. Empty string when unset/blank."""
    return (os.getenv("GEMINI_API_KEY") or "").strip()


def _model_name() -> str:
    return (os.getenv("GEMINI_MODEL") or "").strip() or DEFAULT_GEMINI_MODEL


def is_enabled() -> bool:
    """True when extraction can run: a non-empty key AND the SDK is importable."""
    if not _api_key():
        return False
    try:
        import google.genai  # noqa: F401
    except Exception:
        return False
    return True


def disabled_reason() -> str:
    """Human-readable reason extraction is off (safe to surface — no secrets)."""
    if not _api_key():
        return "GEMINI_API_KEY not set — news extraction disabled."
    try:
        import google.genai  # noqa: F401
    except Exception:
        return "google-genai SDK not installed — news extraction disabled."
    return ""


# --------------------------------------------------------------------------- #
# Normalization + Bengaluru clipping
# --------------------------------------------------------------------------- #
def _norm_time_of_day(value: object) -> str:
    """Coerce a free-form time hint to one of TIME_BUCKETS (default 'allday')."""
    v = str(value or "").strip().lower()
    if v in TIME_BUCKETS:
        return v
    # Common synonyms the model may emit.
    if v in ("morning", "dawn", "am", "rush hour morning"):
        return "morning"
    if v in ("evening", "dusk", "pm", "afternoon", "rush hour evening"):
        return "evening"
    if v in ("night", "midnight", "late night", "overnight"):
        return "night"
    return "allday"


def _norm_severity(value: object) -> str:
    """Coerce a free-form severity to one of SEVERITY_LEVELS (default 'serious')."""
    v = str(value or "").strip().lower()
    if v in SEVERITY_LEVELS:
        return v
    if v in ("death", "died", "killed", "deadly", "dead"):
        return "fatal"
    if v in ("injury", "injured", "grievous", "major", "critical", "hospitalized"):
        return "serious"
    if v in ("damage", "no injury", "slight", "small"):
        return "minor"
    # Unknown → default to the middle band (conservative, avoids over-weighting).
    return "serious"


def _in_bengaluru_region(lat: float, lng: float) -> bool:
    """True if the point falls inside the union of the 9 corridor bboxes.

    Import is local so this module has NO hard dependency on the training package
    when it's loaded purely for serving.
    """
    try:
        from training.corridors import CORRIDORS
    except Exception:
        # Fall back to a generous Bengaluru metro box if training isn't importable.
        return 12.80 <= lat <= 13.10 and 77.50 <= lng <= 77.75
    for c in CORRIDORS:
        lo_lat, lo_lng, hi_lat, hi_lng = c.bbox()
        if lo_lat <= lat <= hi_lat and lo_lng <= lng <= hi_lng:
            return True
    return False


def _corridor_for(lat: float, lng: float) -> str:
    """Nearest corridor key for a kept point (falls back to closest centroid)."""
    try:
        from training.corridors import CORRIDORS
    except Exception:
        return "unknown"
    # Exact containment first.
    for c in CORRIDORS:
        lo_lat, lo_lng, hi_lat, hi_lng = c.bbox()
        if lo_lat <= lat <= hi_lat and lo_lng <= lng <= hi_lng:
            return c.key
    # Otherwise nearest centroid.
    best_key, best_d = "unknown", float("inf")
    for c in CORRIDORS:
        clat = (c.min_lat + c.max_lat) / 2
        clng = (c.min_lng + c.max_lng) / 2
        d = (clat - lat) ** 2 + (clng - lng) ** 2
        if d < best_d:
            best_key, best_d = c.key, d
    return best_key


@dataclass(frozen=True)
class ExtractedRecord:
    """A normalized, Bengaluru-clipped accident record from news text."""

    area: str
    lat: float
    lng: float
    time_of_day: str
    severity: str
    cause: str
    corridor: str

    def as_api_dict(self) -> dict:
        """Shape returned by `POST /extract/news` (no corridor — see doc 07)."""
        return {
            "area": self.area,
            "lat": self.lat,
            "lng": self.lng,
            "time_of_day": self.time_of_day,
            "severity": self.severity,
            "cause": self.cause,
        }


# --------------------------------------------------------------------------- #
# Prompt + JSON schema constraint
# --------------------------------------------------------------------------- #
_SYSTEM_PROMPT = (
    "You extract structured road-accident records from Indian news text. "
    "Return ONLY real road/traffic incidents that occurred in BENGALURU (Bangalore), "
    "Karnataka, India. Ignore incidents in any other city and ignore non-road events. "
    "For each incident, resolve the location to approximate WGS84 latitude/longitude "
    "of the named Bengaluru road/junction/landmark (e.g. Marathahalli bridge ~12.956,77.701; "
    "Silk Board ~12.917,77.623; Electronic City Hosur Road ~12.845,77.660). "
    "time_of_day must be one of: morning, evening, night, allday. "
    "severity must be one of: fatal, serious, minor. "
    "cause is a short lowercase phrase (e.g. overspeeding, drunk_driving, "
    "heavy_truck_traffic, junction_conflict, pedestrian, lane_merge, congestion_merge). "
    "If the article contains no real Bengaluru road incident, return an empty list."
)

# Explicit JSON schema so the model returns a stable, machine-parseable list.
_RESPONSE_SCHEMA = {
    "type": "OBJECT",
    "properties": {
        "records": {
            "type": "ARRAY",
            "items": {
                "type": "OBJECT",
                "properties": {
                    "area": {"type": "STRING"},
                    "lat": {"type": "NUMBER"},
                    "lng": {"type": "NUMBER"},
                    "time_of_day": {
                        "type": "STRING",
                        "enum": list(TIME_BUCKETS),
                    },
                    "severity": {
                        "type": "STRING",
                        "enum": list(SEVERITY_LEVELS),
                    },
                    "cause": {"type": "STRING"},
                },
                "required": ["area", "lat", "lng", "time_of_day", "severity", "cause"],
            },
        }
    },
    "required": ["records"],
}


# --------------------------------------------------------------------------- #
# Extraction
# --------------------------------------------------------------------------- #
def _parse_and_clip(raw_records: list[dict]) -> list[ExtractedRecord]:
    """Validate/normalize model output and drop non-Bengaluru points."""
    out: list[ExtractedRecord] = []
    for rec in raw_records:
        if not isinstance(rec, dict):
            continue
        try:
            lat = float(rec.get("lat"))
            lng = float(rec.get("lng"))
        except (TypeError, ValueError):
            continue
        if not _in_bengaluru_region(lat, lng):
            logger.info("news: dropped out-of-Bengaluru record at (%.4f, %.4f)", lat, lng)
            continue
        area = str(rec.get("area") or "").strip() or "Bengaluru"
        cause = str(rec.get("cause") or "").strip().lower().replace(" ", "_") or "unknown"
        out.append(
            ExtractedRecord(
                area=area,
                lat=round(lat, 6),
                lng=round(lng, 6),
                time_of_day=_norm_time_of_day(rec.get("time_of_day")),
                severity=_norm_severity(rec.get("severity")),
                cause=cause,
                corridor=_corridor_for(lat, lng),
            )
        )
    return out


def extract_records(text: str) -> list[ExtractedRecord]:
    """Run Gemini on `text` and return normalized, Bengaluru-clipped records.

    Raises RuntimeError if extraction is disabled — callers should check
    `is_enabled()` first and produce the graceful 503/skip path.
    """
    if not is_enabled():
        raise RuntimeError(disabled_reason() or "news extraction disabled")

    text = (text or "").strip()
    if not text:
        return []

    # Import here so the module (and the whole app) still loads without the SDK.
    from google import genai
    from google.genai import types

    client = genai.Client(api_key=_api_key())
    config = types.GenerateContentConfig(
        system_instruction=_SYSTEM_PROMPT,
        response_mime_type="application/json",
        response_schema=_RESPONSE_SCHEMA,
        temperature=0.0,
    )
    resp = client.models.generate_content(
        model=_model_name(),
        contents=text,
        config=config,
    )

    payload = (resp.text or "").strip()
    if not payload:
        return []
    try:
        data = json.loads(payload)
    except json.JSONDecodeError:
        logger.warning("news: model returned non-JSON output; dropping response")
        return []

    raw_records = data.get("records") if isinstance(data, dict) else None
    if not isinstance(raw_records, list):
        return []
    return _parse_and_clip(raw_records)
