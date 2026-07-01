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
