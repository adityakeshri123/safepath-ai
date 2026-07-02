import type { CSSProperties, ReactNode } from 'react';
import { riskColor } from '../theme';
import { styles } from './styles';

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

/** Neutral loading line for use inside a panel body. */
export function PanelLoading({ label = 'Loading…' }: { label?: string }) {
  return (
    <p style={styles.muted} aria-live="polite">
      {label}
    </p>
  );
}

/** Empty-state line for when a query succeeds but returns no rows. */
export function PanelEmpty({ label }: { label: string }) {
  return <p style={styles.muted}>{label}</p>;
}

/** Error-state line, tinted with the high-risk color as an alert cue. */
export function PanelError({ message }: { message: string }) {
  return (
    <p
      role="alert"
      style={{ ...styles.muted, color: riskColor('high') }}
      title={message}
    >
      Could not load: {message}
    </p>
  );
}
