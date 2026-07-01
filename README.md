# SafePath AI

> Road-risk prediction + on-device AI guidance on Google Maps, plus a government safety
> dashboard. **XGBoost predicts, Gemma explains, Maps shows.**

Built for the Google DeepMind Bangalore Hackathon. SafePath AI predicts accident risk on
road segments from government/open accident data, warns drivers in real time with
on-device AI voice guidance, recommends safer routes, and gives authorities a live risk
dashboard.

## Monorepo

```
apps/
  android/                      # Kotlin driver app · Maps SDK · Gemma · voice
  dashboard/                    # React police/government dashboard
services/
  road-intelligence-service/    # Spring Boot — orchestration, DB, routing, hazards, dashboard
  ai-service/                   # Python FastAPI — risk model serving + training pipeline
docker-compose.yml              # postgres(PostGIS) + ai-service + backend + dashboard
```

**Firm rule:** all AI/ML is Python (`ai-service`); all backend logic is Spring
(`road-intelligence-service`); apps call only Spring; everything runs on Docker.

## Quick start

Prerequisites: **Docker Desktop**, plus **JDK 21 / Node 20 / Python 3.11** for local dev,
and **Android Studio** (a physical device is best for on-device Gemma). Full per-OS steps,
single-service dev, Android setup, and troubleshooting: **[SETUP.md](SETUP.md)**.

```bash
gh repo clone keshriaditya123/safepath-ai   # or git clone via SSH/HTTPS
cd safepath-ai
cp .env.example .env          # then fill in Google Maps + (optional) Gemini keys
docker compose up --build     # postgres + ai-service + backend + dashboard
```
Or with the Makefile: `make setup && make up` (`make help` lists all targets).

| Service | URL |
|---------|-----|
| ai-service | http://localhost:8000/health |
| backend | http://localhost:8080/api/v1 |
| dashboard | http://localhost:5173 |

The Android app runs from Android Studio (open `apps/android/`) — see [SETUP.md](SETUP.md).

> This is the setup **contract**; it becomes fully runnable after Phase 0 scaffolding
> (`.claude/plan/phase-0-foundation.md`).

## Docs & plan

Design docs live in [`.claude/docs/`](.claude/docs/) and the ordered execution plan in
[`.claude/plan/`](.claude/plan/). Start with [`CLAUDE.md`](CLAUDE.md).

## Status

🚧 Early. See [`.claude/plan/README.md`](.claude/plan/README.md) for the build order.
