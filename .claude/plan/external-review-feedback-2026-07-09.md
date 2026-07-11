# External Review vs Phase 7 — Data Pipeline · Training · Scraping (2026-07-09)

**Scope:** compare *only* the **AI data pipeline**, **model training**, and **data scraping**
approach in the shared Google Doc against our
[`phase-7-real-data-ingestion.md`](phase-7-real-data-ingestion.md). Demo/UX/dashboard/infra
feedback is out of scope by request.

**Source note:** the Google Doc (Tab 2) is a pasted AI-chat transcript that *re-derives our own
architecture* and ends on the question *"how to get real data instead of dummy data."* The two
`chatgpt.com/share/...` links are login-gated (not retrievable). So the doc reflects a
**pre-Phase-7 snapshot** of our design, not an independent alternative pipeline.

---

## TL;DR

> Same pipeline, same training method — **different maturity.** The doc describes the pipeline
> running on **synthetic road segments** and lists real sources as *future intent* ("OSM later",
> "accident table empty now, future ingestion"). Phase 7 has **executed** that intent: real OSM
> network, real gov + news anchors, retrained. On these three axes there is **one** genuinely
> adoptable gap: **real traffic-density scraping** (still synthetic in both). Everything else,
> we're ahead of the doc.

---

## 1. Data scraping / sourcing

| | Google Doc (intent / pre-Phase-7) | Our Phase 7 (executed) |
|---|---|---|
| **Road network** | "synthetic segments now, **OSM later**" | ✅ **OSM Overpass live-fetched**, 9,503 real segments, IDs `osm_<corridor>_<wayid>`, committed to `training/data/osm/segments.parquet` (+ raw JSON provenance) |
| **Black spots / accidents** | lists BTP, **MoRTH**, news, **data.gov.in** as sources | ✅ **BTP "Station-wise Crashes 2024"** (keyless CKAN CSV via OpenCity) ingested. ❗**Honest finding:** MoRTH & data.gov.in are **PDFs/aggregates, not row-level CSV** — can't scrape row-level; used jurisdiction-level BTP mapped to corridor centroids w/ documented severity split |
| **News → records** | "news reports" (unspecified how) | ✅ **Gemini structured extraction** (`google-genai==2.8.0`, `gemini-2.5-flash`, JSON schema, Bengaluru-clip, normalized severity/time) via `collect.py --news` + `/extract/news` |
| **Weather / context** | listed as a model feature | ✅ **OpenWeather scraped at runtime** in Spring (`WeatherEnricher`), not baked into training |
| **Traffic density** | listed as a dynamic model feature | ❌ **Not scraped — still synthetic** (Google Roads deferred). *See §4.* |
| **Scraping discipline** | not specified | ✅ **"collect once → commit → offline Docker build"** — Overpass is **not** called per build; raw inputs committed; `source` column tags every row `curated\|gov\|news`; each module **degrades to synthetic when its key is absent** |

**Net:** the doc *names* sources aspirationally; we *implemented* them **and** discovered which
are actually scrapable (BTP CKAN ✅; MoRTH/data.gov.in ❌ PDF). Our scraping adds provenance
tagging, one-shot-commit, and graceful key-gated fallback the doc doesn't mention.

---

## 2. Data pipeline

Both describe the **same skeleton** — because the doc is derived from our design:

```
collect → feature-engineer (14) → label → XGBoost train → SHAP → precompute (segment × time-bucket) → export to seed
        [ Docker BUILD time ]                                                                          [ Postgres RUNTIME ]
```

| Aspect | Google Doc | Our Phase 7 | Delta |
|---|---|---|---|
| Pipeline shape | identical | identical | none — validates the design |
| Build-time train | "train at Docker build, seed=42" | same (`RUN python -m training.train` in Dockerfile) | none |
| Pipeline **input** | curated black spots **+ synthetic segments** | curated + **gov + news** anchors over **real OSM** segments | **real vs synthetic** |
| Storage model | "seed CSVs, synthetic now" | committed `training/data/` (blackspots.csv `source` col; `osm/segments.parquet`; raw `gov/*.csv`); `models/` gitignored; Postgres seeded via `export_seed.py` | **explicit provenance + one-shot commit** |
| Static vs dynamic split | static baked offline; dynamic (weather/traffic/hazard) per-request | same — **dynamic context computed at inference in Spring**, not scraped into training | none (same design) |

**Net:** the pipeline design is the **same**; the difference is *what flows through it*. Phase 7
swaps the data source under the unchanged pipeline (exactly its stated goal) — the doc still shows
synthetic segments feeding it.

---

## 3. Training / model method

Essentially **identical** — no divergence:

| | Google Doc | Our Phase 7 |
|---|---|---|
| Model | XGBoost + SHAP, seed=42 deterministic | same |
| Features | 14 (static per-segment + dynamic per-request) | same 14 |
| Target | regression 0–10, bucketed low/med/high | same |
| Explainability | SHAP top-3 from fixed factor vocabulary | same (SHAP #1 now `blackspot_proximity`) |
| Validation | (geo hold-out, from `03-data-and-model.md`) | ✅ geo hold-out on `electronic_city`; **MAE 0.333→0.249, RMSE 0.476→0.313**; `comparison`/`labelBasis` in `metrics.json` |

**Net:** the doc describes our training method accurately; the only addition Phase 7 brings is
**actually reporting the real-vs-synthetic improvement** on a held-out corridor. Nothing to adopt.

---

## 4. The one adoptable gap (within scope): real traffic-density scraping

The doc lists **traffic density** as a dynamic model feature. We currently feed it **synthetic**
values (Phase 7 item 4 note: *"Traffic via Google Roads NOT done — stays synthetic prior"*). This
is the single place, on the pipeline/training/scraping axes, where the doc's feature list implies
real data we don't yet scrape.

**Recommendation:** mirror exactly how weather was done — add a **runtime traffic enricher** in
Spring (Google Roads / Directions `traffic_model`) that fills `context.traffic` before `/predict`,
degrading to synthetic when the key/quota is absent. It's *inference-time enrichment*, not a
training-data scrape (same pattern as `WeatherEnricher`). Blocked today by the **Google Maps
billing** issue (`REQUEST_DENIED`) — same key family as Directions.

*(Also noted, not solvable from the doc: the `accident` table remains aggregate-anchored because
row-level Bengaluru open data is PDF, not CSV — the doc calls this "future ingestion" too.)*

---

## Bottom line

- **Data pipeline & training:** the doc and Phase 7 are the **same approach** — the doc is a
  snapshot of our own design. Phase 7 is simply the *executed, real-data* version (synthetic → OSM
  + gov + news, retrained, measured).
- **Scraping:** Phase 7 is **ahead** — real Overpass/CKAN/Gemini collectors with provenance +
  commit-once discipline, plus the honest finding that MoRTH/data.gov.in aren't row-level.
- **Only genuinely new item on these axes:** scrape **real traffic** as a runtime context
  enricher (§4), mirroring the weather pattern — gated on Maps billing.
