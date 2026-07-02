import type { BlackSpot } from '../types';
import { scoreToRiskLevel } from '../theme';
import { RiskBadge } from './RiskBadge';
import { PanelEmpty } from './Panel';
import { styles } from './styles';

interface BlackSpotsTableProps {
  spots: BlackSpot[];
}

/** Ranked table of the highest-risk locations (name, risk badge, accidents). */
export function BlackSpotsTable({ spots }: BlackSpotsTableProps) {
  if (spots.length === 0) {
    return (
      <PanelEmpty
        label="No black spots for this region yet."
        detail="High-risk locations will appear here as accident data is analyzed."
      />
    );
  }

  // Rank by risk score descending so the worst locations sit at the top.
  const ranked = [...spots].sort((a, b) => b.riskScore - a.riskScore);

  return (
    <table>
      <thead>
        <tr>
          <th style={styles.th}>#</th>
          <th style={styles.th}>Location</th>
          <th style={styles.thRight}>Risk</th>
          <th style={styles.thRight}>Accidents</th>
        </tr>
      </thead>
      <tbody>
        {ranked.map((spot, i) => {
          const level = scoreToRiskLevel(spot.riskScore);
          return (
            <tr key={spot.id} style={styles.tr}>
              <td style={styles.td}>
                <span style={styles.rank}>{i + 1}</span>
              </td>
              <td style={styles.td}>{spot.name}</td>
              <td style={styles.tdRight}>
                <span style={styles.riskCell}>
                  <RiskBadge level={level} />
                  <span style={styles.muted}>{spot.riskScore.toFixed(1)}</span>
                </span>
              </td>
              <td style={styles.tdRight}>{spot.accidents.toLocaleString()}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}
