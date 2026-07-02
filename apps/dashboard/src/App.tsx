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

// KPIs and the hazard queue poll so a newly filed hazard shows up live during
// the demo without a manual reload.
const REFRESH_MS = 30_000;
const REFRESH_SECONDS = REFRESH_MS / 1000;

export default function App() {
  // Each data source loads independently so one failing panel never blanks the
  // rest of the dashboard.
  const summary = useAsync<DashboardSummary>(
    () => getDashboardSummary(),
    'Failed to load dashboard summary',
    [],
    { refreshMs: REFRESH_MS },
  );
  const hazards = useAsync<HazardListResponse>(
    () => getDashboardHazards('active'),
    'Failed to load hazards',
    [],
    { refreshMs: REFRESH_MS },
  );

  const hazardsHint =
    hazards.status === 'ready' && hazards.lastUpdatedAt != null
      ? `Active reports · updated ${formatClock(hazards.lastUpdatedAt)}`
      : 'Active reports';

  return (
    <div style={styles.app}>
      <Header />

      {summary.status === 'loading' && <KpiRowLoading />}
      {summary.status === 'error' && (
        <div style={styles.panelInline}>
          <PanelError
            title="Couldn't load key metrics."
            message={summary.message}
            onRetry={summary.reload}
          />
          <p style={styles.muted}>
            Is the backend running at the configured API base URL? Set{' '}
            <code>VITE_API_BASE_URL</code> in <code>.env</code> if needed.
          </p>
        </div>
      )}
      {summary.status === 'ready' && (
        <div style={styles.kpiBlock}>
          <KpiRow
            totalHighRiskSegments={summary.data.totalHighRiskSegments}
            activeHazards={summary.data.activeHazards}
          />
          {summary.lastUpdatedAt != null && (
            <p style={styles.updatedAt}>
              Updated {formatClock(summary.lastUpdatedAt)} · auto-refreshes
              every {REFRESH_SECONDS}s
            </p>
          )}
        </div>
      )}

      <div className="dashboard-grid">
        <Panel title="Top black spots" hint="Ranked by risk score">
          {summary.status === 'loading' && (
            <PanelLoading rows={5} label="Loading black spots" />
          )}
          {summary.status === 'error' && (
            <PanelError
              title="Couldn't load black spots."
              message={summary.message}
              onRetry={summary.reload}
            />
          )}
          {summary.status === 'ready' && (
            <BlackSpotsTable spots={summary.data.topBlackSpots} />
          )}
        </Panel>

        <Panel title="Hazard triage queue" hint={hazardsHint}>
          {hazards.status === 'loading' && (
            <PanelLoading rows={5} label="Loading hazard queue" />
          )}
          {hazards.status === 'error' && (
            <PanelError
              title="Couldn't load the hazard queue."
              message={hazards.message}
              onRetry={hazards.reload}
            />
          )}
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
          {summary.status === 'loading' && (
            <PanelLoading blockHeight={160} rows={1} label="Loading risk trend" />
          )}
          {summary.status === 'error' && (
            <PanelError
              title="Couldn't load the risk trend."
              message={summary.message}
              onRetry={summary.reload}
            />
          )}
          {summary.status === 'ready' && (
            <RiskTrendChart trend={summary.data.trend} />
          )}
        </Panel>

        <Panel title="City risk heatmap" hint="Risk-scored grid cells" className="span-full">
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
        <h1 style={styles.title}>SafePath AI — Authority Dashboard</h1>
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

/** Short local wall-clock time, e.g. "21:30:05" — for "last updated" copy. */
function formatClock(d: Date): string {
  return d.toLocaleTimeString();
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
  kpiBlock: { display: 'flex', flexDirection: 'column', gap: 6 },
  updatedAt: {
    margin: 0,
    color: 'var(--text-muted)',
    fontSize: 12,
    textAlign: 'right',
  },
  panelInline: {
    background: 'var(--panel)',
    border: '1px solid var(--panel-border)',
    borderRadius: 12,
    padding: 18,
  },
  muted: { color: 'var(--text-muted)', fontSize: 13, margin: '6px 0 0' },
};
