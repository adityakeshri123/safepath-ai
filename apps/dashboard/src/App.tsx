import { useEffect, useState } from 'react';
import type { CSSProperties } from 'react';
import { ApiError, getDashboardSummary } from './api/client';
import type { DashboardSummary, RiskLevel } from './types';
import { riskColor, riskLabel, scoreToRiskLevel } from './theme';

type LoadState =
  | { status: 'loading' }
  | { status: 'error'; message: string }
  | { status: 'ready'; data: DashboardSummary };

export default function App() {
  const [state, setState] = useState<LoadState>({ status: 'loading' });

  useEffect(() => {
    let cancelled = false;

    setState({ status: 'loading' });
    getDashboardSummary()
      .then((data) => {
        if (!cancelled) setState({ status: 'ready', data });
      })
      .catch((err: unknown) => {
        if (cancelled) return;
        const message =
          err instanceof ApiError
            ? err.message
            : err instanceof Error
              ? err.message
              : 'Unknown error loading dashboard summary';
        setState({ status: 'error', message });
      });

    return () => {
      cancelled = true;
    };
  }, []);

  return (
    <div style={styles.app}>
      <Header />
      <main style={styles.main}>
        {state.status === 'loading' && <Loading />}
        {state.status === 'error' && <ErrorPanel message={state.message} />}
        {state.status === 'ready' && <SummaryView data={state.data} />}
      </main>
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

/** A colored dot ALWAYS paired with a text label (never color-only). */
function RiskDot({ level }: { level: RiskLevel }) {
  return (
    <span
      role="img"
      aria-label={`${riskLabel(level)} risk`}
      style={{
        display: 'inline-block',
        width: 12,
        height: 12,
        borderRadius: '50%',
        marginRight: 6,
        background: riskColor(level),
      }}
    />
  );
}

/** Text badge tinted by risk level; the label text carries the meaning. */
function RiskBadge({ level }: { level: RiskLevel }) {
  return (
    <span
      style={{
        display: 'inline-flex',
        alignItems: 'center',
        gap: 6,
        padding: '2px 8px',
        borderRadius: 999,
        fontSize: 12,
        fontWeight: 600,
        color: '#fff',
        background: riskColor(level),
      }}
    >
      {riskLabel(level)}
    </span>
  );
}

function Loading() {
  return <p style={styles.muted}>Loading dashboard…</p>;
}

function ErrorPanel({ message }: { message: string }) {
  return (
    <section style={{ ...styles.panel, borderColor: riskColor('high') }}>
      <h2 style={styles.panelTitle}>Could not load dashboard</h2>
      <p style={styles.muted}>{message}</p>
      <p style={styles.muted}>
        Is the backend running at the configured API base URL? Set{' '}
        <code>VITE_API_BASE_URL</code> in <code>.env</code> if needed.
      </p>
    </section>
  );
}

function SummaryView({ data }: { data: DashboardSummary }) {
  return (
    <>
      <section style={styles.kpiRow}>
        <KpiCard
          label="High-risk segments"
          value={data.totalHighRiskSegments}
          accent={riskColor('high')}
        />
        <KpiCard
          label="Active hazards"
          value={data.activeHazards}
          accent={riskColor('medium')}
        />
      </section>

      <div style={styles.grid}>
        <BlackSpotsTable data={data} />
        <HeatmapPlaceholder />
      </div>
    </>
  );
}

function KpiCard({
  label,
  value,
  accent,
}: {
  label: string;
  value: number;
  accent: string;
}) {
  return (
    <div style={{ ...styles.panel, borderLeft: `4px solid ${accent}` }}>
      <div style={styles.kpiValue}>{value.toLocaleString()}</div>
      <div style={styles.muted}>{label}</div>
    </div>
  );
}

function BlackSpotsTable({ data }: { data: DashboardSummary }) {
  const spots = data.topBlackSpots;
  return (
    <section style={styles.panel}>
      <h2 style={styles.panelTitle}>Top black spots</h2>
      {spots.length === 0 ? (
        <p style={styles.muted}>No black spots reported for this region.</p>
      ) : (
        <table>
          <thead>
            <tr>
              <th style={styles.th}>Location</th>
              <th style={styles.thRight}>Risk</th>
              <th style={styles.thRight}>Accidents</th>
            </tr>
          </thead>
          <tbody>
            {spots.map((spot) => {
              const level = scoreToRiskLevel(spot.riskScore);
              return (
                <tr key={spot.id} style={styles.tr}>
                  <td style={styles.td}>{spot.name}</td>
                  <td style={styles.tdRight}>
                    <span style={styles.riskCell}>
                      <RiskBadge level={level} />
                      <span style={styles.muted}>
                        {spot.riskScore.toFixed(1)}
                      </span>
                    </span>
                  </td>
                  <td style={styles.tdRight}>
                    {spot.accidents.toLocaleString()}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      )}
    </section>
  );
}

function HeatmapPlaceholder() {
  return (
    <section style={styles.panel}>
      <h2 style={styles.panelTitle}>City risk heatmap</h2>
      <div style={styles.heatmapBox}>
        <span style={styles.heatmapNote}>Heatmap — Phase 4</span>
      </div>
      <p style={styles.muted}>
        Map + risk overlay lands in Phase 4 (MapLibre / Google Maps JS,{' '}
        <code>GET /dashboard/heatmap</code>).
      </p>
    </section>
  );
}

const styles: Record<string, CSSProperties> = {
  app: {
    maxWidth: 1100,
    margin: '0 auto',
    padding: '24px 20px 48px',
  },
  header: {
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'flex-start',
    flexWrap: 'wrap',
    gap: 16,
    paddingBottom: 20,
    borderBottom: '1px solid var(--panel-border)',
    marginBottom: 24,
  },
  title: { margin: 0, fontSize: 22, fontWeight: 700 },
  subtitle: { margin: '6px 0 0', color: 'var(--text-muted)', fontSize: 14 },
  legend: { display: 'flex', gap: 16, alignItems: 'center', fontSize: 13 },
  legendItem: { display: 'inline-flex', alignItems: 'center' },
  main: { display: 'flex', flexDirection: 'column', gap: 24 },
  kpiRow: {
    display: 'grid',
    gridTemplateColumns: 'repeat(auto-fit, minmax(200px, 1fr))',
    gap: 16,
  },
  grid: {
    display: 'grid',
    gridTemplateColumns: 'repeat(auto-fit, minmax(320px, 1fr))',
    gap: 16,
    alignItems: 'start',
  },
  panel: {
    background: 'var(--panel)',
    border: '1px solid var(--panel-border)',
    borderRadius: 12,
    padding: 18,
  },
  panelTitle: { margin: '0 0 12px', fontSize: 15, fontWeight: 600 },
  kpiValue: { fontSize: 34, fontWeight: 700, lineHeight: 1.1 },
  muted: { color: 'var(--text-muted)', fontSize: 13, margin: 0 },
  th: {
    textAlign: 'left',
    padding: '8px 6px',
    fontSize: 12,
    color: 'var(--text-muted)',
    borderBottom: '1px solid var(--panel-border)',
  },
  thRight: {
    textAlign: 'right',
    padding: '8px 6px',
    fontSize: 12,
    color: 'var(--text-muted)',
    borderBottom: '1px solid var(--panel-border)',
  },
  tr: { borderBottom: '1px solid var(--panel-border)' },
  td: { padding: '10px 6px', fontSize: 14 },
  tdRight: { padding: '10px 6px', fontSize: 14, textAlign: 'right' },
  riskCell: {
    display: 'inline-flex',
    alignItems: 'center',
    gap: 8,
    justifyContent: 'flex-end',
  },
  heatmapBox: {
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    minHeight: 220,
    borderRadius: 10,
    border: '1px dashed var(--panel-border)',
    background:
      'repeating-linear-gradient(45deg, rgba(255,255,255,0.02), rgba(255,255,255,0.02) 12px, transparent 12px, transparent 24px)',
  },
  heatmapNote: { color: 'var(--text-muted)', fontSize: 14, fontWeight: 600 },
};
