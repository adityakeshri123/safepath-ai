import type { CSSProperties } from 'react';
import type { Hazard, HazardStatus } from '../types';
import { hazardStatusLabel, hazardTypeLabel } from '../theme';
import { PanelEmpty } from './Panel';
import { styles } from './styles';

interface HazardTriageQueueProps {
  hazards: Hazard[];
}

/**
 * List of active community hazard reports for triage. Sorted by votes
 * (crowd-confirmed reports first) so the authority sees the most-corroborated
 * hazards at the top.
 */
export function HazardTriageQueue({ hazards }: HazardTriageQueueProps) {
  if (hazards.length === 0) {
    return (
      <PanelEmpty
        icon="check"
        label="No active hazards — all clear."
        detail="New community reports will appear here automatically."
      />
    );
  }

  const ordered = [...hazards].sort((a, b) => b.votes - a.votes);

  return (
    <table>
      <thead>
        <tr>
          <th style={styles.th}>Type</th>
          <th style={styles.th}>Status</th>
          <th style={styles.thRight}>Votes</th>
        </tr>
      </thead>
      <tbody>
        {ordered.map((h) => (
          <tr key={h.id} style={styles.tr}>
            <td style={styles.td}>
              <div style={{ fontWeight: 600 }}>{hazardTypeLabel(h.type)}</div>
              {h.description != null && h.description !== '' && (
                <div style={styles.muted}>{h.description}</div>
              )}
            </td>
            <td style={styles.td}>
              <StatusPill status={h.status} />
            </td>
            <td style={styles.tdRight}>{h.votes.toLocaleString()}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/** Text pill for hazard status — the label carries the meaning, not color. */
function StatusPill({ status }: { status: HazardStatus }) {
  return (
    <span
      style={{
        ...pillBase,
        ...(status === 'active' ? pillActive : pillNeutral),
      }}
    >
      {hazardStatusLabel(status)}
    </span>
  );
}

const pillBase: CSSProperties = {
  display: 'inline-block',
  padding: '2px 8px',
  borderRadius: 999,
  fontSize: 12,
  fontWeight: 600,
  border: '1px solid var(--panel-border)',
};
const pillActive: CSSProperties = {
  color: 'var(--text)',
  background: 'var(--bg)',
};
const pillNeutral: CSSProperties = {
  color: 'var(--text-muted)',
  background: 'transparent',
};
