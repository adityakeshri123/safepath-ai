# Dashboard · Design

The **SafePath AI Authority Dashboard** — the police / road-agency web app (feature 9 of
the product scope). A read-heavy, decision-oriented **React + Vite + TypeScript** single
page that gives an authority the city-scale mirror of the driver-side risk: a KPI header,
the top accident black spots, a risk trend over time, a community-hazard triage queue, and
a city risk heatmap.

**Role & boundary.** The dashboard talks to **exactly one backend — the Spring
`road-intelligence-service` at `/api/v1`** — through a single typed fetch client
(`src/api/client.ts`). It never calls the AI service, PostGIS, or Google APIs directly.
Every read goes through the client so the whole app stays aligned to the frozen contract
in [`.claude/docs/04-api-spec.md`](../../.claude/docs/04-api-spec.md).

**Design stance.** Every panel loads **independently** (its own async state), so one
failing endpoint never blanks the page; every view has explicit **loading / empty / error**
states with a Retry; risk is always **🟢 low / 🟡 medium / 🔴 high** and **never
color-only** — every color is paired with a text label for accessibility. There is no
router — it is a single dashboard screen composed of panels.

---

## 1. Features

Grouped by area. Each feature lists the file(s) that implement it.

### 1.1 App shell, header & risk legend
The page frame: a centered max-width column that renders the header, the KPI block, and a
responsive two-column panel grid (`.dashboard-grid`, one column below 800px via
`index.css`). The header shows the product title, a one-line subtitle, and a **risk
legend** that renders the three levels (`low`/`medium`/`high`) as a colored dot + label —
the same tokens every panel uses.
- `src/App.tsx` (`App`, `Header`, `RiskLegend`, layout `styles`)
- `src/main.tsx` (React `StrictMode` entry, mounts `#root`)
- `src/index.css` (CSS variables, dark theme, `.dashboard-grid`, `.span-full`)
- `index.html` (document shell, title, description meta, favicon)

### 1.2 KPI row (headline metrics)
The top row of headline numbers from the dashboard summary: **High-risk segments** and
**Active hazards**, each a card with a color accent (high = red, medium = amber), value,
label, and hint. A matching skeleton row (`KpiRowLoading`) reserves the same space while
the summary loads. Fed by `GET /dashboard/summary` (`totalHighRiskSegments`,
`activeHazards`).
- `src/components/KpiRow.tsx` (`KpiRow`, `KpiRowLoading`)

### 1.3 Top black spots
A ranked table of the highest-risk locations — rank number, location name, a colored risk
badge + numeric score, and accident count. Sorted by `riskScore` descending client-side so
the worst spots sit on top. The risk level for the badge is derived from the score via
`scoreToRiskLevel`. Fed by `summary.topBlackSpots` (`BlackSpot[]`).
- `src/components/BlackSpotsTable.tsx`

### 1.4 Risk trend over time
A **dependency-free inline-SVG line chart** of average risk (`avgRisk`, 0–10) over the
returned dates. It scales to its container (`width:100%` on the `<svg>`, fixed viewBox),
draws horizontal gridlines, colors each point by risk level, exposes a `<title>` tooltip
per point, and prints the latest average as colored text. There is **no charting library** —
this keeps the bundle small. Fed by `summary.trend` (`TrendPoint[]`).
- `src/components/RiskTrendChart.tsx` (`RiskTrendChart`, plus the exported
  `trendChartMinHeight` style the panel uses to reserve vertical space)

### 1.5 Hazard triage queue
The list of active community hazard reports for the authority to triage — hazard type,
optional description, a status pill, and vote count. Sorted by `votes` descending so the
most crowd-corroborated reports appear first. Fed by
`GET /dashboard/hazards?status=active` (`Hazard[]`). Hazard type and status render through
the label helpers in `theme.ts` (never the raw enum code).
- `src/components/HazardTriageQueue.tsx` (`HazardTriageQueue`, `StatusPill`)

### 1.6 City risk heatmap
The centerpiece "authority's point of view" view: a **MapLibre GL** base map (Carto
Positron raster style) with the API's **H3 risk cells** decoded by **`h3-js`**
(`cellToBoundary`) and drawn as colored fill + outline polygons, tinted by risk level. Fed
by `GET /risk/heatmap?bbox=…` over a fixed Bengaluru viewport. Alongside the map it always
renders a **ranked risk-cell list** (top 8 by score, with decoded lat/lng centroids) — the
data view never depends on the map.

Notable robustness: MapLibre and its CSS are **imported dynamically**, and the panel
**degrades gracefully** — if the style/tiles fail to load, error, or don't fire `load`
within an 8s timeout, it swaps the map for a "Map unavailable" note while the risk-cell
list keeps rendering. So the risk data is never hidden behind the map.
- `src/components/HeatmapPanel.tsx` (`HeatmapPanel`, `HeatmapBody`, `addHeatmapLayer`,
  `RiskCellList`, `DegradedNote`, dynamic `loadMapLibreCss`)

### 1.7 Loading / empty / error primitives (shared states)
The reusable state surfaces every panel uses. `Panel` is the card wrapper (title + hint);
`PanelLoading` renders a shimmer skeleton; `PanelEmpty` a friendly no-data state (inbox or
"all clear" check icon); `PanelError` an inline error with the technical message and an
optional **Retry** button — never a blank panel. The shimmer respects
`prefers-reduced-motion`.
- `src/components/Panel.tsx` (`Panel`, `PanelLoading`, `PanelEmpty`, `PanelError`, icons)
- `src/components/LoadingSkeleton.tsx` (`LoadingSkeleton`)
- `src/index.css` (`.skeleton` shimmer keyframes)

### 1.8 Live auto-refresh (polling)
The summary and hazard queue **poll every 30s** (`REFRESH_MS` in `App.tsx`) so a
newly-filed hazard or updated metric appears during a demo without a manual reload. A
**failed background poll keeps the last good data on screen** instead of flashing an error;
only a foreground load (or a poll before any success) surfaces an error. Each panel shows
an "Updated HH:MM:SS" freshness line. The heatmap loads once (no poll).
- `src/hooks/useAsync.ts` (`useAsync`, `AsyncState`, `refreshMs` option)
- `src/App.tsx` (`REFRESH_MS`, `formatClock`, per-source `useAsync` calls)

### 1.9 Accessible risk & hazard semantics (theme tokens)
The single source of truth for risk semantics in the UI: the risk color map
(green/amber/red), risk labels, the `scoreToRiskLevel` band function (LOW < 2 · MEDIUM
[2,4) · HIGH ≥ 4 — must match the backend + ai-service), and hazard type / status label
maps. `RiskDot` and `RiskBadge` always pair a color with its text label.
- `src/theme.ts` (`riskColors`, `riskLabels`, `riskColor`, `riskLabel`,
  `scoreToRiskLevel`, `hazardTypeLabels`, `hazardStatusLabels`, label helpers)
- `src/components/RiskBadge.tsx` (`RiskDot`, `RiskBadge`)
- `src/components/styles.ts` (shared inline-style tokens: panels, tables, ranks)

### 1.10 Typed API client
The one place that speaks HTTP. A thin `fetch` wrapper (`getJson`) that prefixes
`API_BASE_URL`, sets `Accept: application/json`, and throws a typed `ApiError` (carrying the
HTTP status, or `0` for a network/CORS/backend-down failure) so panels can render precise
error copy. Exposes one typed function per endpoint the dashboard uses.
- `src/api/client.ts` (`API_BASE_URL`, `ApiError`, `getJson`, `getDashboardSummary`,
  `getDashboardHazards`, `getHeatmap`, `getModelInfo`)
- `src/types.ts` (all contract-mirroring interfaces & enums)

---

## 2. Main flows

**Initial load.** `main.tsx` mounts `App`. `App` kicks off two independent `useAsync`
loaders — `getDashboardSummary()` and `getDashboardHazards('active')` — each with a 30s
refresh. `HeatmapPanel` mounts inside its own panel and starts a third loader,
`getHeatmap(DEFAULT_BBOX)`. Each loader is in `loading` → renders that panel's skeleton;
on success it renders the data; on failure it renders a per-panel error + Retry.

**Summary → KPIs + black spots + trend.** One `GET /dashboard/summary` response fans out to
three panels: `KpiRow` (the two headline numbers), `BlackSpotsTable` (`topBlackSpots`), and
`RiskTrendChart` (`trend`). All three share the same async state, so they load, error, and
retry together.

**Hazards → triage queue.** `GET /dashboard/hazards?status=active` feeds
`HazardTriageQueue`, sorted by votes.

**Heatmap render + degradation.** `getHeatmap` returns H3 cells independent of the map.
`HeatmapBody` dynamically imports MapLibre + its CSS, creates the map, and on `load` adds
the risk cells as GeoJSON fill/outline layers colored by level. On style/tile error or an
8s load timeout it flips to `failed` and shows the degraded note; the `RiskCellList` renders
either way.

**Refresh & retry.** Every 30s the summary and hazard loaders silently re-run; fresh data
replaces the old, the "Updated …" clock advances, and a failed poll is swallowed (last good
data stays). A user clicking **Retry** on an errored panel calls that loader's `reload()`,
which re-runs with a visible loading state.

---

## 3. Backend integration

All calls go to the Spring `road-intelligence-service` under `API_BASE_URL`. Endpoints the
client actually calls:

| Client function | Method & path | Feeds |
|---|---|---|
| `getDashboardSummary()` | `GET /dashboard/summary` (optional `region`, `from`, `to`) | KPI row, black spots, risk trend |
| `getDashboardHazards('active')` | `GET /dashboard/hazards?status=active` | Hazard triage queue |
| `getHeatmap(bbox, time?)` | `GET /risk/heatmap?bbox={minLng},{minLat},{maxLng},{maxLat}[&time=]` | City risk heatmap |
| `getModelInfo()` | `GET /model/info` | *Defined & typed, but not yet wired to any panel* (see §5 gaps) |

**API base URL configuration.** `API_BASE_URL` is read from the Vite env var
`VITE_API_BASE_URL` (`src/api/client.ts`), typed in `src/vite-env.d.ts`, with a safe fallback
of `http://localhost:8080/api/v1`. Set it in `.env` (see `.env.example`) to point at a live
backend or a **Postman mock** (`https://<id>.mock.pstmn.io/api/v1`) — this is the
mock-first → live-later switch. In `docker-compose.yml` the `dashboard` service sets it to
`http://localhost:${BACKEND_PORT:-8080}/api/v1` (the browser runs on the host, so it reaches
the backend via `localhost`).

**Error handling contract.** `getJson` throws `ApiError(message, status)`; `status` is the
HTTP code, or `0` for a network/CORS/backend-not-running failure. `useAsync` turns that into
the `error` state and the panels surface the message with a Retry.

---

## 4. Config, data & contract

**Config / env.**
- `VITE_API_BASE_URL` — the only runtime config; single source is `src/api/client.ts`
  (env read + default). `.env.example` documents it; `vite-env.d.ts` types it.
- Dashboard-side constants live next to their feature: refresh cadence (`REFRESH_MS`,
  `App.tsx`), heatmap viewport/zoom/base-style/timeout (`HeatmapPanel.tsx`), chart
  geometry (`RiskTrendChart.tsx`), risk bands & colors (`theme.ts`).
- `vite.config.ts` — React plugin, dev server on host `:5173`. `package.json` scripts:
  `dev` (Vite `:5173`), `build` (`tsc` typecheck + `vite build`), `preview`.

**Key libraries.**
- `maplibre-gl` (^5) — base map for the heatmap; loaded dynamically so a load failure
  degrades to the list instead of crashing.
- `h3-js` (^4) — decodes H3 cell indexes to polygon boundaries (`cellToBoundary`) and
  centroids (`cellToLatLng`).
- `react` / `react-dom` (^18), `vite` (^5), `typescript` (^5). **No charting library** —
  the trend chart is hand-rolled inline SVG.

**Data & shared enums (`src/types.ts` — must match the contract's single source of truth).**
- `RiskLevel` = `low | medium | high` — used everywhere for color + label.
- `HazardType` = `waterlogging | pothole | accident | construction | poor_visibility |
  other` — mirrors the contract's fixed hazard vocabulary; label map in `theme.ts`.
- `HazardStatus` = `active | resolved | dismissed` — the query/status enum
  (`resolved`/`dismissed` are dashboard-side lifecycle values beyond the contract's `active`
  example).
- Response shapes: `DashboardSummary` (`totalHighRiskSegments`, `activeHazards`,
  `topBlackSpots: BlackSpot[]`, `trend: TrendPoint[]`), `HazardListResponse`,
  `HeatmapResponse` (`cells: HeatmapCell[]`, `generatedAt`, `ttlSeconds`), `ModelInfo`.
- `BBox` = `[minLng, minLat, maxLng, maxLat]`.
- **Risk bands** in `scoreToRiskLevel` (LOW < 2 · MEDIUM [2,4) · HIGH ≥ 4) must stay in
  sync with the backend + ai-service `level_for`.

**Contract notes / known gaps (grounded in current code):**
- `HeatmapCell.factors` is typed loosely as `string[]` (not a typed union of the contract's
  factor-code vocabulary), and factor codes are **fetched but not yet rendered** in any
  panel — the dashboard shows level + score, not the top factors.
- The heatmap panel calls the driver endpoint **`/risk/heatmap`**, not the wider-area
  dashboard endpoint `/dashboard/heatmap` (both share `HeatmapResponse`; `types.ts`
  documents both).
- `getModelInfo()` and the `ModelInfo` / `ModelMetrics` types exist and are contract-ready,
  but there is **no model-transparency panel** wired up yet.
- No region / date-range filter UI yet (the client already accepts `region`/`from`/`to`);
  no drill-in from a black spot/hazard to a detail view; no hazard write actions
  (resolve/dismiss) — these are the README's later-phase TODOs.

---

*Keep this file updated in the same change that adds or alters a feature (per
[`coding-guidelines.md` §4](../../.claude/docs/coding-guidelines.md)). This is the
"what this app does" view; the cross-service design log lives in
[`08-detailed-design.md`](../../.claude/docs/08-detailed-design.md).*
