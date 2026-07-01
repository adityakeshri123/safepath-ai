# SafePath AI — Postman Collections

Postman v2.1.0 collections and a shared environment for the SafePath AI APIs. One
collection per service:

| File | Contents |
| --- | --- |
| `safepath.postman_environment.json` | Environment **"SafePath AI (local)"** with the shared variables. |
| `road-intelligence-service.postman_collection.json` | Public Spring backend, base `/api/v1`. Folders: Risk, Route, Hazards, Dashboard, Health. |
| `ai-service.postman_collection.json` | Internal FastAPI risk-core service (port 8000). Folders: Health, Model, Predict, Extract. |

## Import into Postman

1. Open Postman → **Import** (top-left).
2. Drag in all three JSON files (or select them via **Upload Files**):
   - `safepath.postman_environment.json`
   - `road-intelligence-service.postman_collection.json`
   - `ai-service.postman_collection.json`
3. In the top-right **environment selector**, choose **"SafePath AI (local)"**.
4. Open any request and hit **Send**.

## Environment variables to set

The environment ships with local defaults; adjust these before sending requests:

| Variable | Default | Notes |
| --- | --- | --- |
| `backendRoot` | `http://localhost:8080` | Spring backend root (used by `/actuator/health`). |
| `baseUrl` | `http://localhost:8080/api/v1` | Public API base path. |
| `aiBaseUrl` | `http://localhost:8000` | Internal ai-service base URL. |
| `apiKey` | *(empty)* | Sent as `X-API-Key` on every `/api/v1` request. Set it if the backend requires auth (JWT in production). |
| `hazardId` | *(empty)* | Used by **Hazards → Vote on a hazard** (`POST /hazards/{id}/vote`). Copy an `id` from a create/list response. |

## Run with Newman (CLI)

```bash
npm install -g newman

# Backend collection
newman run road-intelligence-service.postman_collection.json \
  -e safepath.postman_environment.json

# AI service collection
newman run ai-service.postman_collection.json \
  -e safepath.postman_environment.json
```

Override a variable at run time with `--env-var`, e.g. `--env-var "apiKey=devkey"`.

## Contract note

These collections mirror the API contract. When the contract changes, update them per
the `/update-api-contract` skill.

Source of truth:

- `.claude/docs/04-api-spec.md` — public `/api/v1` backend API.
- `services/road-intelligence-service/openapi.yaml` — the OpenAPI the backend collection must match exactly.
- `.claude/docs/07-risk-engine.md` — the internal ai-service API.
