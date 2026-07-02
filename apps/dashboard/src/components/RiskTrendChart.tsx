import type { CSSProperties } from 'react';
import type { TrendPoint } from '../types';
import { riskColor, scoreToRiskLevel, riskLabel } from '../theme';
import { PanelEmpty } from './Panel';
import { styles } from './styles';

interface RiskTrendChartProps {
  trend: TrendPoint[];
}

// Fixed 0–10 risk domain and SVG viewBox. The chart scales to its container
// via width:100% on the <svg>, so no measurement / extra deps are needed.
const VIEW_W = 640;
const VIEW_H = 200;
const PAD = { top: 16, right: 12, bottom: 28, left: 32 };
const RISK_MIN = 0;
const RISK_MAX = 10;

/**
 * Lightweight inline-SVG line chart of average risk over time. No charting
 * dependency — keeps the bundle small. Points are colored by risk level so
 * the trend reads at a glance, and every point exposes a tooltip <title>.
 */
export function RiskTrendChart({ trend }: RiskTrendChartProps) {
  if (trend.length === 0) {
    return (
      <PanelEmpty
        label="No trend data for the selected range."
        detail="Daily averages appear once risk history builds up."
      />
    );
  }

  const plotW = VIEW_W - PAD.left - PAD.right;
  const plotH = VIEW_H - PAD.top - PAD.bottom;

  const x = (i: number): number => {
    if (trend.length === 1) return PAD.left + plotW / 2;
    return PAD.left + (i / (trend.length - 1)) * plotW;
  };
  const y = (risk: number): number => {
    const clamped = Math.max(RISK_MIN, Math.min(RISK_MAX, risk));
    const ratio = (clamped - RISK_MIN) / (RISK_MAX - RISK_MIN);
    return PAD.top + (1 - ratio) * plotH;
  };

  const linePath = trend
    .map((p, i) => `${i === 0 ? 'M' : 'L'} ${x(i).toFixed(1)} ${y(p.avgRisk).toFixed(1)}`)
    .join(' ');

  // Horizontal gridlines at the risk-band thresholds (0/4/7/10).
  const gridLevels = [0, 4, 7, 10];

  const last = trend[trend.length - 1];
  const lastLevel = scoreToRiskLevel(last.avgRisk);

  return (
    <div>
      <svg
        viewBox={`0 0 ${VIEW_W} ${VIEW_H}`}
        width="100%"
        role="img"
        aria-label={`Average risk over time. Latest ${last.avgRisk.toFixed(
          1,
        )} out of 10 (${riskLabel(lastLevel)}).`}
        style={{ display: 'block' }}
      >
        {gridLevels.map((lvl) => (
          <g key={lvl}>
            <line
              x1={PAD.left}
              x2={VIEW_W - PAD.right}
              y1={y(lvl)}
              y2={y(lvl)}
              stroke="var(--panel-border)"
              strokeWidth={1}
            />
            <text
              x={PAD.left - 6}
              y={y(lvl) + 3}
              textAnchor="end"
              fontSize={10}
              fill="var(--text-muted)"
            >
              {lvl}
            </text>
          </g>
        ))}

        <path d={linePath} fill="none" stroke="var(--text)" strokeWidth={2} />

        {trend.map((p, i) => {
          const level = scoreToRiskLevel(p.avgRisk);
          return (
            <circle
              key={p.date}
              cx={x(i)}
              cy={y(p.avgRisk)}
              r={3.5}
              fill={riskColor(level)}
              stroke="var(--panel)"
              strokeWidth={1.5}
            >
              <title>
                {p.date}: {p.avgRisk.toFixed(1)} / 10 ({riskLabel(level)})
              </title>
            </circle>
          );
        })}

        <text
          x={PAD.left}
          y={VIEW_H - 8}
          fontSize={10}
          fill="var(--text-muted)"
        >
          {trend[0].date}
        </text>
        <text
          x={VIEW_W - PAD.right}
          y={VIEW_H - 8}
          textAnchor="end"
          fontSize={10}
          fill="var(--text-muted)"
        >
          {last.date}
        </text>
      </svg>

      <p style={{ ...styles.muted, marginTop: 8 }}>
        Latest average risk{' '}
        <strong style={{ color: riskColor(lastLevel) }}>
          {last.avgRisk.toFixed(1)} / 10
        </strong>{' '}
        ({riskLabel(lastLevel)}) on {last.date}.
      </p>
    </div>
  );
}

// Exported only so the container can reserve consistent vertical space.
export const trendChartMinHeight: CSSProperties = { minHeight: VIEW_H };
