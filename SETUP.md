# SETUP — run SafePath AI on any laptop

Complete, reproducible setup. Anyone should be able to clone and run the whole stack.

> **Status:** this is the setup **contract**. Commands become fully runnable after Phase 0
> scaffolding (`.claude/plan/phase-0-foundation.md`). The prerequisites and workflow below
> are the target every service must satisfy.

---

## 1. Prerequisites

| Tool | Min version | Why | Install |
|------|-------------|-----|---------|
| **Git** | any | clone | https://git-scm.com |
| **Docker Desktop** (Compose v2) | 24+ | run the whole stack | https://docs.docker.com/get-docker |
| **JDK** (Temurin) | 21 | backend (only for local, non-docker run) | https://adoptium.net |
| **Node.js** | 20 LTS | dashboard (local run) | https://nodejs.org |
| **Python** | 3.11 | ai-service (local run) | https://python.org |
| **Android Studio** | latest | build/run the driver app | https://developer.android.com/studio |
| **Android device** | 6 GB+ RAM | **on-device Gemma** (emulator works but a real device is strongly recommended) | — |

> If you only use Docker to run the backend/ai-service/dashboard, you don't need JDK / Node
> / Python installed locally — the images bring their own. You **do** need them for the
> "run a single service locally" workflow (Section 5) and for training.

macOS quick install (optional):
```bash
brew install --cask docker android-studio temurin@21
brew install node python@3.11 git
```

---

## 2. Clone

```bash
# easiest for a private repo (uses your gh auth):
gh repo clone keshriaditya123/safepath-ai
# or SSH:   git clone git@github.com:keshriaditya123/safepath-ai.git
# or HTTPS: git clone https://github.com/keshriaditya123/safepath-ai.git
cd safepath-ai
```

---

## 3. Configure environment (once)

```bash
cp .env.example .env
```
Open `.env` and fill in:
- **`GOOGLE_MAPS_*`** — see `.env.example` for which APIs to enable in Google Cloud.
- **`GEMINI_API_KEY`** — optional (only the news-extraction feature).
- DB creds/ports have working defaults — change only if a port is busy.

Never commit `.env` (it's git-ignored).

---

## 4. Run the whole stack (Docker — the normal path)

```bash
docker compose up --build
# or: make up
```
This starts **postgres (PostGIS) + ai-service + backend + dashboard**. First run pulls/builds
images (a few minutes). Then:

| Service | URL | Health check |
|---------|-----|--------------|
| ai-service | http://localhost:8000 | `GET /health` → `{"status":"ok"}` |
| backend | http://localhost:8080/api/v1 | `GET /actuator/health` |
| dashboard | http://localhost:5173 | opens in browser |
| postgres | localhost:5432 | `docker compose ps` shows healthy |

Stop with `Ctrl-C`, then `docker compose down` (or `make down`).

---

## 5. Run a single service locally (optional, for fast dev)

Start just the DB in Docker, then run one service on the host:
```bash
docker compose up postgres        # or: make db
```
**ai-service** (Python):
```bash
cd services/ai-service
python -m venv .venv && source .venv/bin/activate   # Windows: .venv\Scripts\activate
pip install -r requirements.txt
uvicorn app.main:app --reload --port 8000
```
**backend** (Spring Boot):
```bash
cd services/road-intelligence-service
./mvnw spring-boot:run        # uses the Maven wrapper — no global Maven needed
```
**dashboard** (React):
```bash
cd apps/dashboard
npm install
npm run dev                   # http://localhost:5173
```

---

## 6. Android driver app

The app is **not** part of `docker compose`; run it from Android Studio.

1. Open `apps/android/` in Android Studio; let Gradle sync.
2. **Maps key:** add `MAPS_API_KEY=<your GOOGLE_MAPS_ANDROID_API_KEY>` to
   `apps/android/local.properties` (git-ignored). The manifest reads it via the
   secrets-gradle-plugin.
3. **Backend URL:** the app points at `API_BASE_URL`. For the **emulator** use
   `http://10.0.2.2:8080/api/v1`; for a **physical device** use your laptop's LAN IP
   (`http://192.168.x.x:8080/api/v1`) on the same Wi-Fi. Make sure the backend is running.
4. **Gemma model:** download the Gemma 4 (E2B) bundle (per the ai-experience phase) and place
   it where the app expects (assets or app storage). See `.claude/plan/phase-2-ai-experience.md`.
5. Run on a device/emulator.

> Tip: a physical mid-range phone runs on-device Gemma far more reliably than an emulator.

---

## 7. Train / regenerate the risk model (optional)

The repo ships a pre-trained model artifact. To rebuild it from data:
```bash
docker compose run --rm ai-service python -m training.train   # or: make train
```
Pipeline details: `.claude/docs/07-risk-engine.md`.

---

## 8. Verify it works

```bash
curl http://localhost:8000/health
curl http://localhost:8080/api/v1/risk/heatmap?bbox=77.60,12.90,77.68,12.96
```
Open the dashboard at http://localhost:5173 and confirm the heatmap renders. Launch the
Android app and confirm the map shows colored risk.

---

## 9. Troubleshooting

| Symptom | Fix |
|---------|-----|
| `port is already allocated` | change the relevant `*_PORT` in `.env`, or stop the other process |
| `docker compose: command not found` | you have Compose v1 — upgrade Docker Desktop (v2 is `docker compose`, not `docker-compose`) |
| backend can't reach ai-service | inside compose it must be `AI_SERVICE_URL=http://ai-service:8000` (service name, not localhost) |
| Android app can't reach backend | emulator → `10.0.2.2`; device → laptop LAN IP; backend must bind `0.0.0.0` |
| Google Map is a gray box | API key missing/wrong, required API not enabled, or billing not enabled in Google Cloud |
| Gemini `401`/`403` | set `GEMINI_API_KEY` in `.env` |
| Gemma OOM / very slow | use the **1B quantized** bundle and a real device with ≥6 GB RAM |
| PostGIS functions missing | ensure the `postgis/postgis` image is used and init SQL ran (`docker compose down -v` to reset) |

---

## The rule (keep setup reproducible)

Any new service or feature MUST keep this doc true. See
`.claude/docs/engineering-principles.md → Reproducible setup`. In short: it runs via
`docker compose up`, all config lives in `.env.example`, its manual run command is in
Section 5/6 here, no secrets are hardcoded, and it exposes a health check.
