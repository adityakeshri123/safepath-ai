# `training/spikes/` — isolated decision experiments

Throw-away, evidence-first experiments that live **outside** the serving path
(`app/`) and the training pipeline. A spike only *reads* the committed artifacts
under `models/` plus the shared feature/factor code, runs a measurement, and
writes numbers you can act on. Nothing here is imported by the API or the trainer.

---

## `gemma_predict_eval.py` — can **Gemma 4** be the offline risk *predictor*?

### What it measures

An apples-to-apples test of a **hosted Gemma 4** LLM used as a **numeric 0–10 risk
regressor**, scored against our trained **XGBoost** model as the ground truth. For
a reproducible sample of Bengaluru points spanning low/medium/high risk × all time
buckets × a few weathers, it:

1. Builds each point's feature row with the *same* `training.features` code the
   service uses, and takes `XGBoost.predict_score()` as ground truth (plus the
   SHAP-derived top factors via `app.predict`). **No retraining** — it loads the
   committed `models/risk-xgb.ubj`.
2. Renders that exact feature row into neutral natural language (the XGBoost score
   is **never** leaked) and asks Gemma for `{risk_score, band, top_factors}` as
   strict JSON, with `top_factors` constrained to the fixed `FactorCode` vocabulary.
3. Calls Gemma `GEMMA_EVAL_REPEATS` times per point (to measure determinism) and
   reports, vs XGBoost:
   - **Calibration** — MAE, RMSE, Pearson, Spearman
   - **Band agreement** — % where Gemma's band == `level_for(xgb_score)` + a 3×3
     confusion matrix
   - **Determinism** (decisive for a safety score) — mean within-point score
     stdev and band-flip rate across repeats
   - **Latency** — mean/median ms per hosted call
   - **Factor overlap** — mean Jaccard of Gemma's top factors vs SHAP's

### Stage 1 of a two-stage decision

This is **Stage 1**: a cheap, **optimistic upper bound**. Hosted Gemma via the
Gemini Developer API is *larger and better-resourced* than the on-device
**E2B/E4B** build that would actually run in offline mode. So:

> If hosted Gemma already fails the calibration/determinism bar here, the on-device
> build can only be **worse** — Stage 1 gives the *direction* of the decision cheaply.
> **Stage 2** (a real on-device E2B measurement) would only be worth doing to confirm
> the *magnitude* if Stage 1 looks borderline-viable.

It feeds the open decision in
`.claude/plan/offline-risk-gemma4-2026-07-11.md` (§1, §8): keep XGBoost as the
primary predictor with Gemma as explainer + Tier-3 cold-start fallback, **or**
promote Gemma to the offline scorer.

### How to run

Needs a populated repo-root `.env` (for `GEMINI_API_KEY`) and the committed model
artifacts under `models/` (already present).

```bash
cd services/ai-service
python -m pip install -r requirements.txt          # google-genai + xgboost + shap …
python -m training.spikes.gemma_predict_eval
```

If `GEMINI_API_KEY` is unset, the SDK is missing, or no Gemma model is served,
the script prints exactly what's missing + the exact re-run command and exits 0
(it never crashes).

### Config (env overrides — see `SpikeConfig`)

| Env var | Default | Meaning |
|---|---|---|
| `GEMMA_EVAL_MODEL` | *(auto)* | Hosted Gemma id. Empty → auto-pick the best **Gemma 4** instruct build from `client.models.list()`; falls back to the newest Gemma served and **says so in the report**. |
| `GEMMA_EVAL_SAMPLE_SIZE` | `40` | Points sampled (reproducibly). |
| `GEMMA_EVAL_REPEATS` | `3` | Gemma calls per point (determinism). |
| `GEMMA_EVAL_TEMPERATURE` | `0.2` | Sampling temperature. |
| `GEMMA_EVAL_SEED` | `42` | Seed for **sample** selection (not passed to the model, so run-to-run variance is measured honestly). |
| `GEMMA_EVAL_SLEEP_S` | `1.0` | Pacing delay between calls (rate-limit friendly; retries with backoff on 429/5xx). |
| `GEMMA_EVAL_RUN_LABEL` | *(utc stamp)* | Label used in the CSV filename. |

≈40 points × 3 repeats ≈ 120 calls — modest, to stay fast and within free-tier limits.

### Outputs

- `out/gemma_eval_<runstamp>.csv` — per-point rows (feature description, XGBoost
  score/band/factors, Gemma per-repeat scores/bands/factors, within-point stdev,
  band-flip, factor Jaccard).
- `out/gemma_eval_report.md` — metrics table, confusion matrix, example rows,
  **which model actually ran**, and a plain-English **verdict**. The same summary
  prints to stdout.

### Caveat (read before quoting the numbers)

The numbers are a **hosted, optimistic ceiling**, not the offline reality. On-device
E2B is smaller + quantized, so its calibration and determinism can only match or
trail these. Treat a *pass* here as "worth a Stage-2 on-device check", and a *fail*
here as "on-device will not clear the bar either".
