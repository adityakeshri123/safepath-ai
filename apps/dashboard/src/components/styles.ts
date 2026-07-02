// Shared inline-style tokens for the dashboard. Kept in one place so every
// panel renders with the same calm, data-dense look and spacing rhythm.
import type { CSSProperties } from 'react';

export const styles: Record<string, CSSProperties> = {
  panel: {
    background: 'var(--panel)',
    border: '1px solid var(--panel-border)',
    borderRadius: 12,
    padding: 18,
    display: 'flex',
    flexDirection: 'column',
    minHeight: 0,
  },
  panelHeader: {
    display: 'flex',
    justifyContent: 'space-between',
    alignItems: 'baseline',
    gap: 12,
    marginBottom: 12,
  },
  panelTitle: { margin: 0, fontSize: 15, fontWeight: 600 },
  panelHint: { color: 'var(--text-muted)', fontSize: 12, margin: 0 },
  muted: { color: 'var(--text-muted)', fontSize: 13, margin: 0 },
  th: {
    textAlign: 'left',
    padding: '8px 6px',
    fontSize: 12,
    color: 'var(--text-muted)',
    borderBottom: '1px solid var(--panel-border)',
    fontWeight: 600,
  },
  thRight: {
    textAlign: 'right',
    padding: '8px 6px',
    fontSize: 12,
    color: 'var(--text-muted)',
    borderBottom: '1px solid var(--panel-border)',
    fontWeight: 600,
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
  rank: {
    display: 'inline-flex',
    alignItems: 'center',
    justifyContent: 'center',
    width: 20,
    height: 20,
    borderRadius: 6,
    background: 'var(--bg)',
    border: '1px solid var(--panel-border)',
    fontSize: 12,
    fontWeight: 700,
    color: 'var(--text-muted)',
    marginRight: 8,
  },
};
