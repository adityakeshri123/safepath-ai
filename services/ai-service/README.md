# SafePath AI · Risk Service (`ai-service`)

Internal Python/FastAPI service that scores road-segment risk for SafePath AI.
The Spring backend calls it; apps never call it directly.

**Phase 0 (this skeleton):** endpoints return DETERMINISTIC MOCK data — no real
model is loaded yet. Shapes match `.claude/docs/07-risk-engine.md` exactly so the
rest of the stack can integrate now. XGBoost + SHAP arrive in Phase 1.

## Endpoints

| Method | Path               | Purpose                                             |
| ------ | ------------------ | --------------------------------------------------- |
| GET    | `/health`          | Liveness → `{ "status": "ok" }`                     |
| GET    | `/model/info`      | Model version, features, metrics, factor vocabulary |
| POST   | `/predict`         | Score points with live context (mock scores/factors)|
| POST   | `/predict/heatmap` | ~12-cell risk grid across a bbox (`ttlSeconds: 900`)|

## Run locally

```bash
cd services/ai-service
pip install -r requirements.txt
uvicorn app.main:app --reload --port 8000
```

Then, e.g.:

```bash
curl http://localhost:8000/health

curl -s -X POST http://localhost:8000/predict \
  -H 'Content-Type: application/json' \
  -d '{"points":[{"id":"seg_123","lat":12.9116,"lng":77.6412}],
       "context":{"timestamp":"2026-07-01T21:30:00+05:30","weather":"rain","trafficDensity":"high"}}'

curl -s -X POST http://localhost:8000/predict/heatmap \
  -H 'Content-Type: application/json' \
  -d '{"bbox":[77.60,12.90,77.68,12.96],"time":"2026-07-01T21:30:00+05:30"}'
```

Interactive docs: <http://localhost:8000/docs>.

## Run via Docker

```bash
docker build -t safepath-ai-service services/ai-service
docker run --rm -p 8000:8000 safepath-ai-service
```

In the full stack this runs as the `ai-service` container on port 8000
(`docker compose up`); reachable in-cluster at `http://ai-service:8000`.

## Training pipeline (placeholder)

```bash
python -m training.train
```

Prints the Phase 1 TODO and exits 0. The reproducible pipeline
(`collect → osm → features → label → synth → train → precompute`) is documented
in `training/train.py` and `.claude/docs/07-risk-engine.md`.

## Config

Read from environment (safe defaults; see repo-root `.env.example`):

| Var               | Default      | Purpose                    |
| ----------------- | ------------ | -------------------------- |
| `AI_SERVICE_PORT` | `8000`       | Service port               |
| `MODEL_VERSION`   | `2026.07.01` | Reported in `/model/info`  |
