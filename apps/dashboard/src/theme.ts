// Risk color tokens — the single source of truth for risk semantics in the UI.
// 🟢 low / 🟡 medium / 🔴 high. NEVER color-only: always pair with a text label.

import type { HazardStatus, HazardType, RiskLevel } from './types';

export const riskColors: Record<RiskLevel, string> = {
  low: '#2e7d32', // green
  medium: '#f9a825', // amber
  high: '#c62828', // red
};

/** Human-readable label for a risk level (accessible pairing for color). */
export const riskLabels: Record<RiskLevel, string> = {
  low: 'Low',
  medium: 'Medium',
  high: 'High',
};

/** Returns the hex color for a given risk level. */
export function riskColor(level: RiskLevel): string {
  return riskColors[level];
}

/** Returns the display label for a given risk level. */
export function riskLabel(level: RiskLevel): string {
  return riskLabels[level];
}

/**
 * Maps a 0–10 risk score to a risk level using the same thresholds the
 * backend uses conceptually. Handy for coloring scores when only a number
 * is available.
 */
export function scoreToRiskLevel(score: number): RiskLevel {
  // Bands (0–10): LOW < 2 · MEDIUM [2,4) · HIGH ≥ 4. Must match the backend +
  // ai-service level_for so a client-derived color matches a server-sent one.
  if (score >= 4) return 'high';
  if (score >= 2) return 'medium';
  return 'low';
}

/** Human-readable labels for the fixed hazard-type vocabulary. */
export const hazardTypeLabels: Record<HazardType, string> = {
  waterlogging: 'Waterlogging',
  pothole: 'Pothole',
  accident: 'Accident',
  construction: 'Construction',
  poor_visibility: 'Poor visibility',
  other: 'Other',
};

/** Human-readable labels for hazard lifecycle status. */
export const hazardStatusLabels: Record<HazardStatus, string> = {
  active: 'Active',
  resolved: 'Resolved',
  dismissed: 'Dismissed',
};

/** Display label for a hazard type (falls back to the raw code if unknown). */
export function hazardTypeLabel(type: HazardType): string {
  return hazardTypeLabels[type] ?? type;
}

/** Display label for a hazard status. */
export function hazardStatusLabel(status: HazardStatus): string {
  return hazardStatusLabels[status] ?? status;
}
