# Phase 6 · Demo & Pitch

**Goal:** a rehearsed, bulletproof demo + the pitch narrative. Full script:
[`../docs/06-demo-and-pitch.md`](../docs/06-demo-and-pitch.md).

## Ordered tasks `[all — led by whoever presents]`

1. [ ] Lock the **demo dataset** and a known route so risk zones are guaranteed to appear.
2. [ ] **Mock GPS / fixed location** so the proximity warning fires on cue.
3. [ ] Pre-download the Gemma model on the demo device; **cache** the demo segment's
       explanation as a fallback.
4. [ ] **Pre-record** the full happy path as a backup video (network/device insurance).
5. [ ] Keep a **Postman mock** of the API running as backup if the live backend hiccups.
6. [ ] Rehearse the 3-minute flow (app risk → safer route → spoken warning → "Why?" →
       offline + hazard → dashboard).
7. [ ] Prepare answers to the 4 judge questions (data reality, why-an-LLM, vs Waze/Maps,
       validation) — see `docs/06-demo-and-pitch.md`.
8. [ ] Rehearse the **stretch/platform** line (Road Intelligence SDK/API).

## Dependencies
Phases 1–5 (the product must work). Backup video after Phase 5 is stable.

## Definition of done
- The 3-minute demo runs start to finish without touching code.
- A fallback video exists; the mock backend can stand in if needed.
- Everyone can answer the 4 judge questions crisply.

## Deliverable / milestone
**A rehearsed 3-minute live demo with a recorded fallback and a tight pitch.**
