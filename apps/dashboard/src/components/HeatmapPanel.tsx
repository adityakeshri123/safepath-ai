import { useEffect, useRef, useState } from 'react';
import type { CSSProperties } from 'react';
// Type-only import: erased at compile time, so it does not force MapLibre to
// load eagerly (the runtime import stays dynamic for graceful degradation).
import type { Map as MapLibreMap } from 'maplibre-gl';
import { cellToBoundary, cellToLatLng } from 'h3-js';
import { getHeatmap } from '../api/client';
import type { BBox, HeatmapCell, HeatmapResponse } from '../types';
import { riskColor, riskLabel } from '../theme';
import { useAsync } from '../hooks/useAsync';
import { RiskDot } from './RiskBadge';
import { PanelEmpty, PanelError, PanelLoading } from './Panel';
import { styles } from './styles';

// Default viewport for the demo city (Bengaluru). bbox = minLng,minLat,maxLng,maxLat.
const BENGALURU_CENTER: [number, number] = [77.5946, 12.9716];
const DEFAULT_BBOX: BBox = [77.45, 12.85, 77.75, 13.1];
const DEFAULT_ZOOM = 11;

// Public demo raster style (OSM). If this fails to load we degrade to the list.
const BASE_STYLE_URL =
  'https://basemaps.cartocdn.com/gl/positron-gl-style/style.json';

// How long to wait for the map to signal `load` before assuming tiles failed.
const MAP_LOAD_TIMEOUT_MS = 8000;

type MapStatus = 'init' | 'ready' | 'failed';

/**
 * City risk heatmap. Fetches H3 risk cells from the API (independent of the
 * map) and renders them as colored polygons on a MapLibre base map. If the map
 * style/tiles fail to load, it degrades gracefully to a ranked list of the
 * highest-risk cells so the risk data is never hidden behind the map.
 */
export function HeatmapPanel() {
  const state = useAsync<HeatmapResponse>(
    () => getHeatmap(DEFAULT_BBOX),
    'Failed to load heatmap',
    [],
  );

  if (state.status === 'loading') return <PanelLoading label="Loading heatmap…" />;
  if (state.status === 'error') {
    // The map can't help without data — surface the error and still show the
    // note so the operator knows the panel is degraded, not broken.
    return (
      <div>
        <PanelError message={state.message} />
        <DegradedNote reason="Risk grid data is unavailable right now." />
      </div>
    );
  }

  return <HeatmapBody data={state.data} />;
}

function HeatmapBody({ data }: { data: HeatmapResponse }) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const [mapStatus, setMapStatus] = useState<MapStatus>('init');
  // Ref copy of the status so the load-timeout callback reads the latest value.
  const mapStatusRef = useRef<MapStatus>('init');

  useEffect(() => {
    mapStatusRef.current = mapStatus;
  }, [mapStatus]);

  useEffect(() => {
    if (data.cells.length === 0) return;
    if (!containerRef.current) return;

    let cancelled = false;
    // Any handle we need to clean up regardless of how far init got.
    let cleanup: () => void = () => {};

    // Dynamically import MapLibre so a bundling / load failure degrades to the
    // list rather than crashing the whole dashboard. The stylesheet is loaded
    // lazily alongside it.
    Promise.all([import('maplibre-gl'), loadMapLibreCss()])
      .then(([maplibre]) => {
        if (cancelled || !containerRef.current) return;
        const maplibregl = maplibre.default;

        const map = new maplibregl.Map({
          container: containerRef.current,
          style: BASE_STYLE_URL,
          center: BENGALURU_CENTER,
          zoom: DEFAULT_ZOOM,
        });

        // If the style/tiles don't finish loading in time, treat it as failed
        // and fall back to the list view.
        const timeout = window.setTimeout(() => {
          if (mapStatusRef.current !== 'ready') setStatus('failed');
        }, MAP_LOAD_TIMEOUT_MS);

        const onError = (): void => setStatus('failed');
        const onLoad = (): void => {
          if (cancelled) return;
          window.clearTimeout(timeout);
          try {
            addHeatmapLayer(map, data.cells);
            setStatus('ready');
          } catch {
            setStatus('failed');
          }
        };

        map.on('error', onError);
        map.on('load', onLoad);

        cleanup = () => {
          window.clearTimeout(timeout);
          map.off('error', onError);
          map.off('load', onLoad);
          map.remove();
        };
      })
      .catch(() => {
        if (!cancelled) setStatus('failed');
      });

    function setStatus(next: MapStatus): void {
      mapStatusRef.current = next;
      if (!cancelled) setMapStatus(next);
    }

    return () => {
      cancelled = true;
      cleanup();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [data]);

  if (data.cells.length === 0) {
    return <PanelEmpty label="No risk cells returned for this viewport." />;
  }

  return (
    <div>
      {mapStatus !== 'failed' ? (
        <div
          ref={containerRef}
          style={mapStyles.map}
          aria-label="City risk heatmap"
        >
          {mapStatus === 'init' && (
            <div style={mapStyles.overlay}>
              <span style={styles.muted}>Loading map…</span>
            </div>
          )}
        </div>
      ) : (
        <DegradedNote reason="Map tiles or base style could not load. Showing the ranked risk grid instead." />
      )}

      {/* Always-visible ranked list — the data does not depend on the map. */}
      <RiskCellList cells={data.cells} />

      <p style={{ ...styles.muted, marginTop: 8 }}>
        {data.cells.length.toLocaleString()} cells · generated{' '}
        {formatTime(data.generatedAt)}
        {data.ttlSeconds > 0 && ` · valid ~${Math.round(data.ttlSeconds / 60)} min`}
      </p>
    </div>
  );
}

/** Adds the H3 cells as a GeoJSON fill layer colored by risk level. */
function addHeatmapLayer(map: MapLibreMap, cells: HeatmapCell[]): void {
  const features = cells.map((cell) => ({
    type: 'Feature' as const,
    properties: { color: riskColor(cell.riskLevel) },
    geometry: {
      type: 'Polygon' as const,
      // h3-js GeoJSON mode returns [lng, lat] rings with a closed loop.
      coordinates: [cellToBoundary(cell.h3, true)],
    },
  }));

  map.addSource('risk-cells', {
    type: 'geojson',
    data: { type: 'FeatureCollection', features },
  });

  map.addLayer({
    id: 'risk-cells-fill',
    type: 'fill',
    source: 'risk-cells',
    paint: {
      'fill-color': ['get', 'color'],
      'fill-opacity': 0.45,
    },
  });
  map.addLayer({
    id: 'risk-cells-outline',
    type: 'line',
    source: 'risk-cells',
    paint: {
      'line-color': ['get', 'color'],
      'line-width': 1,
      'line-opacity': 0.8,
    },
  });
}

/** Ranked list of highest-risk cells — the map-independent data view. */
function RiskCellList({ cells }: { cells: HeatmapCell[] }) {
  const top = [...cells].sort((a, b) => b.riskScore - a.riskScore).slice(0, 8);
  return (
    <table style={{ marginTop: 12 }}>
      <thead>
        <tr>
          <th style={styles.th}>Grid cell</th>
          <th style={styles.th}>Center (lat, lng)</th>
          <th style={styles.thRight}>Risk</th>
        </tr>
      </thead>
      <tbody>
        {top.map((cell) => {
          const [lat, lng] = cellToLatLng(cell.h3);
          return (
            <tr key={cell.h3} style={styles.tr}>
              <td style={styles.td}>
                <code style={mapStyles.code}>{cell.h3}</code>
              </td>
              <td style={styles.td}>
                {lat.toFixed(3)}, {lng.toFixed(3)}
              </td>
              <td style={styles.tdRight}>
                <span style={styles.riskCell}>
                  <RiskDot level={cell.riskLevel} />
                  <span>
                    {riskLabel(cell.riskLevel)} · {cell.riskScore.toFixed(1)}
                  </span>
                </span>
              </td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}

/** The graceful-degradation note shown when the map cannot render. */
function DegradedNote({ reason }: { reason: string }) {
  return (
    <div role="status" style={mapStyles.note}>
      <strong>Map unavailable.</strong> {reason}
    </div>
  );
}

function formatTime(iso: string): string {
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleString();
}

// Injects the MapLibre stylesheet once (idempotent). Resolved via Vite's `?url`
// import so it is bundled/fingerprinted without pulling CSS into the type graph.
let cssPromise: Promise<void> | null = null;
function loadMapLibreCss(): Promise<void> {
  if (cssPromise) return cssPromise;
  cssPromise = import('maplibre-gl/dist/maplibre-gl.css?url').then((mod) => {
    const href = mod.default;
    if (document.querySelector(`link[href="${href}"]`)) return;
    const link = document.createElement('link');
    link.rel = 'stylesheet';
    link.href = href;
    document.head.appendChild(link);
  });
  return cssPromise;
}

const mapStyles: Record<string, CSSProperties> = {
  map: {
    position: 'relative',
    height: 280,
    borderRadius: 10,
    overflow: 'hidden',
    border: '1px solid var(--panel-border)',
    background: 'var(--bg)',
  },
  overlay: {
    position: 'absolute',
    inset: 0,
    display: 'flex',
    alignItems: 'center',
    justifyContent: 'center',
    zIndex: 1,
    pointerEvents: 'none',
  },
  note: {
    padding: '10px 12px',
    borderRadius: 10,
    border: '1px dashed var(--panel-border)',
    background: 'var(--bg)',
    color: 'var(--text-muted)',
    fontSize: 13,
  },
  code: { fontSize: 12, color: 'var(--text-muted)' },
};
