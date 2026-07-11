# Phase 2 · AI Experience (the "wow")

**Goal:** on-device Gemma explains risk in natural language and speaks it hands-free.
This is the hero moment for the demo.

## Ordered tasks `[android-engineer + ui-ux-designer]`

1. [ ] **Gemma spike first (de-risk early).** Get Gemma 4 (E2B) running on a **real device**
       via **MediaPipe LLM Inference** (Kotlin). Confirm latency is acceptable before
       building UI on top. If on-device is flaky, fall back to the Gemini API for the
       explanation (still Google) but keep pushing on-device — it's the differentiator.
2. [ ] Prompt template: map API factor codes → a stable prompt
       (e.g. `"Warn a driver. Risk {level}. Factors: {factors}. One short sentence + advice."`).
3. [ ] "⚠ High-risk ahead — **Why?**" tap → Gemma generates the explanation from the
       `/risk/score` factors (feature 4).
4. [ ] **Voice alerts** (feature 5): `TextToSpeech` reads the warning; `SpeechRecognizer`
       powers "Ask AI" (free-form driver questions answered by Gemma over the risk context).
5. [ ] **Proximity trigger**: warn *before* the driver reaches a high-risk segment; debounce
       so it fires once per zone.
6. [ ] Cache the demo segment's explanation as a fallback for the live demo.

## Dependencies
Phase 1 (the app must already show risk and have `/risk/score` factors available).

## Definition of done
- Tapping "Why?" returns a natural-language explanation generated **on-device**.
- Approaching a red zone triggers a **spoken** warning without touching the phone.
- "Ask AI" answers a free-form question ("is this safe at night with kids?") sensibly.

## Deliverable / milestone
**Drive toward a red zone → the phone speaks a Gemma-generated warning; tap "Why?" for the
on-device explanation.** This is the moment that wins the room — protect it (real device,
pre-downloaded model, cached fallback).
