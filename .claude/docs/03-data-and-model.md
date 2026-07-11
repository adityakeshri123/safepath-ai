# 03 · Data & Model

> Companion to [`07-risk-engine.md`](07-risk-engine.md) (the engine build + AI-service API).
> This doc is about **what data we use and how the model is built**.

## Demo scope — Bengaluru corridors

We do **not** try to cover all of India. The demo targets a set of real, well-known
Bengaluru areas with genuine accident history:

- **HSR Layout**
- **Koramangala**
- **Marathahalli** (Marathahalli bridge / ORR)
- **Bellandur** (Outer Ring Road — Ecospace / Kadubeesanahalli stretch)
- **Electronic City** (Elevated Expressway / Hosur Road)
- plus the connecting **Outer Ring Road / Silk Board / Sarjapur Road** corridor

These are chosen because they are **real, recognizable accident hotspots** — judges from
Bengaluru will immediately recognize Silk Board, Marathahalli, and Bellandur ORR.

## Data strategy — one-shot collection, honest labels

We build a **pre-trained model shipped with the app** from a curated dataset collected
**once**. We do **not** build the nightly auto-refresh pipeline for the hackathon — that
is shown as a diagram in the slides ("this is how it stays live in production").

Two rules keep us credible in front of DeepMind judges:

1. **Anchor on real known black spots** (from Bengaluru Traffic Police / news / MoRTH).
   These are the ground-truth high-risk points.
2. **Frame the ML as generalization, not a formula.** Given real black spots + road/
   context features, the model **predicts risk for the unlabeled segments in between**.
   That is a legitimate task — avoid the circular "synthesize a formula then train a
   model to re-learn it" trap. Where labels are thin, we say so and fill with clearly
   labeled synthetic segments.

## Data layers

| Layer | Source | How we get it (one-shot) |
|-------|--------|--------------------------|
| **Accidents / black spots** (the signal) | Bengaluru Traffic Police black-spot lists, news (TOI / Deccan Herald / The Hindu), data.gov.in, MoRTH national black-spot list | Curated CSV; optionally **Gemini extracts structured records from news text** (see 07) |
| **Road network** (units + static features) | OpenStreetMap | OSMnx / Overpass API over the neighborhood bounding boxes |
| **Context** (dynamic features) | time buckets, day-of-week, weather, traffic | derived / synthetic; OpenWeather + Google Roads optional |

> For the demo, curate accidents for the corridors above, pull OSM segments for their
> bounding boxes, and synthesize surrounding segments so the whole map is populated.

## The spatial unit

- **OSM road segments (ways)** — for routing and "this road is risky."
- **H3 hexagons** — for the heatmap overlay.

Keep both: segments map to the hex(es) they pass through. `07-risk-engine.md` specifies
the pipeline that produces them.

## Features (model input)

**Static (per segment):** road type · lanes · speed limit · junction flag · black-spot
flag · historical accident count · accident severity mix · curvature (if available) ·
street-lighting indicator (if available).

**Dynamic (per request):** time-of-day bucket · day-of-week · weather · rainfall ·
visibility · traffic density · nearby active community hazards.

## Target / label

Regression to a **0–10 risk score**, derived from historical accident frequency ×
severity near a segment, adjusted by context.

**Band rule (the single source of truth — keep every `level_for` in sync):**

| Band | Score | Meaning |
|------|-------|---------|
| 🟢 **Low** | `0 ≤ score < 2` | Calm road, no meaningful accident history nearby. |
| 🟡 **Medium** | `2 ≤ score < 4` | Some elevated risk (mild blackspot influence / adverse context). |
| 🔴 **High** | `score ≥ 4` | Genuinely risky — a real blackspot corridor or bad geometry + conditions. |

The score is **calibrated so `> 8` is rare**: 8–10 is reserved for genuinely extreme spots
(close to a severe blackspot **and** adverse road **and** adverse context at once), so a "9"
means "accident really likely," not a routine hotspot. A typical dangerous road lands ~4–7.
These thresholds live in `training/label.py`, `app/predict.py`, `app/scoring.py` (Python),
the backend `JpaPrecomputedRiskRepository.levelFor` (Java), and the client fallbacks
(`apps/dashboard/src/theme.ts`, `apps/android/.../Models.kt`) — change all together.

Presented honestly: the score is **historically grounded**, not a black-box guess. Where
real accident labels are sparse we generate labeled synthetic segments and disclose it.

## Model

| Choice | When |
|--------|------|
| **XGBoost** ⭐ | Default. Best all-round for tabular risk scoring. |
| LightGBM | If the dataset grows large / faster training needed. |
| CatBoost | If many categorical features (road type, area, weather). |

**Not** an LLM. **Not** deep learning (mention LSTM/Transformer on trajectories as future
work only).

## Explainability → the bridge to Gemma

**SHAP** extracts the **top 3 factors** per prediction from a **fixed vocabulary** (so
Gemma's prompt stays stable), e.g. `["poor_lighting", "heavy_truck_traffic", "rain"]`.
The AI service returns these; on-device Gemma turns them into the spoken sentence.

Factor vocabulary (shared with the API — keep in sync with `04-api-spec.md`):
```
poor_lighting, heavy_truck_traffic, sharp_curve, junction, high_speed_zone,
rain, low_visibility, high_traffic, accident_blackspot, narrow_road, active_hazard
```

## Evaluation (keep it honest for judges)

- **Geographic hold-out**: train on some corridors, test on a held-out one (Electronic City)
  → shows the model predicts risk in areas it wasn't trained on (answers "how do you validate?").
- **The demo accuracy numbers** (`models/metrics.json`, all on the held-out corridor):
  - `mae` / `rmse` — regression error on the 0–10 score (lower is better; ~0.25 MAE = predictions
    land within a quarter-point).
  - `band_accuracy` — **% of segments the model puts in the correct Low/Med/High band.** This is
    the headline "accuracy rate" to quote to judges (it maps the regression onto the 3 colors a
    driver actually sees).
  - `roc_auc_high` — AUC for "is this High-risk (score ≥ 4)?" framed as a binary classifier.
- Show a **SHAP summary plot** in the pitch — it makes the model legible.
