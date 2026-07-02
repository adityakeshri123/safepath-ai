import type { CSSProperties } from 'react';
import { riskColor } from '../theme';

interface KpiRowProps {
  totalHighRiskSegments: number;
  activeHazards: number;
}

/** The top row of headline numbers pulled from the dashboard summary. */
export function KpiRow({ totalHighRiskSegments, activeHazards }: KpiRowProps) {
  return (
    <section style={kpiStyles.row} aria-label="Key metrics">
      <KpiCard
        label="High-risk segments"
        value={totalHighRiskSegments}
        accent={riskColor('high')}
        hint="Segments currently scored high risk city-wide"
      />
      <KpiCard
        label="Active hazards"
        value={activeHazards}
        accent={riskColor('medium')}
        hint="Community reports awaiting triage"
      />
    </section>
  );
}

/** Skeleton KPI row shown while the summary is loading. */
export function KpiRowLoading() {
  return (
    <section
      style={kpiStyles.row}
      role="status"
      aria-live="polite"
      aria-label="Key metrics loading"
    >
      <KpiCardShell accent={riskColor('high')} />
      <KpiCardShell accent={riskColor('medium')} />
    </section>
  );
}

function KpiCard({
  label,
  value,
  accent,
  hint,
}: {
  label: string;
  value: number;
  accent: string;
  hint: string;
}) {
  return (
    <div style={{ ...kpiStyles.card, borderLeft: `4px solid ${accent}` }}>
      <div style={kpiStyles.value}>{value.toLocaleString()}</div>
      <div style={kpiStyles.label}>{label}</div>
      <div style={kpiStyles.hint}>{hint}</div>
    </div>
  );
}

function KpiCardShell({ accent }: { accent: string }) {
  return (
    <div style={{ ...kpiStyles.card, borderLeft: `4px solid ${accent}` }}>
      <div className="skeleton" style={{ height: 34, width: 88 }} />
      <div className="skeleton" style={{ height: 14, width: 150, marginTop: 8 }} />
      <div
        className="skeleton"
        style={{ height: 12, width: 210, maxWidth: '100%', marginTop: 6 }}
      />
    </div>
  );
}

const kpiStyles: Record<string, CSSProperties> = {
  row: {
    display: 'grid',
    gridTemplateColumns: 'repeat(auto-fit, minmax(200px, 1fr))',
    gap: 16,
  },
  card: {
    background: 'var(--panel)',
    border: '1px solid var(--panel-border)',
    borderRadius: 12,
    padding: 18,
  },
  value: { fontSize: 34, fontWeight: 700, lineHeight: 1.1 },
  label: { fontSize: 14, fontWeight: 600, marginTop: 4 },
  hint: { color: 'var(--text-muted)', fontSize: 12, marginTop: 4 },
};
