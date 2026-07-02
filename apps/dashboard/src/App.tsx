import type { CSSProperties } from 'react';
import { getDashboardHazards, getDashboardSummary } from './api/client';
import type {
  DashboardSummary,
  HazardListResponse,
  RiskLevel,
} from './types';
import { riskLabel } from './theme';
import { useAsync } from './hooks/useAsync';
import { RiskDot } from './components/RiskBadge';
import { KpiRow, KpiRowLoading } from './components/KpiRow';
import { BlackSpotsTable } from './components/BlackSpotsTable';
import { RiskTrendChart, trendChartMinHeight } from './components/RiskTrendChart';
import { HazardTriageQueue } from './components/HazardTriageQueue';
import { HeatmapPanel } from './components/HeatmapPanel';
import { Panel, PanelError, PanelLoading } from './components/Panel';

export default function App() {
  // Each data source loads independently so one failing panel never blanks the
  // rest of the dashboard.
  const summary = useAsync<DashboardSummary>(
    () => getDashboardSummary(),
    'Failed to load dashboard summary',
    [],
  );
  const hazards = useAsync<HazardListResponse>(
    () => getDashboardHazards('active'),
    'Failed to load hazards',
    [],
  );

  return (
    <div style={styles.app}>
      <Header />

      {summary.status === 'loading' && <KpiRowLoading />}
      {summary.status === 'error' && (
        <div style={styles.kpiErrorRow}>
          <div style={styles.panelInline}>
            <PanelError message={summary.message} />
            <p style={styles.muted}>
              Is the backend running at the configured API base URL? Set{' '}
              <code>VITE_API_BASE_URL</code> in <code>.env</code> if needed.
            </p>
          </div>
        </div>
      )}
      {summary.status === 'ready' && (
        <KpiRow
          totalHighRiskSegments={summary.data.totalHighRiskSegments}
          activeHazards={summary.data.activeHazards}
        />
      )}

      <div className="dashboard-grid">
        <Panel title="Top black spots" hint="Ranked by risk score">
          {summary.status === 'loading' && <PanelLoading />}
          {summary.status === 'error' && <PanelError message={summary.message} />}
          {summary.status === 'ready' && (
            <BlackSpotsTable spots={summary.data.topBlackSpots} />
          )}
        </Panel>

        <Panel title="Hazard triage queue" hint="Active reports">
          {hazards.status === 'loading' && <PanelLoading />}
          {hazards.status === 'error' && <PanelError message={hazards.message} />}
          {hazards.status === 'ready' && (
            <HazardTriageQueue hazards={hazards.data.hazards} />
          )}
        </Panel>

        <Panel
          title="Risk trend"
          hint="Avg risk / 10 over time"
          className="span-full"
          style={trendChartMinHeight}
        >
          {summary.status === 'loading' && <PanelLoading />}
          {summary.status === 'error' && <PanelError message={summary.message} />}
          {summary.status === 'ready' && (
            <RiskTrendChart trend={summary.data.trend} />
          )}
        </Panel>

        <Panel title="City risk heatmap" hint="H3 grid · MapLibre" className="span-full">
          <HeatmapPanel />
        </Panel>
      </div>
    </div>
  );
}

function Header() {
  return (
    <header style={styles.header}>
      <div>
        <h1 style={styles.title}>SafePath AI · Authority Dashboard</h1>
        <p style={styles.subtitle}>
          City road-risk overview — where to act, right now.
        </p>
      </div>
      <RiskLegend />
    </header>
  );
}

function RiskLegend() {
  const levels: RiskLevel[] = ['low', 'medium', 'high'];
  return (
    <div style={styles.legend} aria-label="Risk level legend">
      {levels.map((lvl) => (
        <span key={lvl} style={styles.legendItem}>
          <RiskDot level={lvl} />
          {riskLabel(lvl)}
        </span>
      ))}
    </div>
  );
}

const styles: Record<string, CSSProperties> = {
  app: {
    maxWidth: 1200,
    margin: '0 auto',
    padding: '24px 20px 48px',
    display: 'flex',
    flexDirection: 'column',
    gap: 24,
  },
  header: {
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'flex-start',
    flexWrap: 'wrap',
    gap: 16,
    paddingBottom: 20,
    borderBottom: '1px solid var(--panel-border)',
  },
  title: { margin: 0, fontSize: 22, fontWeight: 700 },
  subtitle: { margin: '6px 0 0', color: 'var(--text-muted)', fontSize: 14 },
  legend: { display: 'flex', gap: 16, alignItems: 'center', fontSize: 13 },
  legendItem: { display: 'inline-flex', alignItems: 'center' },
  kpiErrorRow: { display: 'block' },
  panelInline: {
    background: 'var(--panel)',
    border: '1px solid var(--panel-border)',
    borderRadius: 12,
    padding: 18,
  },
  muted: { color: 'var(--text-muted)', fontSize: 13, margin: '6px 0 0' },
};
