import type { CSSProperties, ReactNode } from 'react';
import { riskColor } from '../theme';
import { styles } from './styles';
import { LoadingSkeleton } from './LoadingSkeleton';

interface PanelProps {
  title: string;
  /** Optional short hint shown to the right of the title. */
  hint?: ReactNode;
  /** Extra class (e.g. "span-full" for the responsive grid). */
  className?: string;
  /** Extra style merged onto the panel container. */
  style?: CSSProperties;
  children: ReactNode;
}

/** Card container shared by every dashboard panel. */
export function Panel({ title, hint, className, style, children }: PanelProps) {
  return (
    <section className={className} style={{ ...styles.panel, ...style }}>
      <div style={styles.panelHeader}>
        <h2 style={styles.panelTitle}>{title}</h2>
        {hint != null && <span style={styles.panelHint}>{hint}</span>}
      </div>
      {children}
    </section>
  );
}

interface PanelLoadingProps {
  /** Number of skeleton lines (roughly one per expected row). */
  rows?: number;
  /** Tall skeleton block for chart/map panels. */
  blockHeight?: number;
  /** Accessible label for screen readers. */
  label?: string;
}

/** Skeleton placeholder for a panel body while its data loads. */
export function PanelLoading({ rows, blockHeight, label }: PanelLoadingProps) {
  return <LoadingSkeleton rows={rows} blockHeight={blockHeight} label={label} />;
}

interface PanelEmptyProps {
  /** Short friendly headline, e.g. "No active hazards — all clear." */
  label: string;
  /** Optional second line explaining when data will appear. */
  detail?: string;
  /** "check" for good news (all clear), "inbox" for plain no-data. */
  icon?: 'inbox' | 'check';
}

/** Empty state for when a query succeeds but returns no rows. */
export function PanelEmpty({ label, detail, icon = 'inbox' }: PanelEmptyProps) {
  return (
    <div style={local.emptyWrap}>
      <span
        aria-hidden="true"
        style={{
          ...local.emptyIcon,
          color: icon === 'check' ? riskColor('low') : 'var(--text-muted)',
        }}
      >
        {icon === 'check' ? <CheckCircleIcon /> : <InboxIcon />}
      </span>
      <p style={local.emptyTitle}>{label}</p>
      {detail != null && <p style={{ ...styles.muted, margin: 0 }}>{detail}</p>}
    </div>
  );
}

interface PanelErrorProps {
  /** Short human headline, e.g. "Couldn't load the hazard queue." */
  title?: string;
  /** Technical detail (network error, HTTP status) shown small underneath. */
  message: string;
  /** When provided, renders a Retry button that re-runs the loader. */
  onRetry?: () => void;
}

/** Inline per-panel error with an optional Retry — never a blank panel. */
export function PanelError({
  title = "Couldn't load this panel.",
  message,
  onRetry,
}: PanelErrorProps) {
  return (
    <div role="alert" style={local.errorWrap}>
      <p style={local.errorTitle}>{title}</p>
      <p style={{ ...styles.muted, margin: 0 }}>{message}</p>
      {onRetry != null && (
        <button type="button" onClick={onRetry} style={local.retryButton}>
          Retry
        </button>
      )}
    </div>
  );
}

/** Feather-style "inbox" outline icon (no data yet). */
function InboxIcon() {
  return (
    <svg
      width="22"
      height="22"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <polyline points="22 12 16 12 14 15 10 15 8 12 2 12" />
      <path d="M5.45 5.11 2 12v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-6l-3.45-6.89A2 2 0 0 0 16.76 4H7.24a2 2 0 0 0-1.79 1.11z" />
    </svg>
  );
}

/** Feather-style "check circle" outline icon (all clear). */
function CheckCircleIcon() {
  return (
    <svg
      width="22"
      height="22"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <path d="M22 11.08V12a10 10 0 1 1-5.93-9.14" />
      <polyline points="22 4 12 14.01 9 11.27" />
    </svg>
  );
}

const local: Record<string, CSSProperties> = {
  emptyWrap: {
    display: 'flex',
    flexDirection: 'column',
    alignItems: 'center',
    textAlign: 'center',
    gap: 6,
    padding: '22px 12px',
  },
  emptyIcon: { display: 'inline-flex', lineHeight: 0 },
  emptyTitle: { margin: 0, fontSize: 14, fontWeight: 600 },
  errorWrap: {
    display: 'flex',
    flexDirection: 'column',
    alignItems: 'flex-start',
    gap: 4,
    padding: '6px 0',
  },
  errorTitle: {
    margin: 0,
    fontSize: 14,
    fontWeight: 600,
    color: riskColor('high'),
  },
  retryButton: {
    marginTop: 8,
    padding: '6px 16px',
    borderRadius: 8,
    border: '1px solid var(--panel-border)',
    background: 'var(--bg)',
    color: 'var(--text)',
    fontSize: 13,
    fontWeight: 600,
    cursor: 'pointer',
  },
};
