// Typed API client for the SafePath road-intelligence-service (/api/v1).
// Talks ONLY to Spring; keep this aligned with .claude/docs/04-api-spec.md.

import type {
  BBox,
  DashboardSummary,
  HazardListResponse,
  HazardStatus,
  HeatmapResponse,
  ModelInfo,
} from '../types';

/**
 * Base URL for the backend. Reads Vite env at build/dev time and falls back to
 * the local dev backend. See .env.example (VITE_API_BASE_URL).
 */
export const API_BASE_URL: string =
  import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8080/api/v1';

/** Error carrying the HTTP status for nicer error states in the UI. */
export class ApiError extends Error {
  readonly status: number;

  constructor(message: string, status: number) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
  }
}

async function getJson<T>(path: string, init?: RequestInit): Promise<T> {
  const url = `${API_BASE_URL}${path}`;
  let res: Response;
  try {
    res = await fetch(url, {
      headers: { Accept: 'application/json' },
      ...init,
    });
  } catch (err) {
    // Network / CORS / backend-not-running failures land here.
    const reason = err instanceof Error ? err.message : String(err);
    throw new ApiError(`Network error contacting ${url}: ${reason}`, 0);
  }

  if (!res.ok) {
    throw new ApiError(`Request to ${path} failed (${res.status})`, res.status);
  }

  return (await res.json()) as T;
}

/** GET /api/v1/dashboard/summary — KPIs, top black spots, risk trend. */
export function getDashboardSummary(params?: {
  region?: string;
  from?: string;
  to?: string;
}): Promise<DashboardSummary> {
  const query = new URLSearchParams();
  if (params?.region) query.set('region', params.region);
  if (params?.from) query.set('from', params.from);
  if (params?.to) query.set('to', params.to);
  const qs = query.toString();
  return getJson<DashboardSummary>(`/dashboard/summary${qs ? `?${qs}` : ''}`);
}

/** GET /api/v1/dashboard/hazards?status=active — hazard triage queue. */
export function getDashboardHazards(
  status: HazardStatus = 'active',
): Promise<HazardListResponse> {
  const query = new URLSearchParams({ status });
  return getJson<HazardListResponse>(`/dashboard/hazards?${query.toString()}`);
}

/**
 * GET /api/v1/risk/heatmap?bbox={minLng},{minLat},{maxLng},{maxLat}&time={iso}
 * Risk grid (H3 cells) for the current map viewport. Decode cell.h3 with h3-js.
 *
 * @param bbox [minLng, minLat, maxLng, maxLat]
 * @param time Optional ISO timestamp; defaults to "now" server-side if omitted.
 */
export function getHeatmap(bbox: BBox, time?: string): Promise<HeatmapResponse> {
  const query = new URLSearchParams({ bbox: bbox.join(',') });
  if (time) query.set('time', time);
  return getJson<HeatmapResponse>(`/risk/heatmap?${query.toString()}`);
}

/** GET /api/v1/model/info — risk model version + validation metrics. */
export function getModelInfo(): Promise<ModelInfo> {
  return getJson<ModelInfo>('/model/info');
}
