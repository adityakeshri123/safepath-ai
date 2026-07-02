import type { CSSProperties } from 'react';

// Varied widths so stacked lines read as a table placeholder, not a solid block.
const LINE_WIDTHS = ['100%', '92%', '97%', '85%', '94%', '88%'];

interface LoadingSkeletonProps {
  /** Number of shimmer lines (table-ish placeholder). */
  rows?: number;
  /** Optional tall block above the lines (chart / map placeholder). */
  blockHeight?: number;
  /** Accessible label announced while the panel loads. */
  label?: string;
}

/**
 * Shimmering placeholder used by every panel while its data loads. Reserves
 * roughly the same vertical space as the loaded content so the layout does
 * not jump when data arrives. The shimmer lives in `.skeleton` (index.css)
 * and respects prefers-reduced-motion.
 */
export function LoadingSkeleton({
  rows = 4,
  blockHeight,
  label = 'Loading',
}: LoadingSkeletonProps) {
  return (
    <div role="status" aria-live="polite" aria-label={label} style={wrap}>
      {blockHeight != null && (
        <div
          className="skeleton"
          style={{ height: blockHeight, borderRadius: 10 }}
        />
      )}
      {Array.from({ length: rows }, (_, i) => (
        <div
          key={i}
          className="skeleton"
          style={{ height: 14, width: LINE_WIDTHS[i % LINE_WIDTHS.length] }}
        />
      ))}
    </div>
  );
}

const wrap: CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 10,
  padding: '4px 0',
};
