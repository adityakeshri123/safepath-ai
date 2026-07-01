# SafePath AI · Authority Dashboard

The authority-facing web app for SafePath AI. React + Vite + TypeScript. It talks
only to the Spring `road-intelligence-service` (`/api/v1`, the `/dashboard/*`
endpoints).

Phase 0 skeleton: a single dashboard page that fetches
`GET /api/v1/dashboard/summary` and renders KPIs, a top black-spots table, and a
placeholder heatmap panel. Risk colors are consistent (🟢 low / 🟡 medium /
🔴 high) and always paired with a text label.

## Run locally

```bash
cd apps/dashboard
cp .env.example .env         # optional — defaults to http://localhost:8080/api/v1
npm install
npm run dev                  # http://localhost:5173
```

Point `VITE_API_BASE_URL` at your backend or a Postman mock in `.env`.

Other scripts:

```bash
npm run build                # tsc typecheck + vite production build
npm run preview              # preview the built app on :5173
```

## Run with Docker

Dev-mode container (Vite dev server):

```bash
cd apps/dashboard
docker build -t safepath-dashboard .
docker run --rm -p 5173:5173 \
  -e VITE_API_BASE_URL=http://localhost:8080/api/v1 \
  safepath-dashboard
```

Then open http://localhost:5173.

## Structure

```
src/
  api/client.ts   # typed fetch client (getDashboardSummary, getDashboardHazards)
  types.ts        # contract types + enums (RiskLevel, HazardType, …)
  theme.ts        # risk color tokens + riskColor()/riskLabel() helpers
  App.tsx         # the dashboard page (loading / empty / error states)
  main.tsx        # React entry
```

## TODOs (later phases)

- Phase 4: replace the heatmap placeholder with a real map overlay (MapLibre or
  Google Maps JS) backed by `GET /dashboard/heatmap`.
- Trend chart from `summary.trend`.
- Hazard triage queue view using `getDashboardHazards()`.
- Region / date-range filters (`region`, `from`, `to` query params).
- `X-API-Key` header support (JWT in production).
