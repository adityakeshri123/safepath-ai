# SafePath AI — Demo Runbook

Operational script for the 3-minute live demo. The narrative and judging alignment live in
[`.claude/docs/06-demo-and-pitch.md`](../.claude/docs/06-demo-and-pitch.md); this file is
what the presenter actually executes, in order, with every cue and every fallback.

---

## 1. The locked demo dataset & route

Everything below is **guaranteed by the committed seed data** (deterministic on any fresh
checkout — `docker compose down -v && docker compose up` reseeds identically):

| What | Value |
|---|---|
| Seeded rows | 15 black spots · 441 road segments · 1,764 precomputed risk rows · **7 demo hazards** |
| Top black spot | **Silk Board Junction — 9.5 (high)**, then Electronic City Hosur Rd 9.3, KR Puram 8.5 |
| Guaranteed red zone | Silk Board (12.9172, 77.6238) — heatmap cell `886189266bfffff`, score 8.0 high |
| Live score at Silk Board | `/risk/score` → **9.1 high**, factors `accident_blackspot` + `active_hazard` |
| Demo hazards | 7 active (waterlogging @ Silk Board ×6 votes, accident @ Kadubeesanahalli ×8, pothole @ Marathahalli, construction @ Ecospace, waterlogging @ HSR Agara, pothole @ Koramangala, poor_visibility @ E-City) |

**The locked route:** Koramangala Sony World Junction **(12.9352, 77.6245)** →
Electronic City **(12.8452, 77.6602)**. It runs south down Hosur Road **through the Silk
Board red zone**, so: the risk overlay shows red on the way, the proximity warning fires
approaching Silk Board, and Fastest-vs-Safest differ meaningfully.

## 2. Pre-demo checklist (T-60 min)

**Laptop (backend + dashboard)**
- [ ] `docker compose up -d` → wait until `curl localhost:8080/actuator/health` returns `UP`.
- [ ] If the DB was fiddled with during rehearsal: `docker compose down -v && docker compose up -d`
      (fresh volume = pristine demo dataset).
- [ ] Dashboard on `http://localhost:5173` shows: KPIs, 7 hazards in the queue, heatmap.
- [ ] Laptop + phone on the **same Wi-Fi / hotspot**; app's `BASE_URL` points at the laptop's IP.

**Phone (driver app)**
- [ ] Build installed from Android Studio (`:app:assembleDebug`), `MAPS_API_KEY` set in `local.properties`.
- [ ] **Gemma pre-downloaded:** push the model bundle once — `adb push gemma.task /data/local/tmp/`
      (without it the app still demos via the built-in template/canned explanation).
- [ ] Mic + location permissions granted (run the app once and accept).
- [ ] **Prime the offline cache while online:** pan the map over Bengaluru, request the locked
      route once, tap the Silk Board cell once (caches the heatmap, the route, and the explanation).
- [ ] Volume UP. Do-not-disturb OFF.

## 3. The 3-minute flow (operator actions)

| # | Say (cue) | Do |
|---|---|---|
| 1 | "Real accident-risk prediction over Bengaluru" | Open app → map loads with 🟢🟡🔴 overlay + hazard markers |
| 2 | "Same destination, far less risk" | Long-press Electronic City → **Fastest vs Safest** card; tap Safest — polyline recolors, red sub-segment visible |
| 3 | "The phone warns you *before* the danger" | Enable **Demo mode** (debug builds only — see §4): scripted GPS drives toward Silk Board → phone **speaks** the warning on cue |
| 4 | "Runs entirely on the phone — private, powered by Gemma" | Tap **⚠ Why?** → explanation sheet opens instantly (cached/canned), Gemma refines it live |
| 5 | "Offline-first — airplane mode" | Toggle airplane mode → offline banner; map + route still render from cache; **report a hazard** → "saved, will sync"; re-enable network → it syncs + appears |
| 6 | "What the authority sees" | Cut to dashboard: KPI bump, the new hazard in the triage queue (30 s auto-refresh), city heatmap |

Close with the platform line: *"The app is the reference implementation — the real product
is the **Road Intelligence API** underneath. Any navigation, fleet, or insurance app can
embed it; with iRAD government data and driver trajectories the model only gets sharper."*

## 4. Demo mode (mock GPS)

Debug builds include a **Demo mode** toggle that replays a scripted drive from Koramangala
Sony World south through Silk Board (33 fixes at 1/second — a 40 km/h drive time-compressed
to ~33 s of stage time). It is OFF by default, absent from release builds, and only fakes
the *location* — scoring, explanation, and voice run exactly as live.

Operation:
1. Long-press Electronic City to set the destination first (manual — it's part of the demo).
2. Tap the **Demo** chip (car icon, top-right) → it flips to "Demo on" and the driver
   marker starts driving itself from Sony World Junction.
3. ~20 s in (≈310 m from the red zone) the phone **speaks the warning** — instantly, via the
   built-in Silk Board wording; no Gemma latency on stage.
4. Tap the chip again to stop (real GPS resumes). **Stop → start replays from the top and
   re-arms the warning**, so it fires on every run.

## 5. Fallback layers (in order)

1. **Backend hiccup →** restart: `docker compose restart backend` (~20 s). The app keeps
   working from its offline cache while it comes back; the dashboard self-heals on its next poll.
2. **Postman mock (contract-faithful stand-in)** — mock server on the
   `SafePath AI · road-intelligence-service` collection, loaded with **real captured
   responses** (heatmap, Silk Board score, routes, 7 hazards, dashboard summary):
   - URL: `https://ab02696d-43f9-4518-95af-2c0109368404.mock.pstmn.io`
   - It is **private**: calls need an `x-api-key: <POSTMAN_API_KEY>` header. To let the
     dashboard/app hit it directly during a demo, flip it to public in the Postman app
     (Mock servers → demo backup mock → Edit) — do this only for the demo window.
   - Dashboard against the mock: `VITE_API_BASE_URL=https://…mock.pstmn.io/api/v1 npm run dev`.
3. **Backup video** (record after final rehearsal, phone + dashboard in one take):
   - Phone: `adb shell screenrecord /sdcard/demo.mp4` (3-min limit per file — start it at step 1),
     then `adb pull /sdcard/demo.mp4`.
   - Laptop/dashboard: QuickTime → New Screen Recording.
   - Keep the file **local on the presenting laptop** (don't rely on the venue network).

## 6. Judge Q&A (the four expected questions)

**Q1 — "Is this real data?"**
> Honest answer: the pipeline is real, the demo dataset is curated + synthetic. The black
> spots are modeled on Bengaluru's actual notorious corridors (Silk Board, ORR, Hosur Road);
> the training pipeline is deterministic and swaps to real government/iRAD/OSM data with
> zero schema change — that's the next phase, already scaffolded. We validate honestly:
> geographic hold-out (train without Electronic City, test on it) — MAE 0.331 on a 0–10 scale.

**Q2 — "Why is there an LLM in a prediction system?"**
> There isn't — that's the point. **XGBoost predicts** (tabular data is where gradient
> boosting beats deep nets), SHAP says *why*, and **Gemma only translates** score + factors
> into a calm spoken sentence, fully on-device: no network, no latency dependency, private.
> The LLM never touches the number.

**Q3 — "How is this different from Waze / Google Maps?"**
> They're **reactive**: they know about the jam or the crash *after* it happens. We're
> **predictive**: this junction at 9 pm in rain is dangerous *before* anything happens,
> because five years of accidents say so. Maps optimizes for time; we optimize for *risk*
> — and we give authorities the same intelligence to fix the road, not just avoid it.

**Q4 — "How do you validate the model?"**
> Geographic hold-out, not random split — random splits leak neighboring segments. We hold
> out an entire corridor (Electronic City), train on the rest of the city, and predict the
> held-out corridor: MAE 0.331. Plus sanity checks: SHAP factor weights match known causes
> (blackspot proximity, junctions, night hours), and the demo's scores are precomputed and
> auditable in Postgres.

## 7. What is deliberately NOT in the demo

- Live weather/traffic feeds (needs API keys — Phase 7; the API contract already accepts them).
- Auth (open endpoints, disclosed as hackathon scope).
- Real accident records (Phase 7 swaps the seed source; schema is final today).
