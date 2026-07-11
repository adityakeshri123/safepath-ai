# 01 · Product Vision

## The problem

Roads have *predictably* dangerous stretches — accident black spots, poorly lit
curves, high-collision junctions, stretches with heavy truck traffic. Government data
proves this: India records ~150,000+ road deaths a year, heavily concentrated on known
black spots. But that knowledge never reaches the driver **at the moment it matters**.

Google Maps optimizes for *fast*. Nobody optimizes for *safe*.

## The product

**SafePath AI** is a road-intelligence layer that:

1. **Predicts** accident risk for every road segment, conditioned on time, weather, and
   traffic — using historical accident data + a trained ML model.
2. **Warns** the driver in real time — the map turns red ahead, and an on-device AI
   voice explains *why* and what to do ("High-risk junction ahead: poor lighting and
   heavy truck traffic. Reduce speed.").
3. **Routes** around danger — offers a "safer route" alternative next to the fastest one.
4. **Reports** — drivers crowdsource live hazards (waterlogging, broken road, accident).
5. **Informs authorities** — a dashboard shows city-wide risk heatmaps + analytics so
   police and road agencies can prioritize fixes.

## Who it's for

| User | What they get |
|------|---------------|
| **Driver** (primary) | Live risk overlay, voice warnings, "why is this risky?", safer route |
| **Community** | Report + see live hazards from other drivers |
| **Police / road agency** | Heatmaps, black-spot analytics, hazard reports, trend data |
| **(Future) Fleets, logistics, insurers** | Risk API / SDK integration |

## The full feature set (product scope — all 9)

| # | Feature | What "done" means |
|---|---------|-------------------|
| 1 | **Google Maps integration** | Native Android app embeds Maps SDK; map is the main screen |
| 2 | **Risk heatmap overlay** | Colored risk (🟢🟡🔴) drawn over roads on the map |
| 3 | **Backend risk-scoring API** | `road-intelligence-service` serves risk scores + factors |
| 4 | **Gemma on-device explanations** | Gemma 4 (E2B) runs locally, turns score+factors into text |
| 5 | **Voice alerts** | Text-to-speech reads warnings hands-free while driving |
| 6 | **Offline fallback** | Cached risk tiles + last routes work with no network |
| 7 | **Community hazard reporting** | Drivers submit + see live hazards; feeds back into risk |
| 8 | **Safer route recommendation** | "Fastest vs Safest" — routes scored by cumulative risk |
| 9 | **Police & government dashboard** | React web app: heatmap, analytics, hazard queue |

## Why this wins for a Google/DeepMind hackathon

- **Builds *on* Google's platform** (Maps SDK) rather than around it.
- **Uses Gemma on-device** for the exact thing LLMs are good at (reasoning/explanation),
  not misused as a predictor — a technically credible story.
- **Real social impact** — road safety is a genuine, data-backed problem in India.
- **Clean separation of concerns** that judges can follow in one diagram.

## Stretch vision (say this in the pitch, don't build it)

Position SafePath not just as an app but as a **Road Intelligence SDK / API** that any
navigation, fleet-management, logistics, or insurance product could embed. The app is
the reference implementation; the `road-intelligence-service` is the real platform.
This reframes SafePath from "an app" to "infrastructure."

## Explicit non-goals

- Not modifying or plugging into the official Google Maps app (not possible).
- Not replacing turn-by-turn navigation quality — we augment it with a safety layer.
- Not using Gemma/an LLM to compute the numeric risk score.
