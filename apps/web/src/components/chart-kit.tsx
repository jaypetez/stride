import type { ReactNode } from 'react';
import { ResponsiveContainer } from 'recharts';

/**
 * Shared pieces for the Recharts charts (RACE-003). Colours are CSS variables
 * from the brand tokens (`theme/tokens.css`), so both themes work without
 * re-rendering; numbers always come from core via the API.
 */

/** Recessive grid and axis styling shared by every chart. */
export const GRID = { stroke: 'var(--chart-grid)', strokeDasharray: '3 4', vertical: false };
export const AXIS_TICK = { fill: 'var(--chart-axis)', fontSize: 11 };
export const AXIS_LINE = { stroke: 'var(--chart-grid)' };

const monthDay = new Intl.DateTimeFormat('en-US', {
  month: 'short',
  day: 'numeric',
  timeZone: 'UTC',
});
const longDate = new Intl.DateTimeFormat('en-US', {
  weekday: 'short',
  month: 'short',
  day: 'numeric',
  year: 'numeric',
  timeZone: 'UTC',
});

const parseKey = (key: string) => new Date(`${key.slice(0, 10)}T00:00:00Z`);

/** `2026-07-08` -> `Jul 8` (date keys are calendar days, so format in UTC). */
export const formatMonthDay = (key: string) => monthDay.format(parseKey(key));
/** `2026-07-08` -> `Wed, Jul 8, 2026`. */
export const formatLongDate = (key: string) => longDate.format(parseKey(key));

/**
 * Fills the card's width at a fixed height. `initialDimension` lets the chart
 * render before (or without) a ResizeObserver measurement, e.g. in unit tests.
 */
export function ChartBox({ height, children }: { height: number; children: ReactNode }) {
  return (
    <div className="chart-box" style={{ height }}>
      <ResponsiveContainer width="100%" height={height} initialDimension={{ width: 640, height }}>
        {children}
      </ResponsiveContainer>
    </div>
  );
}

/** Two-or-more toggle buttons exposing their state via `aria-pressed`. */
export function Segmented<T extends string>({
  label,
  options,
  value,
  onChange,
}: {
  label: string;
  options: ReadonlyArray<{ value: T; label: string }>;
  value: T;
  onChange: (value: T) => void;
}) {
  return (
    <fieldset className="mode-toggle chart-toggle" aria-label={label}>
      {options.map((o) => (
        <button
          key={o.value}
          type="button"
          className={o.value === value ? 'active' : ''}
          aria-pressed={o.value === value}
          onClick={() => onChange(o.value)}
        >
          {o.label}
        </button>
      ))}
    </fieldset>
  );
}

/** Tooltip shell; rows are label/value pairs with an optional swatch class. */
export function TooltipCard({
  title,
  rows,
}: {
  title: string;
  rows: ReadonlyArray<{ key: string; label: string; value: string; swatch?: string }>;
}) {
  return (
    <div className="chart-tooltip">
      <p className="chart-tooltip-title">{title}</p>
      <dl>
        {rows.map((r) => (
          <div key={r.key} className="chart-tooltip-row">
            <dt>
              {r.swatch && <span className={`swatch ${r.swatch}`} aria-hidden="true" />}
              {r.label}
            </dt>
            <dd>{r.value}</dd>
          </div>
        ))}
      </dl>
    </div>
  );
}

/** The part of Recharts' tooltip content props the custom tooltips read. */
export interface TipProps {
  active?: boolean;
  payload?: ReadonlyArray<{ payload?: unknown }>;
}
