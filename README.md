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
  android/                      # Kotlin (or Flutter) driver app · Maps SDK · Gemma · voice
  dashboard/                    # React police/government dashboard
services/
  road-intelligence-service/    # Spring Boot — orchestration, DB, routing, hazards, dashboard
  ai-service/                   # Python FastAPI — risk model serving + training pipeline
docker-compose.yml              # postgres(PostGIS) + ai-service + backend + dashboard
```

**Firm rule:** all AI/ML is Python (`ai-service`); all backend logic is Spring
(`road-intelligence-service`); apps call only Spring; everything runs on Docker.

## Getting started

```bash
docker compose up          # postgres + ai-service + backend + dashboard
# Android/Flutter app runs separately on a device/emulator.
```

## Docs & plan

Design docs live in [`.claude/docs/`](.claude/docs/) and the ordered execution plan in
[`.claude/plan/`](.claude/plan/). Start with [`CLAUDE.md`](CLAUDE.md).

## Status

🚧 Early. See [`.claude/plan/README.md`](.claude/plan/README.md) for the build order.
