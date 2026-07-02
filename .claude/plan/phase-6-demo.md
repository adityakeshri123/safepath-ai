# Phase 6 · Demo & Pitch

**Goal:** a rehearsed, bulletproof demo + the pitch narrative. Full script:
[`../docs/06-demo-and-pitch.md`](../docs/06-demo-and-pitch.md).

## Ordered tasks `[all — led by whoever presents]`

1. [x] Lock the **demo dataset** and a known route so risk zones are guaranteed to appear.
       *Locked in `docs/demo-runbook.md` §1: seeded dataset + Koramangala Sony World →
       Electronic City via the Silk Board red zone.*
2. [x] **Mock GPS / fixed location** so the proximity warning fires on cue.
       *DEBUG-only "Demo" chip replays a scripted 33-fix drive through Silk Board
       (`DemoDriveSimulator`); replayable, warning re-arms each run.*
3. [x] Pre-download the Gemma model on the demo device; **cache** the demo segment's
       explanation as a fallback.
       *Per-cell explanation wording cache (`ExplanationStore`, Room) + built-in canned Silk
       Board wording; Gemma pre-download step is in the runbook checklist (device step).*
4. [ ] **Pre-record** the full happy path as a backup video (network/device insurance).
       *Human task — recording commands in runbook §5; record after final rehearsal.*
5. [x] Keep a **Postman mock** of the API running as backup if the live backend hiccups.
       *Mock server on the road-intelligence collection with 10 real captured example
       responses (private; URL + usage in runbook §5).*
6. [ ] Rehearse the 3-minute flow (app risk → safer route → spoken warning → "Why?" →
       offline + hazard → dashboard).
       *Human task — operator script ready in runbook §3.*
7. [x] Prepare answers to the 4 judge questions (data reality, why-an-LLM, vs Waze/Maps,
       validation) — see `docs/06-demo-and-pitch.md`.
       *Written out in runbook §6.*
8. [ ] Rehearse the **stretch/platform** line (Road Intelligence SDK/API).
       *Human task — the line is scripted at the end of runbook §3.*

## Dependencies
Phases 1–5 (the product must work). Backup video after Phase 5 is stable.

## Definition of done
- The 3-minute demo runs start to finish without touching code.
- A fallback video exists; the mock backend can stand in if needed.
- Everyone can answer the 4 judge questions crisply.

## Deliverable / milestone
**A rehearsed 3-minute live demo with a recorded fallback and a tight pitch.**
