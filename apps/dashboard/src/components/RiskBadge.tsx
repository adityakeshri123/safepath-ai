import type { RiskLevel } from '../types';
import { riskColor, riskLabel } from '../theme';

/**
 * A colored dot ALWAYS paired with a text label (never color-only) so risk is
 * legible without relying on color perception.
 */
export function RiskDot({ level }: { level: RiskLevel }) {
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
export function RiskBadge({ level }: { level: RiskLevel }) {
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
