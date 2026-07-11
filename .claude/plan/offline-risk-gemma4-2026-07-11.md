# Offline-First Risk Prediction + Gemma 4 (2026-07-11)

**Ask:** (1) move on-device model from Gemma 3 → **Gemma 4** ✅ done (docs/code renamed);
(2) plan for **using Gemma for risk prediction in offline mode** — today Gemma only *summarises*
the risk.

**One-line verdict:** Yes to *offline-first prediction*, but **don't make Gemma the numeric
predictor.** The right offline predictor is **on-device XGBoost** (same model, exported to run
locally). Gemma 4 gets a **real prediction role too** — as the **cold-start heuristic fallback**
when we have no features and no cached score. This keeps our "XGBoost predicts, Gemma explains"
story intact while making Gemma genuinely contribute to prediction where it's actually good:
reasoning from sparse context.

---

## 1. Why NOT Gemma-as-primary-predictor (be honest about this)

Our firm rule (`CLAUDE.md`) says *"Never use an LLM as the predictor."* That rule is correct for
the **primary** score. Feeding 14 tabular features to Gemma 4 and asking for a 0–10 number:

| Problem | Consequence for SafePath |
|---|---|
| **Miscalibrated** | LLM numbers *sound* right but aren't monotonic/consistent — a road with worse features can score lower. Safety UX needs a stable ordering. |
| **Non-deterministic** | Same segment → different score across runs. The heatmap would flicker; two drivers see different risk. |
| **No SHAP / no factors** | We lose per-feature attribution. The entire "top-3 factors → Gemma explains them" pipeline (`predict.py`, `factors.py`) breaks — Gemma would be inventing *both* the score *and* the reasons. |
| **Latency + size** | E2B is ~GBs and 100s of ms–seconds per generation. Scoring every segment along a route is impractical. XGBoost is µs and KBs. |
| **Hackathon risk** | Our crisp narrative and the DeepMind rubric reward *genuine, correct* Gemma use. Using an LLM as a tabular regressor is the textbook wrong tool and judges will notice. |

**So:** Gemma predicts **only** where XGBoost *can't* run at all (no features/no data) — as an
explicitly low-confidence qualitative band, never overriding a real score.

---

## 2. Recommended architecture — a tiered offline risk engine

The device answers "how risky is this point *now*?" from the best source available, degrading
gracefully as connectivity/data disappear:

```
                         ┌──────────────── needs network ────────────────┐
Tier 0  ONLINE           │  Spring → ai-service: XGBoost + SHAP           │  authoritative
                         └───────────────────────────────────────────────┘
                                          │  offline / timeout ↓
Tier 1  CACHED           Room lookup: precomputed cell score+factors      exact, may be stale
        (mostly exists)  by H3 × time_bucket  (from /risk/heatmap cache)
                                          │  point not in cache ↓
Tier 2  ON-DEVICE XGB    Local XGBoost (ONNX) over cached features         fresh, live time/weather
        (NEW — the real  + ported factor mapping                          ← the actual offline predictor
         offline answer)
                                          │  no features at all ↓
Tier 3  GEMMA HEURISTIC  Gemma 4 reasons over whatever context exists      coarse band, LOW confidence
        (NEW — Gemma      (time, weather, road-name/type hints) → low/med/  ← Gemma's prediction role
         predicts here)   high band + confidence flag
                                          │  every tier ↓
EXPLAIN  Gemma 4          turns the chosen score + factors into speech     (unchanged, all tiers)
```

Key property: **whichever tier produced the score, Gemma 4 still does the natural-language
explanation** — so the driver experience is identical; only confidence/labeling changes.

---

## 3. The primary offline predictor: on-device XGBoost (Tier 2)

This is the piece that actually solves "predict offline." Two implementation routes — **A is
cheaper for the hackathon, B is the real engineering answer.** Recommend **A now, B if time.**

### Route A — *Expand the precomputed tile* (fast, low-risk)
Today `precomputed_risk.csv` ships `(h3, time_bucket, riskScore)` and the app caches heatmap
cells. Extend it so offline lookup covers factors + more context, no on-device inference needed:
- Precompute per `(h3 × time_bucket)`: **top-3 factor codes + weights** (already computed
  server-side in `_factor_detail_from_shap`), not just the score.
- Cache the enriched cells in Room (extend `HeatmapCellEntity` + the heatmap response).
- Offline `score(point)` → snap to H3 cell → return score + factors from Room → Gemma explains.
- **Covers Tiers 1 for any pre-fetched region.** Gap it leaves: brand-new points outside the
  cached tile, and live weather deltas — that's what Route B / Tier 3 handle.

### Route B — *Real on-device XGBoost* (the engineered offline predictor)
1. **Export** the trained XGBoost model → **ONNX** (`onnxmltools`/`skl2onnx`) or compact JSON
   tree dump. Model is tiny (KB–low-MB), ships in the APK / assets.
2. **Run** via **ONNX Runtime Mobile** (Android AAR) — deterministic, microsecond inference.
3. **Featurize on device:** port the pure parts of `training/features.py` to Kotlin. Needs
   local inputs, all shippable/cacheable:
   - black-spot anchors (small CSV → asset/Room) for `blackspot_proximity`,
   - road attributes (junction/speed/lanes/road_type) from cached OSM segments or the heatmap,
   - `time_bucket` from device clock; weather from last-known/cached (or device); traffic = the
     same synthetic prior we use server-side offline.
4. **Factors without server SHAP:** `factors.py::feature_to_factor` is **rule-based on feature
   values, not on SHAP** — port it to Kotlin and derive top factors from the largest feature
   contributions. (Alternatively ship precomputed per-cell factors from Route A.) This preserves
   the fixed factor vocabulary Gemma prompts depend on.

### Route B-Google — TF-DF / YDF → LiteRT (the Google-native on-device predictor, preferred over ONNX)
Instead of XGBoost→ONNX, train/convert to **TensorFlow Decision Forests (TF-DF)** / **Yggdrasil
Decision Forests (YDF)** — **Google's** gradient-boosted-trees library and the direct counterpart
to XGBoost. Same model family → same properties we need for a *safety* predictor: **calibrated,
deterministic, tiny (KBs), µs inference, built-in variable-importance** explainability. Trains on
our *identical* 14-feature dataset (a training-side swap in `services/ai-service`; featurization
unchanged) and exports to **LiteRT (TF Lite)** to run **on-device, offline** in the app — the same
runtime family as Gemma 4's LiteRT-LM. Net stack becomes **all Google: TF-DF + LiteRT + Gemma 4 +
Maps**. *Caveat:* verify the current TF-DF/YDF → LiteRT mobile export path (decision-forest ops on
mobile have had friction; YDF ships a C++ inference engine suited to Android) — worth a small spike.

*(Cloud alternative: Vertex AI / AutoML Tabular could replace the **server** XGBoost and may beat a
hand-tuned model — but it is cloud-only, so it cannot be the offline fallback. TabNet/Gemini Nano
don't beat GBTs for this tabular task.)*

> **Recommendation:** ship **Route A** first (it reuses server precompute and the existing Room
> cache — days not weeks). For the on-device predictor (Tier 2), prefer **Route B-Google
> (TF-DF/YDF → LiteRT)** over XGBoost→ONNX for a coherent all-Google stack. Either way the
> predictor stays a **gradient-boosted tree (XGBoost or TF-DF), never the LLM**.

---

## 4. Gemma 4's prediction role: the cold-start heuristic (Tier 3)

The **only** place Gemma produces a "prediction," and it's honest about being a guess.

**When:** offline **AND** no cached cell **AND** no on-device feature row (unknown road, no OSM
data, tile not fetched). Rare, but today this path just fails / shows nothing.

**What it does:** Gemma 4 reasons over whatever context exists and returns a **coarse band**, not
a number:
- Inputs: time-of-day/bucket, last-known weather, road name/type hint (from the map), and the
  fixed factor vocabulary as the allowed reasons.
- Output contract (structured, parsed): `{ band: low|medium|high, factors: [<vocab codes>],
  confidence: "low", basis: "heuristic" }`.
- **Guardrails:** never emits a numeric 0–10 score; band is mapped to a *mid-of-band* display
  value tagged **estimated**; confidence is always `low`; it can **never override** a Tier 0–2
  result; UI shows a distinct "estimated — no data for this road" treatment (not the same chip as
  a real score).

**Why this is legitimate Gemma use:** reasoning qualitatively from sparse, mixed context is
exactly what an LLM is good at — unlike calibrated tabular regression. It fills a gap XGBoost
*structurally cannot* (no features → no tree path) instead of competing with it.

---

## 5. Contract / data / code changes

| Area | Change |
|---|---|
| **ai-service** | `export_seed.py`/precompute: also emit **top-3 factors per (h3 × time_bucket)** (Route A). Add an **ONNX export** step for the model (Route B). |
| **API contract** (`04-api-spec.md`) | Heatmap cell response gains optional `factors[]` (so cached cells can explain offline). Score result gains a `basis: model\|cached\|estimated` + `confidence` field so the app can label degraded tiers. *(Run the `/update-api-contract` checklist — docs, OpenAPI, DTOs, Postman, Android/dashboard clients.)* |
| **Backend (Spring)** | Populate `factors[]` on heatmap cells; pass through `basis`/`confidence`. |
| **Android — data** | Extend `HeatmapCellEntity` + `HeatmapCell` with factors; ship black-spot anchors + (Route B) the ONNX model + featurization; add ONNX Runtime Mobile dep. |
| **Android — logic** | New `OfflineRiskEngine` implementing the tier cascade; `RiskRepository.score()` falls through Tier 1→2→3 on `IOException` instead of returning null. `GemmaExplainer` gains a `estimateBand()` method for Tier 3 (separate from `explain()`), with its own strict output contract. |
| **CLAUDE.md / persona** | Add a **carve-out** to the "Gemma never predicts" rule: *"Gemma may produce a low-confidence qualitative band ONLY as the offline cold-start fallback (Tier 3), never a numeric score, never overriding XGBoost."* |

---

## 6. Gemma 4 on-device migration notes (verify vs current Google AI Edge docs)

- **Gemma 4** ships phone-friendly **E2B / E4B** variants (efficient, PLE). Use **E2B** for the
  demo (smallest; E4B if the device has headroom). Bundle ~1–3 GB quantized — still pushed to the
  device, **not** in the APK (unchanged from today).
- **Runtime shift:** the **MediaPipe LLM Inference API** we use (`tasks-genai:0.10.24`) is now
  **maintenance-only**; Google recommends **LiteRT-LM** (`.litertlm`) for new work. For minimal
  change, a `gemma-4-E2B-it-web.task` still loads on the current MediaPipe path — the generic
  `gemma.task` filename and `GemmaExplainer` load logic need **no code change**. Plan a follow-up
  spike to move to LiteRT-LM (better perf, NPU/GPU delegation) once the feature works.
- **No functional code change for the rename** — `GemmaExplainer` is model-agnostic; just push a
  Gemma 4 bundle as `gemma.task`. Re-verify prompt behavior (Gemma 4 may follow the co-pilot
  rules differently; retune `assets/gemma_copilot_rules.md` if summaries drift).

---

## 7. Phased implementation

1. **Rename → Gemma 4** ✅ (this change). Push a Gemma 4 E2B `.task`, re-verify explanations.
2. **Route A precompute + cache factors** — enrich tile, extend Room, offline `score()` reads
   cell factors. Delivers offline explanations for any pre-fetched region.
3. **Tier cascade in `OfflineRiskEngine`** — wire Tier 1 lookup + graceful fallthrough; add
   `basis`/`confidence` labeling in the UI.
4. **Tier 3 Gemma heuristic** — `estimateBand()` with structured output + guardrails + distinct
   "estimated" UI. *(This is the "Gemma predicts offline" deliverable.)*
5. **(Stretch) Route B on-device XGBoost** — ONNX export + ONNX Runtime Mobile + Kotlin
   featurization/factor mapping for fresh arbitrary-point offline scoring.
6. **(Stretch) LiteRT-LM migration** for Gemma 4.

---

## 8. Open decisions (need your call)

- **Scope of "Gemma predicts":** adopt the **recommended** design (Gemma = Tier-3 cold-start
  fallback only, XGBoost stays primary) — or do you specifically want Gemma as the primary
  offline scorer despite §1? The whole implementation forks here.
- **Route A vs B** for the primary offline predictor (recommend A first, B as stretch).
- **Contract change** for `factors[]` + `basis`/`confidence` — OK to open the frozen contract?

**Demo angle either way:** "Driver goes into a tunnel / loses signal → SafePath *still* scores
the road ahead and Gemma still speaks the warning" is a strong offline-first wow, and it's
*honest* because a real (XGBoost/cached) score drives it, with Gemma degrading gracefully only
when there's genuinely no data.

---

## 9. Stage-1 result (2026-07-11) — Gemma-as-predictor: **NO** (decision resolved)

Ran the config-driven spike (`training/spikes/gemma_predict_eval.py`) — Gemma scores a road from
the SAME feature row XGBoost sees (rendered to neutral language; XGBoost score never leaked),
ground truth = committed `models/risk-xgb.ubj`.

- **Model:** `gemma-4-31b-it` (hosted, the *optimistic upper bound* — larger than on-device E2B).
  Note: **E2B/E4B are not served on the hosted API** (on-device only); `gemma-4-26b-a4b-it`
  returns `500 INTERNAL`. So `31b-it` is the only usable hosted Gemma 4.
- **Sample:** small — 2 full points + 1 partial (the 31b's **23–36 s/call** latency truncated the
  run at a wall-clock guard). n is thin, but effect sizes are large and consistent:

| Point | XGBoost | Gemma (3 repeats) | Miss | Determinism |
|---|---|---|---|---|
| on_blackspot | 6.3 **medium** | 7.53 **high** (7.2/8.2/7.2) | +1.2, band ↑ | sd 0.47 |
| near_blackspot | 4.8 **medium** | 6.17 **medium** (6.5/6.5/5.5) | +1.4, band ok | sd 0.47 |
| away (low-risk) | 1.9 **low** | ~4.07 **medium** | +2.2, band ↑ | **band FLIPPED across repeats** |

- **Calibration:** systematic **over-prediction** (+1.2 → +2.2, worst on low-risk roads) → false
  alarms on safe roads. Band agreement ~33–50%.
- **Determinism:** within-point stdev ≈ **0.47** (up to a full-point swing on identical input), and
  a **band flip** across repeats on the low-risk point → heatmap flicker; two drivers, two risks.
- **Latency:** 23–36 s/call hosted — unusable for per-segment real-time (on-device differs, but the
  calibration/determinism faults remain).
- (Pearson/Spearman = 1.00 in the auto-report is an **n=2 artifact** — ignore.)

**Verdict:** confirms **XGBoost/TF-DF stays the predictor; Gemma is explainer + Tier-3 cold-start
fallback only** — matching CLAUDE.md's rule. Hosted is the *optimistic ceiling*; the on-device E2B
that would actually ship can only be **worse** on calibration/determinism. A larger sample would
firm the exact numbers, not the direction. The genuinely decision-relevant next test is **Stage 2
(real on-device E2B)** — but only for the *explainer/fallback* role, not as predictor.

Report + data: `services/ai-service/training/spikes/out/gemma_eval_report.md` (+ `.csv`).
