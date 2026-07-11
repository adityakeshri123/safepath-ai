"""SafePath AI — Spike: can Gemma 4 be the offline risk PREDICTOR? (Stage 1)

Config-driven, apples-to-apples evaluation of a hosted **Gemma 4** LLM used as a
NUMERIC risk regressor, measured against our trained **XGBoost** model as the
ground truth. This is Stage 1 of the plan in
`.claude/plan/offline-risk-gemma4-2026-07-11.md`: a cheap, OPTIMISTIC upper bound
(hosted Gemma via the Gemini Developer API — bigger + better than the on-device
E2B build) that feeds the decision on whether to invest in a real on-device
E2B/E4B evaluation (Stage 2).

Nothing here touches the serving path (`app/main.py`, `app/predict.py`,
`app/model.py`, `app/scoring.py`) or the training pipeline — it only READS the
committed artifacts under `models/` and reuses the shared feature/factor code so
Gemma is judged against the exact same inputs and rubric XGBoost saw.

Design rules honoured:
  * XGBoost stays the ground truth; Gemma is the challenger under test.
  * Gemma sees the SAME feature row XGBoost saw, rendered to neutral natural
    language — the numeric XGBoost score is NEVER leaked into the prompt.
  * Gemma's factors are constrained to the fixed FactorCode vocabulary
    (`app/schemas.py`), the same closed set the SHAP path uses.
  * Same 0-10 scale + the same <2 / <4 band thresholds (`predict.level_for`).
  * Reuses the existing google-genai client pattern from `app/news_extract.py`;
    the key comes from GEMINI_API_KEY and is NEVER printed or logged.
  * Graceful, non-crashing: if the key/SDK/model is missing it prints exactly
    what's absent + the precise command to re-run, and exits 0.

Run (from services/ai-service, with the repo-root .env populated):

    python -m training.spikes.gemma_predict_eval

Overridable via env (see SpikeConfig):
    GEMMA_EVAL_MODEL, GEMMA_EVAL_SAMPLE_SIZE, GEMMA_EVAL_REPEATS,
    GEMMA_EVAL_TEMPERATURE, GEMMA_EVAL_SEED, GEMMA_EVAL_SLEEP_S, GEMMA_EVAL_RUN_LABEL
"""

from __future__ import annotations

import csv
import json
import math
import os
import random
import signal
import statistics
import sys
import time
from dataclasses import dataclass, field
from datetime import datetime, timezone

# --------------------------------------------------------------------------- #
# Make `app` + `training` importable whether run as a module or a file.
# spikes/ -> training/ -> ai-service/
# --------------------------------------------------------------------------- #
_HERE = os.path.dirname(os.path.abspath(__file__))
_AI_SERVICE_ROOT = os.path.normpath(os.path.join(_HERE, "..", ".."))
if _AI_SERVICE_ROOT not in sys.path:
    sys.path.insert(0, _AI_SERVICE_ROOT)

_OUT_DIR = os.path.join(_HERE, "out")
# repo-root .env: ai-service/../../.env
_REPO_ENV = os.path.normpath(os.path.join(_AI_SERVICE_ROOT, "..", "..", ".env"))


# --------------------------------------------------------------------------- #
# Config (dataclass; every field overridable by env)
# --------------------------------------------------------------------------- #
def _env_int(name: str, default: int) -> int:
    try:
        return int(os.getenv(name, "").strip() or default)
    except ValueError:
        return default


def _env_float(name: str, default: float) -> float:
    try:
        return float(os.getenv(name, "").strip() or default)
    except ValueError:
        return default


@dataclass
class SpikeConfig:
    # Hosted Gemma model id served via google-genai. Empty -> auto-detect the
    # best Gemma 4 instruct variant from client.models.list() (with fallback).
    gemma_model: str = field(default_factory=lambda: (os.getenv("GEMMA_EVAL_MODEL") or "").strip())
    sample_size: int = field(default_factory=lambda: _env_int("GEMMA_EVAL_SAMPLE_SIZE", 40))
    repeats: int = field(default_factory=lambda: _env_int("GEMMA_EVAL_REPEATS", 3))
    temperature: float = field(default_factory=lambda: _env_float("GEMMA_EVAL_TEMPERATURE", 0.2))
    seed: int = field(default_factory=lambda: _env_int("GEMMA_EVAL_SEED", 42))
    # Small pacing delay between Gemma calls to stay rate-limit friendly.
    sleep_s: float = field(default_factory=lambda: _env_float("GEMMA_EVAL_SLEEP_S", 1.0))
    run_label: str = field(default_factory=lambda: (os.getenv("GEMMA_EVAL_RUN_LABEL") or "").strip())


# --------------------------------------------------------------------------- #
# .env loading (never echo the key)
# --------------------------------------------------------------------------- #
def _load_env() -> None:
    """Load the repo-root .env for GEMINI_API_KEY. Prefer python-dotenv."""
    if not os.path.exists(_REPO_ENV):
        return
    try:
        from dotenv import load_dotenv

        load_dotenv(_REPO_ENV, override=False)
        return
    except Exception:
        pass
    # Minimal fallback parser (KEY=VALUE, ignores comments/quotes). Never prints.
    try:
        with open(_REPO_ENV, "r", encoding="utf-8") as fh:
            for line in fh:
                line = line.strip()
                if not line or line.startswith("#") or "=" not in line:
                    continue
                k, v = line.split("=", 1)
                k = k.strip()
                v = v.strip().strip('"').strip("'")
                if k and k not in os.environ:
                    os.environ[k] = v
    except Exception:
        pass


def _api_key() -> str:
    return (os.getenv("GEMINI_API_KEY") or "").strip()


# --------------------------------------------------------------------------- #
# The fixed factor vocabulary (closed set — Gemma factors must come from here).
# --------------------------------------------------------------------------- #
def _factor_vocab() -> list[str]:
    from app.schemas import FactorCode

    return [c.value for c in FactorCode]


# --------------------------------------------------------------------------- #
# Ground-truth sample construction
# --------------------------------------------------------------------------- #
# Representative hour per time bucket (training.features.time_bucket_from_hour):
#   morning 5-11, afternoon 11-16, evening 16-21, night else.
_BUCKET_HOURS = {"morning": 8, "afternoon": 13, "evening": 18, "night": 23}
# A fixed reference date (weekday) so day_of_week / is_weekend are reproducible.
_REF_DATE = "2026-07-08"  # a Wednesday
_WEATHERS = ["clear", "rain", "fog"]
_TRAFFIC = ["low", "medium", "high"]


def _offset_point(lat: float, lng: float, d_m: float, bearing_rad: float) -> tuple[float, float]:
    """Move (lat,lng) d_m metres along a bearing (small-distance flat approx)."""
    r = 6_371_000.0
    dlat = (d_m * math.cos(bearing_rad)) / r
    dlng = (d_m * math.sin(bearing_rad)) / (r * math.cos(math.radians(lat)))
    return lat + math.degrees(dlat), lng + math.degrees(dlng)


def _min_dist_to_spots(lat: float, lng: float, spots) -> float:
    from training.corridors import haversine_m

    return min(haversine_m(lat, lng, s.lat, s.lng) for s in spots)


@dataclass
class SamplePoint:
    point_id: str
    location_class: str  # on_blackspot | near_blackspot | away
    lat: float
    lng: float
    hour: int
    time_bucket: str
    weather: str
    traffic: str

    def timestamp(self) -> str:
        return f"{_REF_DATE}T{self.hour:02d}:00:00+05:30"


def build_sample(cfg: SpikeConfig, spots) -> list[SamplePoint]:
    """Reproducible spread over low/medium/high risk × all time buckets × weathers.

    Three location classes drive the risk band:
      * on_blackspot  (dist ~0)     -> high
      * near_blackspot(150-350 m)   -> medium-ish
      * away          (>800 m)      -> low
    Context (time bucket / weather / traffic) is cycled for full coverage.
    """
    from training.corridors import bengaluru_bbox

    rng = random.Random(cfg.seed)
    min_lat, min_lng, max_lat, max_lng = bengaluru_bbox()
    buckets = list(_BUCKET_HOURS.keys())

    # Class plan: ~40% high, ~30% medium, ~30% low, cycled for a stable mix.
    class_cycle = ["on_blackspot", "near_blackspot", "away", "on_blackspot", "away", "near_blackspot"]

    out: list[SamplePoint] = []
    for i in range(cfg.sample_size):
        cls = class_cycle[i % len(class_cycle)]
        spot = spots[rng.randrange(len(spots))]

        if cls == "on_blackspot":
            # tiny jitter (<=25 m) so points aren't byte-identical duplicates
            lat, lng = _offset_point(spot.lat, spot.lng, rng.uniform(0, 25), rng.uniform(0, 2 * math.pi))
        elif cls == "near_blackspot":
            lat, lng = _offset_point(
                spot.lat, spot.lng, rng.uniform(150, 350), rng.uniform(0, 2 * math.pi)
            )
        else:  # away: sample inside the union bbox, reject if <800 m from any spot
            lat = lng = 0.0
            for _ in range(200):
                cand_lat = rng.uniform(min_lat, max_lat)
                cand_lng = rng.uniform(min_lng, max_lng)
                if _min_dist_to_spots(cand_lat, cand_lng, spots) >= 800:
                    lat, lng = cand_lat, cand_lng
                    break
            if lat == 0.0:  # extremely unlikely; fall back to a bbox corner
                lat, lng = min_lat, min_lng

        bucket = buckets[i % len(buckets)]
        weather = _WEATHERS[i % len(_WEATHERS)]
        traffic = _TRAFFIC[(i // len(buckets)) % len(_TRAFFIC)]
        out.append(
            SamplePoint(
                point_id=f"pt_{i:03d}",
                location_class=cls,
                lat=round(lat, 6),
                lng=round(lng, 6),
                hour=_BUCKET_HOURS[bucket],
                time_bucket=bucket,
                weather=weather,
                traffic=traffic,
            )
        )
    return out


# --------------------------------------------------------------------------- #
# Feature row -> neutral natural language (NO score leakage)
# --------------------------------------------------------------------------- #
_DOW = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]


def render_feature_row(row: dict) -> str:
    """Decode the numeric feature row back into a concise, neutral description.

    Describes EXACTLY the inputs XGBoost consumed (same feature vector), so the
    comparison is apples-to-apples. Does NOT mention any risk score.
    """
    from training.features import ROAD_TYPES, TIME_BUCKETS, TRAFFIC_DENSITY, WEATHER

    road_type = ROAD_TYPES[int(row["road_type_code"]) % len(ROAD_TYPES)]
    bucket = TIME_BUCKETS[int(row["time_bucket_code"]) % len(TIME_BUCKETS)]
    weather = WEATHER[int(row["weather_code"]) % len(WEATHER)]
    traffic = TRAFFIC_DENSITY[int(row["traffic_density_code"]) % len(TRAFFIC_DENSITY)]
    dow = _DOW[int(row["day_of_week"]) % 7]
    junction = "at a junction" if row["junction"] >= 1 else "not at a junction"
    weekend = "weekend" if row["is_weekend"] >= 1 else "weekday"
    dist = row["distance_to_nearest_blackspot"]

    return (
        f"Road segment in Bengaluru. Road type: {road_type}; {int(row['lanes'])} lane(s); "
        f"speed limit {int(row['speed_limit'])} km/h; {junction}. "
        f"Nearest historical accident black spot is about {dist:.0f} m away "
        f"(that black spot's danger weight is {row['blackspot_weight']:.2f} on a 0-1 scale; "
        f"proximity feature = {row['blackspot_proximity']:.3f} where 1.0 means on top of it). "
        f"Time: {bucket} on a {dow} ({weekend}). "
        f"Weather: {weather} (rainfall {row['rainfall_mm']:.0f} mm, visibility {row['visibility_km']:.1f} km). "
        f"Traffic density: {traffic}."
    )


# --------------------------------------------------------------------------- #
# Gemma prompt (rubric + fixed vocabulary + strict JSON contract)
# --------------------------------------------------------------------------- #
def build_prompt(feature_desc: str, vocab: list[str]) -> str:
    vocab_str = ", ".join(vocab)
    return (
        "You are a road-accident RISK SCORING model for Bengaluru, India. "
        "Given ONE road segment and its current conditions, estimate how risky it is RIGHT NOW.\n\n"
        "Scoring rubric — a single number from 0 to 10:\n"
        "  0-2   = LOW risk (band \"low\")          (i.e. score < 2)\n"
        "  2-4   = MEDIUM risk (band \"medium\")    (i.e. score >= 2 and < 4)\n"
        "  4-10  = HIGH risk (band \"high\")        (i.e. score >= 4; reserve 8-10 for genuinely extreme spots)\n"
        "Risk is generally higher close to historical accident black spots, at junctions, "
        "in high-speed zones, in heavy/congested traffic, in rain or low visibility, at night "
        "with poor lighting, and on narrow roads. It is lower far from any black spot in clear, "
        "light-traffic conditions.\n\n"
        "You must also list up to 3 TOP FACTORS that most increase this segment's risk. "
        "Each factor MUST be one of exactly these codes (use the code string verbatim, no others):\n"
        f"  {vocab_str}\n"
        "If the segment is genuinely low risk with no notable contributor, return an empty factor list.\n\n"
        "SEGMENT:\n"
        f"{feature_desc}\n\n"
        "Respond with ONLY a JSON object, no prose, no markdown fences, in exactly this shape:\n"
        '{"risk_score": <number 0-10>, "band": "low|medium|high", "top_factors": [<codes>]}'
    )


# --------------------------------------------------------------------------- #
# google-genai client: model selection + robust generation
# --------------------------------------------------------------------------- #
def _pick_gemma_model(client, override: str) -> tuple[str, bool, str]:
    """Return (model_id, is_gemma4, note). Raises if no Gemma model is reachable."""
    if override:
        is_v4 = "gemma-4" in override.lower() or "gemma4" in override.lower()
        return override, is_v4, f"forced via GEMMA_EVAL_MODEL={override}"

    models = list(client.models.list())
    gemmas = []
    for m in models:
        name = getattr(m, "name", "") or ""
        short = name.split("/")[-1].lower()
        if not short.startswith("gemma"):
            continue
        actions = getattr(m, "supported_actions", None) or getattr(m, "supported_generation_methods", None) or []
        if actions and "generateContent" not in actions:
            continue
        gemmas.append(short)

    if not gemmas:
        raise RuntimeError("no Gemma model is served by this API key")

    def version_of(short: str) -> float:
        # gemma-4-e2b-it -> 4 ; gemma-3-27b-it -> 3 ; gemma-2b -> 2 (best effort)
        for tok in short.replace("gemma", " ").replace("-", " ").split():
            try:
                return float(tok)
            except ValueError:
                continue
        return 0.0

    def rank(short: str) -> tuple:
        ver = version_of(short)
        is_it = short.endswith("-it") or "-it-" in short
        # For a determinism-friendly, phone-relevant proxy prefer the small E2B
        # instruct build; otherwise any instruct build; higher version always wins.
        is_e2b = "e2b" in short
        return (ver, is_it, is_e2b, -len(short))

    gemmas_sorted = sorted(set(gemmas), key=rank, reverse=True)
    best = gemmas_sorted[0]
    is_v4 = version_of(best) >= 4.0
    if is_v4:
        note = f"auto-selected Gemma 4 instruct build from {len(gemmas_sorted)} served Gemma models"
    else:
        note = (
            f"NO Gemma 4 served by this key; fell back to newest available Gemma "
            f"('{best}') out of {len(gemmas_sorted)}: {gemmas_sorted[:6]}"
        )
    return best, is_v4, note


def _negotiate_config(client, model: str, temperature: float):
    """Find a GenerateContentConfig this Gemma build accepts.

    Gemma models on the Gemini API often reject system_instruction /
    response_schema and sometimes response_mime_type. Probe once with a trivial
    prompt, downgrading until a call succeeds; reuse that config for every point.
    """
    from google.genai import types

    candidates = [
        ("json_mime", types.GenerateContentConfig(temperature=temperature, response_mime_type="application/json")),
        ("plain", types.GenerateContentConfig(temperature=temperature)),
    ]
    probe = 'Return only this JSON object and nothing else: {"risk_score": 5, "band": "medium", "top_factors": []}'
    last_exc: Exception | None = None
    for label, cfg in candidates:
        try:
            resp = client.models.generate_content(model=model, contents=probe, config=cfg)
            _ = resp.text  # force materialization
            return label, cfg
        except Exception as exc:  # noqa: BLE001
            last_exc = exc
            continue
    raise RuntimeError(f"Gemma model '{model}' rejected every config; last error: {last_exc}")


_RETRYABLE = ("429", "rate", "resource_exhausted", "quota", "500", "502", "503", "504", "unavailable", "internal", "overloaded")


def _generate_with_retry(client, model: str, prompt: str, cfg, max_retries: int = 5) -> tuple[str, float]:
    """One Gemma call → (text, latency_ms). Exponential backoff on 429/5xx."""
    delay = 2.0
    for attempt in range(max_retries):
        t0 = time.perf_counter()
        try:
            resp = client.models.generate_content(model=model, contents=prompt, config=cfg)
            dt_ms = (time.perf_counter() - t0) * 1000.0
            return (resp.text or ""), dt_ms
        except Exception as exc:  # noqa: BLE001
            msg = str(exc).lower()
            if attempt < max_retries - 1 and any(tok in msg for tok in _RETRYABLE):
                time.sleep(delay)
                delay *= 2
                continue
            raise


# --------------------------------------------------------------------------- #
# Parse Gemma output
# --------------------------------------------------------------------------- #
def _extract_json(text: str) -> dict | None:
    text = (text or "").strip()
    if not text:
        return None
    # Strip markdown fences if present.
    if text.startswith("```"):
        text = text.strip("`")
        if text.lower().startswith("json"):
            text = text[4:]
    # Grab the outermost {...}.
    start = text.find("{")
    end = text.rfind("}")
    if start == -1 or end == -1 or end <= start:
        return None
    try:
        return json.loads(text[start : end + 1])
    except json.JSONDecodeError:
        return None


def parse_gemma(text: str, vocab: list[str]):
    """Return (score|None, band|None, factors:list[str], ok:bool)."""
    from app.predict import level_for

    data = _extract_json(text)
    if not isinstance(data, dict):
        return None, None, [], False

    # score
    score = None
    raw = data.get("risk_score", data.get("riskScore"))
    try:
        if raw is not None:
            score = max(0.0, min(10.0, float(raw)))
    except (TypeError, ValueError):
        score = None

    # band (normalize; derive from score if absent/garbage)
    band = str(data.get("band", "")).strip().lower()
    if band not in ("low", "medium", "high"):
        band = level_for(score).value if score is not None else None

    # factors, validated against the closed vocabulary, capped at 3
    vocab_set = set(vocab)
    factors: list[str] = []
    raw_factors = data.get("top_factors", data.get("factors", []))
    if isinstance(raw_factors, list):
        for f in raw_factors:
            code = str(f).strip().lower()
            if code in vocab_set and code not in factors:
                factors.append(code)
            if len(factors) >= 3:
                break

    ok = score is not None
    return score, band, factors, ok


# --------------------------------------------------------------------------- #
# Metric helpers
# --------------------------------------------------------------------------- #
def _mode_band(bands: list[str]) -> str | None:
    vals = [b for b in bands if b]
    if not vals:
        return None
    counts = {b: vals.count(b) for b in set(vals)}
    return max(counts, key=lambda b: (counts[b], b))


def _jaccard(a: set, b: set) -> float:
    if not a and not b:
        return 1.0  # agreement on "no notable factors"
    if not a or not b:
        return 0.0
    return len(a & b) / len(a | b)


def _pearson(xs: list[float], ys: list[float]) -> float:
    """Pearson correlation, pure-python (no scipy dependency)."""
    n = len(xs)
    if n < 2:
        return float("nan")
    mx = statistics.fmean(xs)
    my = statistics.fmean(ys)
    sxy = sum((a - mx) * (b - my) for a, b in zip(xs, ys))
    sxx = sum((a - mx) ** 2 for a in xs)
    syy = sum((b - my) ** 2 for b in ys)
    if sxx <= 0 or syy <= 0:
        return float("nan")  # no variance in one series
    return sxy / math.sqrt(sxx * syy)


def _rank(values: list[float]) -> list[float]:
    """Average (fractional) ranks, so ties are handled correctly for Spearman."""
    order = sorted(range(len(values)), key=lambda i: values[i])
    ranks = [0.0] * len(values)
    i = 0
    while i < len(order):
        j = i
        while j + 1 < len(order) and values[order[j + 1]] == values[order[i]]:
            j += 1
        avg = (i + j) / 2.0 + 1.0  # 1-based average rank for the tie group
        for k in range(i, j + 1):
            ranks[order[k]] = avg
        i = j + 1
    return ranks


def _spearman(xs: list[float], ys: list[float]) -> float:
    """Spearman rank correlation, pure-python (Pearson on ranks)."""
    if len(xs) < 2:
        return float("nan")
    return _pearson(_rank(xs), _rank(ys))


# --------------------------------------------------------------------------- #
# Graceful pre-flight
# --------------------------------------------------------------------------- #
def _preflight() -> str:
    """Return '' if we can run, else a human-readable reason (no secrets)."""
    if not _api_key():
        return (
            "GEMINI_API_KEY is not set. Add it to the repo-root .env "
            f"({_REPO_ENV}) or export it, then re-run."
        )
    try:
        import google.genai  # noqa: F401
    except Exception:
        return "google-genai SDK is not installed (pip install google-genai), then re-run."
    return ""


def _rerun_hint() -> str:
    return (
        "cd services/ai-service && "
        "GEMINI_API_KEY=<your-key> python -m training.spikes.gemma_predict_eval"
    )


class _Stop(Exception):
    """Raised by the SIGTERM/SIGINT handler so we finalize partial results."""


def compute_metrics(rows_out: list[dict], latencies: list[float], parse_failures: int, cfg: SpikeConfig, model_meta: dict) -> dict:
    """Aggregate all metrics from whatever points completed (partial-safe)."""
    paired = [r for r in rows_out if not math.isnan(r["gemma_mean_score"])]
    xs = [r["xgb_score"] for r in paired]
    ys = [r["gemma_mean_score"] for r in paired]

    if paired:
        mae = statistics.fmean([abs(a - b) for a, b in zip(xs, ys)])
        rmse = math.sqrt(statistics.fmean([(a - b) ** 2 for a, b in zip(xs, ys)]))
    else:
        mae = rmse = float("nan")

    band_agree = (
        statistics.fmean([1.0 if r["gemma_modal_band"] == r["xgb_band"] else 0.0 for r in paired])
        if paired
        else float("nan")
    )
    bands_order = ["low", "medium", "high"]
    confusion = {xb: {gb: 0 for gb in bands_order} for xb in bands_order}
    for r in paired:
        gb = r["gemma_modal_band"]
        if gb in bands_order:
            confusion[r["xgb_band"]][gb] += 1

    return {
        **model_meta,
        "n_points": len(rows_out),
        "n_paired": len(paired),
        "repeats": cfg.repeats,
        "temperature": cfg.temperature,
        "parse_failures": parse_failures,
        "requested_points": cfg.sample_size,
        "total_calls": cfg.sample_size * cfg.repeats,
        "mae": mae,
        "rmse": rmse,
        "pearson": _pearson(xs, ys),
        "spearman": _spearman(xs, ys),
        "band_agreement": band_agree,
        "confusion": confusion,
        "mean_within_point_stdev": statistics.fmean([r["gemma_stdev_score"] for r in rows_out]) if rows_out else float("nan"),
        "band_flip_rate": statistics.fmean([1.0 if r["band_flipped"] else 0.0 for r in rows_out]) if rows_out else float("nan"),
        "mean_factor_jaccard": statistics.fmean([r["factor_jaccard"] for r in rows_out]) if rows_out else float("nan"),
        "mean_latency_ms": statistics.fmean(latencies) if latencies else float("nan"),
        "median_latency_ms": statistics.median(latencies) if latencies else float("nan"),
    }


# --------------------------------------------------------------------------- #
# Main
# --------------------------------------------------------------------------- #
def main() -> int:
    _load_env()
    cfg = SpikeConfig()

    reason = _preflight()
    if reason:
        print("=" * 72)
        print("Gemma-as-predictor spike — CANNOT RUN")
        print("=" * 72)
        print(f"  Missing: {reason}")
        print(f"  Re-run once available:\n    {_rerun_hint()}")
        print("Exiting cleanly (this is expected without a key/SDK).")
        return 0

    # --- ground truth: XGBoost ---------------------------------------------- #
    from app.model import get_model
    from app.predict import _factor_detail_from_shap, level_for

    model = get_model()
    if not model.is_ready():
        print("XGBoost artifacts missing under models/ — run `python -m training.train` first.")
        print("This spike needs the trained model as ground truth. Exiting cleanly.")
        return 0

    vocab = _factor_vocab()
    spots = model.blackspots
    sample = build_sample(cfg, spots)

    ground: list[dict] = []
    for sp in sample:
        row, nearest, _dist = model.featurize(sp.lat, sp.lng, sp.timestamp(), sp.weather, sp.traffic)
        xgb_score = round(model.predict_score(row), 1)
        detail = _factor_detail_from_shap(model, row, nearest)
        xgb_factors = [d.code.value for d in detail]
        ground.append(
            {
                "sp": sp,
                "row": row,
                "feature_desc": render_feature_row(row),
                "xgb_score": xgb_score,
                "xgb_band": level_for(xgb_score).value,
                "xgb_factors": xgb_factors,
            }
        )

    # --- Gemma client + model selection ------------------------------------- #
    from google import genai

    client = genai.Client(api_key=_api_key())
    try:
        model_id, is_gemma4, model_note = _pick_gemma_model(client, cfg.gemma_model)
    except Exception as exc:  # noqa: BLE001
        print("Could not select a Gemma model from this API key:")
        print(f"  {exc}")
        print(f"Set GEMMA_EVAL_MODEL to a served Gemma id and re-run:\n  {_rerun_hint()}")
        return 0

    try:
        cfg_label, gen_cfg = _negotiate_config(client, model_id, cfg.temperature)
    except Exception as exc:  # noqa: BLE001
        print(f"Gemma model '{model_id}' is not usable for generation:\n  {exc}")
        print(f"Try another GEMMA_EVAL_MODEL and re-run:\n  {_rerun_hint()}")
        return 0

    model_meta = {
        "model_id": model_id,
        "is_gemma4": is_gemma4,
        "model_note": model_note,
        "config_mode": cfg_label,
    }

    print("=" * 72)
    print("Gemma-as-predictor spike — RUNNING", flush=True)
    print("=" * 72)
    print(f"  Gemma model    : {model_id}  (Gemma 4: {is_gemma4})")
    print(f"  selection note : {model_note}")
    print(f"  config mode    : {cfg_label}  temp={cfg.temperature}")
    print(f"  sample_size    : {cfg.sample_size}   repeats: {cfg.repeats}   seed: {cfg.seed}")
    print(f"  total calls    : {cfg.sample_size * cfg.repeats}  (pacing {cfg.sleep_s}s/call)")
    print("-" * 72, flush=True)

    # --- output paths + incremental CSV (survives a SIGTERM kill) ----------- #
    os.makedirs(_OUT_DIR, exist_ok=True)
    runstamp = cfg.run_label or datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    csv_path = os.path.join(_OUT_DIR, f"gemma_eval_{runstamp}.csv")
    report_path = os.path.join(_OUT_DIR, "gemma_eval_report.md")

    latencies: list[float] = []
    parse_failures = 0
    rows_out: list[dict] = []

    # SIGTERM/SIGINT -> finalize partial results instead of losing everything.
    def _handler(signum, _frame):
        raise _Stop(f"signal {signum}")

    signal.signal(signal.SIGTERM, _handler)
    signal.signal(signal.SIGINT, _handler)

    interrupted = False
    csv_fh = open(csv_path, "w", encoding="utf-8", newline="")
    csv_writer = csv.writer(csv_fh)
    csv_writer.writerow(_CSV_COLS)
    csv_fh.flush()

    try:
        for idx, g in enumerate(ground):
            prompt = build_prompt(g["feature_desc"], vocab)
            scores: list[float] = []
            bands: list[str] = []
            factor_sets: list[list[str]] = []
            pt_latencies: list[float] = []
            for _rep in range(cfg.repeats):
                try:
                    text, dt_ms = _generate_with_retry(client, model_id, prompt, gen_cfg)
                except _Stop:
                    raise
                except Exception as exc:  # noqa: BLE001
                    print(f"  [{g['sp'].point_id}] call failed permanently: {exc}", flush=True)
                    text, dt_ms = "", float("nan")
                if not math.isnan(dt_ms):
                    latencies.append(dt_ms)
                    pt_latencies.append(dt_ms)
                score, band, factors, ok = parse_gemma(text, vocab)
                if not ok:
                    parse_failures += 1
                if score is not None:
                    scores.append(score)
                if band:
                    bands.append(band)
                factor_sets.append(factors)
                if cfg.sleep_s > 0:
                    time.sleep(cfg.sleep_s)

            mean_score = statistics.fmean(scores) if scores else float("nan")
            stdev_score = statistics.pstdev(scores) if len(scores) >= 2 else 0.0
            modal_band = _mode_band(bands)
            band_flipped = len(set(b for b in bands if b)) > 1
            xgb_fset = set(g["xgb_factors"])
            jac = statistics.fmean([_jaccard(set(fs), xgb_fset) for fs in factor_sets]) if factor_sets else 0.0

            r = {
                **g,
                "gemma_scores": scores,
                "gemma_bands": bands,
                "gemma_factor_sets": factor_sets,
                "gemma_mean_score": mean_score,
                "gemma_stdev_score": stdev_score,
                "gemma_modal_band": modal_band,
                "band_flipped": band_flipped,
                "factor_jaccard": jac,
                "mean_latency_ms": statistics.fmean(pt_latencies) if pt_latencies else float("nan"),
            }
            rows_out.append(r)
            csv_writer.writerow(_csv_row_values(r))
            csv_fh.flush()

            prog = f"[{idx + 1:>3}/{len(ground)}] {g['sp'].point_id} {g['sp'].location_class:<14}"
            print(
                f"  {prog} xgb={g['xgb_score']:>4} ({g['xgb_band']:<6}) "
                f"gemma≈{mean_score:>5.2f} ({str(modal_band):<6}) "
                f"sd={stdev_score:.2f} flip={'Y' if band_flipped else 'n'}",
                flush=True,
            )
    except _Stop as stop:
        interrupted = True
        print(f"\n!! received {stop} — finalizing with {len(rows_out)} completed point(s).", flush=True)
    finally:
        csv_fh.close()

    metrics = compute_metrics(rows_out, latencies, parse_failures, cfg, model_meta)
    metrics["interrupted"] = interrupted

    if not rows_out:
        print("No points completed before stopping — nothing to report.", flush=True)
        return 0

    _write_report(report_path, cfg, metrics, rows_out)
    _print_summary(metrics, csv_path, report_path)
    return 0


# --------------------------------------------------------------------------- #
# Output writers
# --------------------------------------------------------------------------- #
_CSV_COLS = [
    "point_id",
    "location_class",
    "lat",
    "lng",
    "time_bucket",
    "weather",
    "traffic",
    "feature_desc",
    "xgb_score",
    "xgb_band",
    "xgb_factors",
    "gemma_scores",
    "gemma_bands",
    "gemma_factor_sets",
    "gemma_mean_score",
    "gemma_stdev_score",
    "gemma_modal_band",
    "band_flipped",
    "factor_jaccard",
    "mean_latency_ms",
]


def _csv_row_values(r: dict) -> list:
    sp = r["sp"]
    return [
        sp.point_id,
        sp.location_class,
        sp.lat,
        sp.lng,
        sp.time_bucket,
        sp.weather,
        sp.traffic,
        r["feature_desc"],
        r["xgb_score"],
        r["xgb_band"],
        json.dumps(r["xgb_factors"]),
        json.dumps([round(s, 3) for s in r["gemma_scores"]]),
        json.dumps(r["gemma_bands"]),
        json.dumps(r["gemma_factor_sets"]),
        round(r["gemma_mean_score"], 3) if not math.isnan(r["gemma_mean_score"]) else "",
        round(r["gemma_stdev_score"], 3),
        r["gemma_modal_band"] or "",
        "yes" if r["band_flipped"] else "no",
        round(r["factor_jaccard"], 3),
        round(r.get("mean_latency_ms", float("nan")), 0)
        if not math.isnan(r.get("mean_latency_ms", float("nan")))
        else "",
    ]


def _write_csv(path: str, rows: list[dict]) -> None:
    with open(path, "w", encoding="utf-8", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(_CSV_COLS)
        for r in rows:
            w.writerow(_csv_row_values(r))


def _fmt(x: float, nd: int = 3) -> str:
    if x is None or (isinstance(x, float) and math.isnan(x)):
        return "n/a"
    return f"{x:.{nd}f}"


def _write_report(path: str, cfg: SpikeConfig, m: dict, rows: list[dict]) -> None:
    conf = m["confusion"]
    bands_order = ["low", "medium", "high"]

    # verdict logic
    verdict, drivers = _verdict(m)

    lines: list[str] = []
    lines.append("# Spike report — Can Gemma 4 be the offline risk *predictor*?")
    lines.append("")
    lines.append(
        "Stage 1 of `.claude/plan/offline-risk-gemma4-2026-07-11.md`. Hosted Gemma via the "
        "google-genai (Gemini Developer) API is an **optimistic upper bound**: it is larger and "
        "better-resourced than the on-device **E2B/E4B** build that would actually run offline. "
        "Ground truth = the committed XGBoost model (`models/risk-xgb.ubj`), scored on the SAME "
        "feature rows Gemma saw (rendered to neutral language; the XGBoost score is never leaked)."
    )
    lines.append("")
    lines.append("## Which model actually ran")
    lines.append("")
    lines.append(f"- **Model served:** `{m['model_id']}`")
    lines.append(f"- **Is Gemma 4:** {m['is_gemma4']}")
    lines.append(f"- **Selection note:** {m['model_note']}")
    lines.append(f"- **Generation config accepted:** `{m['config_mode']}`  (temperature {m['temperature']})")
    lines.append(
        f"- **Sample:** {m['n_points']} points × {m['repeats']} repeats "
        f"({m['n_paired']} points yielded a parseable score; {m['parse_failures']} repeat-level parse failures)."
    )
    if m.get("interrupted") or m["n_points"] < m.get("requested_points", m["n_points"]):
        lines.append(
            f"- **NOTE — run was truncated:** {m['n_points']} of {m.get('requested_points', m['n_points'])} "
            "requested points completed before the process was stopped (hosted Gemma latency + a wall-clock "
            "limit). Metrics below are computed on the completed points; the CSV holds every completed row."
        )
    lines.append("")
    lines.append("## Headline metrics (Gemma vs XGBoost ground truth)")
    lines.append("")
    lines.append("| Metric | Value | What it tells us |")
    lines.append("|---|---|---|")
    lines.append(f"| MAE | **{_fmt(m['mae'],2)}** | mean absolute score error (0-10 scale) |")
    lines.append(f"| RMSE | **{_fmt(m['rmse'],2)}** | penalizes large misses |")
    lines.append(f"| Pearson r | **{_fmt(m['pearson'])}** | linear score correlation |")
    lines.append(f"| Spearman ρ | **{_fmt(m['spearman'])}** | rank/ordering agreement |")
    lines.append(f"| Band agreement | **{_fmt(m['band_agreement']*100 if not math.isnan(m['band_agreement']) else float('nan'),1)}%** | low/med/high match rate |")
    lines.append(f"| Determinism — mean within-point stdev | **{_fmt(m['mean_within_point_stdev'],3)}** | score wobble across repeats (0 = perfectly stable) |")
    lines.append(f"| Determinism — band-flip rate | **{_fmt(m['band_flip_rate']*100,1)}%** | % of points whose band changed across repeats |")
    lines.append(f"| Factor Jaccard | **{_fmt(m['mean_factor_jaccard'])}** | overlap of top factors vs SHAP |")
    lines.append(f"| Latency mean / median | **{_fmt(m['mean_latency_ms'],0)} / {_fmt(m['median_latency_ms'],0)} ms** | per hosted call (on-device E2B is slower) |")
    lines.append("")
    lines.append("## Band confusion matrix (rows = XGBoost truth, cols = Gemma)")
    lines.append("")
    lines.append("| XGB \\ Gemma | low | medium | high |")
    lines.append("|---|---|---|---|")
    for xb in bands_order:
        lines.append(f"| **{xb}** | {conf[xb]['low']} | {conf[xb]['medium']} | {conf[xb]['high']} |")
    lines.append("")

    # example rows: pick a spread across xgb bands
    lines.append("## Example rows (feature description → XGBoost vs Gemma)")
    lines.append("")
    examples = _pick_examples(rows, 5)
    for r in examples:
        sp = r["sp"]
        gm = _fmt(r["gemma_mean_score"], 2)
        lines.append(f"**{sp.point_id}** ({sp.location_class})")
        lines.append("")
        lines.append(f"> {r['feature_desc']}")
        lines.append("")
        lines.append(
            f"- XGBoost: **{r['xgb_score']} ({r['xgb_band']})**, factors {r['xgb_factors']}"
        )
        lines.append(
            f"- Gemma: mean **{gm} ({r['gemma_modal_band']})**, per-repeat {[round(s,1) for s in r['gemma_scores']]}, "
            f"stdev {r['gemma_stdev_score']:.2f}, factors(repeat0) {r['gemma_factor_sets'][0] if r['gemma_factor_sets'] else []}"
        )
        lines.append("")

    lines.append("## Verdict")
    lines.append("")
    lines.append(verdict)
    lines.append("")
    lines.append("**What drove the call:**")
    for d in drivers:
        lines.append(f"- {d}")
    lines.append("")
    lines.append(
        "> Caveat: these are **hosted** Gemma numbers — an optimistic ceiling. The on-device "
        "**E2B** build that would run in offline mode is smaller and quantized, so real-world "
        "calibration and determinism can only be **equal or worse**. If hosted Gemma already "
        "fails the bar here, on-device certainly will (Stage 2 confirms magnitude, not direction)."
    )
    lines.append("")

    with open(path, "w", encoding="utf-8") as fh:
        fh.write("\n".join(lines))


def _pick_examples(rows: list[dict], k: int) -> list[dict]:
    paired = [r for r in rows if not math.isnan(r["gemma_mean_score"])]
    if not paired:
        return rows[:k]
    # spread across xgb bands, prefer the biggest disagreements to be illustrative
    by_band: dict[str, list[dict]] = {"low": [], "medium": [], "high": []}
    for r in paired:
        by_band.setdefault(r["xgb_band"], []).append(r)
    picks: list[dict] = []
    for band in ["high", "medium", "low"]:
        cand = sorted(by_band.get(band, []), key=lambda r: abs(r["xgb_score"] - r["gemma_mean_score"]), reverse=True)
        if cand:
            picks.append(cand[0])
    # fill remaining with largest overall disagreements
    rest = sorted(paired, key=lambda r: abs(r["xgb_score"] - r["gemma_mean_score"]), reverse=True)
    for r in rest:
        if len(picks) >= k:
            break
        if r not in picks:
            picks.append(r)
    return picks[:k]


def _verdict(m: dict) -> tuple[str, list[str]]:
    """Evidence-based verdict. Thresholds chosen for a *safety* predictor."""
    drivers: list[str] = []
    fail_reasons: list[str] = []

    mae = m["mae"]
    band_agree = m["band_agreement"]
    stdev = m["mean_within_point_stdev"]
    flip = m["band_flip_rate"]
    spearman = m["spearman"]

    # Calibration bar: our XGBoost holdout MAE is ~0.25 on 0-10. An LLM within
    # ~1.0 MAE and >=0.85 rank correlation would be "surprisingly usable".
    if not math.isnan(mae):
        if mae <= 1.0:
            drivers.append(f"Calibration OK-ish: MAE {mae:.2f} (XGBoost holdout MAE is ~0.25).")
        else:
            fail_reasons.append(f"Calibration weak: MAE {mae:.2f} vs XGBoost holdout ~0.25 (≈{mae/0.25:.0f}× worse).")

    if not math.isnan(spearman):
        if spearman >= 0.85:
            drivers.append(f"Ordering strong: Spearman ρ {spearman:.2f}.")
        elif spearman >= 0.6:
            drivers.append(f"Ordering moderate: Spearman ρ {spearman:.2f}.")
        else:
            fail_reasons.append(f"Ordering weak: Spearman ρ {spearman:.2f} — risk ranking unreliable.")

    if not math.isnan(band_agree):
        if band_agree >= 0.8:
            drivers.append(f"Band agreement acceptable: {band_agree*100:.0f}%.")
        else:
            fail_reasons.append(f"Band agreement only {band_agree*100:.0f}% (target ≥80% for a UX that colours roads).")

    # Determinism bar (the decisive one for a safety score): a road must not
    # change band run-to-run. Any non-trivial flip rate is disqualifying.
    if not math.isnan(flip):
        if flip <= 0.02 and stdev <= 0.25:
            drivers.append(f"Determinism good: within-point stdev {stdev:.2f}, band-flip {flip*100:.0f}%.")
        else:
            fail_reasons.append(
                f"NON-DETERMINISTIC: within-point stdev {stdev:.2f}, band-flip {flip*100:.0f}% across identical inputs "
                f"— the same road would score differently run-to-run (heatmap flicker; two drivers, two risks)."
            )

    decisive = None
    for r in fail_reasons:
        if r.startswith("NON-DETERMINISTIC"):
            decisive = r
            break
    if decisive is None and fail_reasons:
        decisive = fail_reasons[0]

    if not fail_reasons:
        verdict = (
            "**Gemma-as-primary is surprisingly viable on these hosted numbers** — calibration, "
            "ordering, band agreement and determinism all clear the bar. This does NOT overturn the "
            "XGBoost-primary decision by itself (on-device E2B is weaker, and we lose SHAP factor "
            "attribution), but it is strong enough to justify a Stage-2 on-device measurement before "
            "finalizing. Recommend: keep XGBoost primary, and run Stage 2 to see if the gap holds on E2B."
        )
    else:
        verdict = (
            "**The evidence confirms XGBoost-primary; Gemma stays an explainer / cold-start fallback, "
            "not the numeric predictor.** "
            + (f"Decisive factor: {decisive} " if decisive else "")
            + "Even as a hosted (optimistic) model, Gemma does not meet the bar a safety-critical risk "
            "score needs, and the on-device E2B build can only be worse. This matches the CLAUDE.md rule "
            "'never use an LLM as the predictor' and the plan's Tier-3-only role for Gemma."
        )
    if not drivers:
        drivers = ["(no positive signals cleared threshold)"]
    return verdict, drivers


def _print_summary(m: dict, csv_path: str, report_path: str) -> None:
    print("-" * 72)
    print("SUMMARY")
    print("-" * 72)
    print(f"  model            : {m['model_id']}  (Gemma 4: {m['is_gemma4']})")
    print(f"  points / paired  : {m['n_points']} / {m['n_paired']}   repeats: {m['repeats']}   parse_fail: {m['parse_failures']}")
    print(f"  MAE / RMSE       : {_fmt(m['mae'],2)} / {_fmt(m['rmse'],2)}   (XGBoost holdout MAE ~0.25)")
    print(f"  Pearson/Spearman : {_fmt(m['pearson'])} / {_fmt(m['spearman'])}")
    ba = m["band_agreement"]
    print(f"  band agreement   : {_fmt(ba*100 if not math.isnan(ba) else float('nan'),1)}%")
    print(f"  DETERMINISM      : within-pt stdev {_fmt(m['mean_within_point_stdev'],3)}   band-flip {_fmt(m['band_flip_rate']*100,1)}%")
    print(f"  factor Jaccard   : {_fmt(m['mean_factor_jaccard'])}")
    print(f"  latency mean/med : {_fmt(m['mean_latency_ms'],0)} / {_fmt(m['median_latency_ms'],0)} ms")
    print("-" * 72)
    verdict, drivers = _verdict(m)
    print("VERDICT")
    print("  " + verdict.replace("**", "").replace("\n", "\n  "))
    print("  drivers:")
    for d in drivers:
        print(f"    - {d.replace('**','')}")
    print("-" * 72)
    print(f"  report : {report_path}")
    print(f"  csv    : {csv_path}")


if __name__ == "__main__":
    raise SystemExit(main())
