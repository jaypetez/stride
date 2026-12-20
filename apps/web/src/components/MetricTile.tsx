import { hrefFor } from '../routes';

/** One metric tile as the API sends it (core `metricTileView`): every word and number is the engine's. */
export interface MetricTileData {
  id: string;
  name: string;
  tone: 'neutral' | 'accent' | 'accent2' | 'warn' | 'danger';
  valueText: string | null;
  unitText: string | null;
  statusWord: string | null;
  changeText: string | null;
  changeDirection: 'up' | 'down' | 'flat' | null;
  emptyText: string | null;
  label: string;
  sparkline: { date: string; value: number | null }[];
}

const ARROW = { up: '↑', down: '↓', flat: '' } as const;
const W = 200;
const H = 32;

/** The tile's sparkline: a line through the known points and a dot on the last; no axes. Decorative. */
export function Sparkline({ points }: { points: MetricTileData['sparkline'] }) {
  const known = points
    .map((p, i) => ({ i, v: p.value }))
    .filter((p): p is { i: number; v: number } => p.v !== null);
  if (known.length < 2) return null;
  const lo = Math.min(...known.map((p) => p.v));
  const hi = Math.max(...known.map((p) => p.v));
  const span = hi - lo || 1;
  const n = Math.max(points.length - 1, 1);
  const x = (i: number) => 2 + (i / n) * (W - 4);
  const y = (v: number) => H - 3 - ((v - lo) / span) * (H - 6);
  const d = known.map((p, k) => `${k === 0 ? 'M' : 'L'}${x(p.i).toFixed(1)},${y(p.v).toFixed(1)}`);
  const last = known[known.length - 1] as { i: number; v: number };
  return (
    <svg
      className="metric-spark"
      viewBox={`0 0 ${W} ${H}`}
      preserveAspectRatio="none"
      aria-hidden="true"
      focusable="false"
    >
      <path d={d.join(' ')} />
      <circle cx={x(last.i)} cy={y(last.v)} r={3} />
    </svg>
  );
}

/**
 * NAV-011 metric tile (docs/design/progress.md §1): one link to the metric's
 * page with one spoken label (name, value with unit, status, change). The
 * engine's label is the link's text for assistive tech and the laid-out parts
 * are hidden from it, so the name is spoken once and starts with the visible
 * metric name (no `aria-label` that could drift from the visible text). Nothing
 * inside it is separately focusable; colour never carries meaning alone (the
 * status is a word, the change is words).
 */
export function MetricTile({ tile }: { tile: MetricTileData }) {
  return (
    <a
      className={`metric-tile tone-${tile.tone}`}
      href={hrefFor(`progress/metric/${tile.id}`)}
      data-testid={`progress.tile.${tile.id}`}
    >
      <span className="sr-only">{tile.label}</span>
      <span className="metric-name" aria-hidden="true">
        {tile.name} <span className="metric-chevron">›</span>
      </span>
      {tile.emptyText ? (
        <span className="metric-empty" aria-hidden="true">
          {tile.emptyText}
        </span>
      ) : (
        <span aria-hidden="true" className="metric-body">
          <span className="metric-value">
            {tile.valueText}
            {tile.unitText && <span className="metric-unit"> {tile.unitText}</span>}
          </span>
          {tile.statusWord && <span className="metric-status">{tile.statusWord}</span>}
          {tile.changeText && (
            <span className="metric-change">
              {tile.changeDirection && ARROW[tile.changeDirection] && (
                <>{ARROW[tile.changeDirection]} </>
              )}
              {tile.changeText}
            </span>
          )}
          <Sparkline points={tile.sparkline} />
        </span>
      )}
    </a>
  );
}

/** Tiles in the hub's grid (2 / 3 / 4 columns by container width). */
export function MetricTileGrid({ tiles }: { tiles: MetricTileData[] }) {
  return (
    <ul className="metric-grid">
      {tiles.map((t) => (
        <li key={t.id}>
          <MetricTile tile={t} />
        </li>
      ))}
    </ul>
  );
}
