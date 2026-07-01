# 06 · Demo & Pitch

## The narrative (30 seconds)

> "Google Maps gets you there *fast*. Nobody gets you there *safe*. 150,000 Indians die
> on roads every year — mostly on roads we already *know* are dangerous. **SafePath AI**
> predicts road risk from government accident data, warns you before you reach the danger
> with an on-device AI voice, and routes you around it. And it gives the authorities a
> live map of where to act."

## Demo flow (scripted, ~3 minutes)

1. **Open the app** → Google Maps loads, roads are colored 🟢🟡🔴. *"This is real
   accident-risk prediction over Bengaluru."* (features 1, 2, 3)
2. **Start a route** → show **Fastest vs Safest**; the safest avoids a red corridor.
   *"Same destination, far less risk."* (feature 8)
3. **Approach a red zone** → phone **speaks**: *"High-risk junction ahead — poor lighting
   and heavy truck traffic. Reduce speed."* (features 4, 5)
4. **Tap "Why?"** → Gemma's on-device explanation. *"This runs entirely on the phone —
   no network, private, powered by Gemma."* (feature 4)
5. **Toggle airplane mode** → app still works from cache; drop a **hazard report**;
   *"queued offline, syncs later."* (features 6, 7)
6. **Cut to the dashboard** → city heatmap + top black spots + the hazard we just filed.
   *"This is what a traffic authority sees."* (feature 9)

## Judging alignment

| Likely criterion | How we hit it |
|------------------|---------------|
| Use of Google tech | Maps SDK, Directions/Roads API, **Gemma on-device** |
| Technical depth | Two-brain (XGBoost + SHAP + Gemma), spatial DB, offline sync |
| Impact | Road safety — quantified, real Indian data |
| Completeness | End-to-end: data → model → API → app → dashboard |
| Innovation | Safety-optimized routing + on-device explainable AI |
| Presentation | Clean architecture that fits one diagram; live "wow" moment |

## Risk management for the live demo

- **Pre-record** the full happy path as a fallback video in case of network/device issues.
- **Seed a fixed demo dataset** + a known route so risk zones are guaranteed to appear.
- **Hardcode a stable location** (or mock GPS) so the proximity warning fires on cue.
- Have Gemma's explanation **cached** for the demo segment in case on-device latency lags.
- Keep a **Postman mock** of the API running as backup if the live backend hiccups.

## What to say about the future (the platform play)

> "The app is the reference implementation. The real product is the **Road Intelligence
> API** underneath — any navigation, fleet, logistics, or insurance app could embed it.
> With richer government data (iRAD) and driver trajectories, the model only gets sharper."

## One-liner for the submission

**SafePath AI — road-risk prediction + on-device AI guidance on Google Maps, plus a
government safety dashboard. XGBoost predicts, Gemma explains, Maps shows.**
