# 04 · API Spec — road-intelligence-service

Base path: **`/api/v1`**. JSON over HTTPS. This contract is the **shared boundary** —
Android, dashboard, and backend all agree on it. Freeze it early so tracks unblock.

Auth: **none for the hackathon** — endpoints are open (no API key). Add an API gateway /
JWT before any real deployment.

---

## 1. Risk scoring

### `POST /api/v1/risk/score`
Score one or more points/segments given live context.

**Request**
```json
{
  "points": [
    { "id": "seg_123", "lat": 12.9716, "lng": 77.5946 }
  ],
  "context": {
    "timestamp": "2026-07-01T21:30:00+05:30",
    "weather": "rain",            // optional; backend fills from weather API if absent
    "trafficDensity": "high"      // optional
  }
}
```

**Response**
```json
{
  "results": [
    {
      "id": "seg_123",
      "riskScore": 8.7,             // 0–10
      "riskLevel": "high",          // low | medium | high
      "factors": ["poor_lighting", "heavy_truck_traffic", "rain"],
      "factorDetail": [
        { "code": "poor_lighting", "weight": 0.34, "label": "Poor lighting" },
        { "code": "heavy_truck_traffic", "weight": 0.28, "label": "Heavy truck traffic" }
      ]
    }
  ]
}
```
`factors` is the ordered top-N (from SHAP). The app feeds these to Gemma. Keep
`factor` codes from a **fixed vocabulary** (shared enum) so Gemma prompts stay stable.

---

## 2. Heatmap tiles

### `GET /api/v1/risk/heatmap?bbox={minLng},{minLat},{maxLng},{maxLat}&time={iso}`
Returns risk grid for the current map viewport (for the overlay + offline cache).

**Response**
```json
{
  "cells": [
    { "h3": "8c2a100d2...", "riskScore": 7.2, "riskLevel": "high", "factors": ["accident_blackspot", "high_traffic"] }
  ],
  "generatedAt": "2026-07-01T21:30:00+05:30",
  "ttlSeconds": 900
}
```
`ttlSeconds` tells the app how long to trust the cached tile offline.
`factors` is the ordered top-N factor codes for the cell (same fixed vocabulary as
`/risk/score`; **optional — may be `[]`** for a genuinely low-risk cell). It lets the app
explain a **cached** cell with on-device Gemma offline, without a live `/risk/score` call.

---

## 3. Safer route

### `POST /api/v1/route/safe`
Return candidate routes with cumulative risk and a recommendation.

**Request**
```json
{
  "origin": { "lat": 12.9716, "lng": 77.5946 },
  "destination": { "lat": 13.0100, "lng": 77.6400 },
  "context": { "timestamp": "2026-07-01T21:30:00+05:30" },
  "preference": "balanced"        // fastest | safest | balanced
}
```

**Response**
```json
{
  "routes": [
    {
      "id": "route_fast",
      "label": "Fastest",
      "polyline": "encoded_polyline_string",
      "etaMinutes": 24,
      "distanceKm": 11.2,
      "riskScore": 6.8,
      "riskSegments": [ { "polyline": "...", "riskLevel": "high" } ]
    },
    {
      "id": "route_safe",
      "label": "Safest",
      "polyline": "encoded_polyline_string",
      "etaMinutes": 29,
      "distanceKm": 12.9,
      "riskScore": 3.1,
      "recommended": true
    }
  ]
}
```
Backend gets candidate routes from Google Directions (`alternatives=true`), scores each
by summing/aggregating segment risk along the polyline, and flags the recommendation.

---

## 4. Community hazards

### `POST /api/v1/hazards`
Submit a hazard report.
```json
{
  "lat": 12.9716, "lng": 77.5946,
  "type": "waterlogging",         // waterlogging | pothole | accident | construction | poor_visibility | other
  "description": "Knee-deep water near underpass",
  "reportedAt": "2026-07-01T21:30:00+05:30",
  "clientId": "device-uuid"       // for offline sync dedupe
}
```
Response: `201` with the created hazard `{ "id": "hz_...", "status": "active" }`.

### `GET /api/v1/hazards?bbox=...&since={iso}`
Active hazards in a viewport (for map + offline sync).
```json
{ "hazards": [ { "id": "hz_1", "lat": 12.97, "lng": 77.59, "type": "waterlogging", "votes": 4, "status": "active" } ] }
```

### `POST /api/v1/hazards/{id}/vote`  → upvote/confirm (crowd validation).

---

## 5. Dashboard (police / government)

### `GET /api/v1/dashboard/summary?region={id}&from={iso}&to={iso}`
```json
{
  "totalHighRiskSegments": 128,
  "activeHazards": 17,
  "topBlackSpots": [ { "id": "seg_9", "name": "Silk Board Junction", "riskScore": 9.4, "accidents": 212 } ],
  "trend": [ { "date": "2026-06-25", "avgRisk": 5.2 } ]
}
```

### `GET /api/v1/dashboard/heatmap?region={id}` → same shape as risk heatmap, wider area.
### `GET /api/v1/dashboard/hazards?status=active` → hazard queue for triage.

## 6. Model transparency

### `GET /api/v1/model/info`
Risk-model version + validation metrics, for the dashboard / pitch. Proxies the ai-service
`/model/info` (see 07-risk-engine.md); all metrics are measured on a **held-out corridor**
(the model never trained on it). Degrades to zeros if the ai-service is unavailable.
```json
{
  "version": "2026.07.11",
  "trainedAt": "2026-07-11T14:37:35Z",
  "metrics": {
    "mae": 0.24,                 // avg error on the 0–10 score (lower = better)
    "rmse": 0.31,
    "bandAccuracy": 0.965,       // % of segments in the correct low/med/high band (0–1)
    "rocAucHigh": 0.999,         // AUC for the "High-risk" class (0–1)
    "holdoutArea": "electronic_city"
  }
}
```

---

## Shared enums (single source of truth)

```
riskLevel:  low | medium | high
factor codes: poor_lighting, heavy_truck_traffic, sharp_curve, junction,
              high_speed_zone, rain, low_visibility, high_traffic,
              accident_blackspot, narrow_road, active_hazard
hazard type:  waterlogging | pothole | accident | construction | poor_visibility | other
```

Publish these as an OpenAPI file (`services/road-intelligence-service` can generate one)
and, ideally, mock the whole thing in Postman so Android/dashboard build against a mock
before the backend is real.
