// Types mirroring the /api/v1 contract (see .claude/docs/04-api-spec.md).
// Keep these enums in sync with the backend "single source of truth" section.

/** riskLevel: low | medium | high */
export type RiskLevel = 'low' | 'medium' | 'high';

/** hazard type vocabulary (fixed enum) */
export type HazardType =
  | 'waterlogging'
  | 'pothole'
  | 'accident'
  | 'construction'
  | 'poor_visibility'
  | 'other';

/** hazard lifecycle status */
export type HazardStatus = 'active' | 'resolved' | 'dismissed';

// ---- Dashboard: GET /api/v1/dashboard/summary ---------------------------

/** A single top black spot entry in the summary. */
export interface BlackSpot {
  id: string;
  name: string;
  riskScore: number; // 0–10
  accidents: number;
}

/** A single point on the risk trend series. */
export interface TrendPoint {
  date: string; // ISO date, e.g. "2026-06-25"
  avgRisk: number; // 0–10
}

/** Shape of GET /api/v1/dashboard/summary. */
export interface DashboardSummary {
  totalHighRiskSegments: number;
  activeHazards: number;
  topBlackSpots: BlackSpot[];
  trend: TrendPoint[];
}

// ---- Dashboard: GET /api/v1/dashboard/hazards?status=active -------------

/** A hazard as returned by the hazard endpoints. */
export interface Hazard {
  id: string;
  lat: number;
  lng: number;
  type: HazardType;
  votes: number;
  status: HazardStatus;
  description?: string;
  reportedAt?: string; // ISO timestamp
}

/** Shape of GET /api/v1/dashboard/hazards (and GET /api/v1/hazards). */
export interface HazardListResponse {
  hazards: Hazard[];
}

// ---- Heatmap: GET /api/v1/risk/heatmap (+ /dashboard/heatmap) -----------

/** A single H3 grid cell with a risk score, from the heatmap endpoint. */
export interface HeatmapCell {
  h3: string; // H3 index string (decode with h3-js)
  riskScore: number; // 0–10
  riskLevel: RiskLevel;
  factors?: string[]; // optional top-N factor codes (fixed vocabulary); may be [] or absent
}

/** Shape of GET /api/v1/risk/heatmap (and GET /api/v1/dashboard/heatmap). */
export interface HeatmapResponse {
  cells: HeatmapCell[];
  generatedAt: string; // ISO timestamp
  ttlSeconds: number; // how long the tile can be trusted (offline cache)
}

/** Map viewport bounding box: [minLng, minLat, maxLng, maxLat]. */
export type BBox = [number, number, number, number];

// ---- Model info: GET /api/v1/model/info --------------------------------

/** Validation metrics for the risk model, measured on a held-out corridor. */
export interface ModelMetrics {
  mae: number; // mean absolute error, 0–10 scale
  rmse: number; // root mean squared error, 0–10 scale
  bandAccuracy: number; // fraction [0,1] — correct risk band on unseen roads
  rocAucHigh: number; // fraction [0,1] — ROC AUC for the "high" band
  holdoutArea: string; // slug of the corridor held out of training
}

/** Shape of GET /api/v1/model/info — model version + validation metrics. */
export interface ModelInfo {
  version: string;
  trainedAt: string; // ISO timestamp
  metrics: ModelMetrics;
}
