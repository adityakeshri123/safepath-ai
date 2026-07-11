# SafePath AI

AI-powered road-safety navigation. Predicts accident risk on road segments from
government/open accident data, warns drivers in real time with on-device AI voice
guidance, recommends safer routes, and gives authorities a risk dashboard.

Built for the **Google DeepMind Bangalore Hackathon**.

## The one-line architecture

> **XGBoost predicts the risk. Gemma explains it. Google Maps shows it.**

A classical gradient-boosted model does the numeric risk prediction from structured data
(it's best at tabular problems). On-device **Gemma 4** turns the score + top factors into
natural-language voice guidance. Never use an LLM as the predictor.

## Firm rules (do not violate)

1. **All AI/ML is Python.** It lives in `services/ai-service` (a FastAPI app) — data
   collection, feature engineering, XGBoost training, SHAP, and inference.
2. **All backend/business logic is Spring Boot** (`services/road-intelligence-service`) —
   orchestration, DB, routing, hazards, dashboard, auth.
3. **They talk over HTTP.** Spring calls the AI service for scoring. The apps (Android,
   dashboard) call **only** Spring — never the AI service directly.
4. **Everything runs on Docker.** `docker compose up` brings the whole stack up locally.
5. **Contract-first.** The API contract (`04-api-spec.md`) is frozen early; all tracks
   build against it (mock first, live later).

## Monorepo layout

```
safepath-ai/
├── apps/
│   ├── android/                      # Kotlin driver app · Maps SDK · Gemma · voice
│   └── dashboard/                    # React police/govt dashboard
├── services/
│   ├── road-intelligence-service/    # Spring Boot — orchestration, DB, routing, hazards, dashboard
│   └── ai-service/                   # Python FastAPI — risk model serving + training pipeline
│       ├── app/                      #   FastAPI inference API (loads the trained model)
│       ├── training/                 #   data collection · feature eng · XGBoost train · precompute
│       ├── data/                     #   raw + processed datasets (committed for the demo)
│       └── models/                   #   exported model artifact + feature_schema.json
├── docs/                             # public docs
├── docker-compose.yml                # postgres(PostGIS) + ai-service + backend + dashboard
└── README.md
```

Plain Git monorepo (no Turborepo/Nx — those are JS-only; our stack is Kotlin + Java +
Python + React). Each sub-project has its own build system and talks over HTTP.

## Docs — read these first

| Doc | What's in it |
|-----|--------------|
| [`.claude/docs/01-product-vision.md`](.claude/docs/01-product-vision.md) | Problem, users, the 9 features, stretch vision |
| [`.claude/docs/02-architecture.md`](.claude/docs/02-architecture.md) | System diagram, service split, data flow, tech stack |
| [`.claude/docs/03-data-and-model.md`](.claude/docs/03-data-and-model.md) | Data sources, features, model, risk-scoring method |
| [`.claude/docs/04-api-spec.md`](.claude/docs/04-api-spec.md) | Spring public API contract (`/api/v1`) |
| [`.claude/docs/05-build-order.md`](.claude/docs/05-build-order.md) | Phased build sequence + ownership |
| [`.claude/docs/06-demo-and-pitch.md`](.claude/docs/06-demo-and-pitch.md) | Demo script + judging alignment |
| [`.claude/docs/07-risk-engine.md`](.claude/docs/07-risk-engine.md) | **The risk core engine: data collection, training, AI-service API** |
| [`.claude/docs/08-detailed-design.md`](.claude/docs/08-detailed-design.md) | **Living detailed design: model lifecycle, data storage, DB diagram (update each phase)** |
| [`.claude/docs/09-hackathon-alignment.md`](.claude/docs/09-hackathon-alignment.md) | **Alignment vs the DeepMind Bangalore hackathon (official rules): 4 problem statements, real rubric, the New-Work-Only DQ risk** |
| [`.claude/docs/10-gemini-maximization.md`](.claude/docs/10-gemini-maximization.md) | **The build plan: net-new PS1 (Live API) + Gemma 4 agent using SafePath as a tool; 6.5-hr schedule, demo scripts** |
| [`.claude/docs/engineering-principles.md`](.claude/docs/engineering-principles.md) | Shared decision rules all personas follow |
| [`.claude/docs/coding-guidelines.md`](.claude/docs/coding-guidelines.md) | Code-level rules: one-file-per-feature, headers, docstrings, `Design.md`, logging (incl. genai), central config, testable scripts |

## Personas

Domain decisions are delegated to the subagents in `.claude/agents/`:
`system-architect`, `backend-engineer`, `ai-ml-engineer`, `frontend-engineer`,
`android-engineer`, `ui-ux-designer`. Each encodes the rules for its layer.

## Team

2–3 people. Ownership and parallel tracks are in `05-build-order.md`.

## How to run (once scaffolded)

- **Everything**: `docker compose up` (postgres + ai-service + backend + dashboard).
- **Android**: open `apps/android/` in Android Studio; run on a device/emulator.
- **Backend**: `cd services/road-intelligence-service && mvn spring-boot:run`.
- **AI service**: `cd services/ai-service && uvicorn app.main:app --reload`; train: `python -m training.train`.
- **Dashboard**: `cd apps/dashboard && npm i && npm run dev`.
