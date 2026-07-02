# SafePath AI · Authority Dashboard

The authority-facing web app for SafePath AI. React + Vite + TypeScript. It talks
only to the Spring `road-intelligence-service` (`/api/v1`, the `/dashboard/*`
and `/risk/heatmap` endpoints).

Phase 4 build-out — the police / government dashboard (feature 9). Every panel
loads independently and has explicit loading / empty / error states, so one
failing endpoint never blanks the rest of the page. Risk colors are consistent
(🟢 low / 🟡 medium / 🔴 high) and **always paired with a text label** (never
color-only).

## Panels

- **KPI row** — total high-risk segments + active hazards (`/dashboard/summary`).
- **Top black spots** — ranked table (name, colored risk badge + score,
  accident count).
- **Risk trend** — average risk over time from `summary.trend`, drawn as a
  lightweight inline-SVG line chart (no charting dependency), points colored by
  risk level.
- **Hazard triage queue** — active hazards (type, status, votes) from
  `/dashboard/hazards?status=active`, sorted by votes.
- **City risk heatmap** — [MapLibre GL JS](https://maplibre.org/) base map with
  [`h3-js`](https://github.com/uber/h3-js)-decoded risk cells rendered as
  colored polygons, plus an always-visible ranked risk-cell list.
  **Degrades gracefully:** if the base style / tiles fail to load (offline,
  blocked CDN, etc.) the map is replaced with a "Map unavailable" note while the
  risk-cell data list keeps rendering. The heatmap data is fetched from the API
  independently of the map, so the data panel is the core.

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
  api/client.ts               # typed fetch client
                              #   getDashboardSummary / getDashboardHazards / getHeatmap
  types.ts                    # contract types + enums (RiskLevel, HazardType, HeatmapCell, …)
  theme.ts                    # risk color tokens + risk/hazard label helpers
  hooks/useAsync.ts           # loading/error/ready state for a single async load
  components/
    Panel.tsx                 # card wrapper + loading/empty/error primitives
    RiskBadge.tsx             # RiskDot / RiskBadge (color always paired with a label)
    KpiRow.tsx                # headline KPI cards
    BlackSpotsTable.tsx       # ranked black-spots table
    RiskTrendChart.tsx        # inline-SVG risk-trend line chart
    HazardTriageQueue.tsx     # active-hazard triage list
    HeatmapPanel.tsx          # MapLibre + h3-js heatmap (graceful degradation)
    styles.ts                 # shared inline-style tokens
  App.tsx                     # dashboard layout / orchestration
  main.tsx                    # React entry
```

## Dependencies of note

- `maplibre-gl` — vector/raster base map for the heatmap (loaded dynamically so
  a load failure degrades to the list instead of crashing the app).
- `h3-js` — decodes H3 cell indexes to polygon boundaries / centroids.

## TODOs (later phases)

- Region / date-range filters (`region`, `from`, `to` query params).
- Drill-in from a black spot / hazard to a segment detail view.
- Hazard triage actions (mark reviewed / resolved) once write endpoints exist.
- `X-API-Key` header support (JWT in production).
```
