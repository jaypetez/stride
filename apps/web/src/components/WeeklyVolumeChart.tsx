import type { WeeklyVolume } from '@stride/core/science';
import { useState } from 'react';
import { Bar, BarChart, CartesianGrid, Tooltip, XAxis, YAxis } from 'recharts';
import { formatDuration } from '../format';
import {
  AXIS_LINE,
  AXIS_TICK,
  ChartBox,
  formatMonthDay,
  GRID,
  Segmented,
  type TipProps,
  TooltipCard,
} from './chart-kit';

type Metric = 'distance' | 'time';

const METRICS: ReadonlyArray<{ value: Metric; label: string }> = [
  { value: 'distance', label: 'Distance' },
  { value: 'time', label: 'Time' },
];

const km = (v: number) => `${v.toFixed(1)} km`;
/** Axis ticks for time: whole hours read best (`3h`), minutes below one hour. */
const hoursTick = (sec: number) =>
  sec >= 3600 ? `${Number((sec / 3600).toFixed(1))}h` : `${Math.round(sec / 60)}m`;

function VolumeTooltip({ active, payload }: TipProps) {
  const w = payload?.[0]?.payload as WeeklyVolume | undefined;
  if (!active || !w) return null;
  return (
    <TooltipCard
      title={`Week of ${formatMonthDay(w.weekStart)}`}
      rows={[
        { key: 'distance', label: 'Distance', value: km(w.distanceKm) },
        { key: 'time', label: 'Time', value: formatDuration(w.durationSec) },
        { key: 'tss', label: 'Load', value: `${w.tss} TSS` },
      ]}
    />
  );
}

/**
 * Weekly volume bars (RACE-003). The per-week totals come from core's
 * `weeklyVolume` via `GET /pmc`; the chart only toggles which one it draws.
 */
export function WeeklyVolumeChart({ weeks }: { weeks: WeeklyVolume[] }) {
  const [metric, setMetric] = useState<Metric>('distance');
  if (weeks.length === 0) {
    return <p className="muted">No weekly volume yet — sync some activities.</p>;
  }
  const dataKey = metric === 'distance' ? 'distanceKm' : 'durationSec';
  const latest = weeks[weeks.length - 1] as WeeklyVolume;
  const label =
    `Weekly ${metric} for the ${weeks.length} weeks from ${weeks[0]?.weekStart} ` +
    `to ${latest.weekStart}. This week: ${km(latest.distanceKm)}, ${formatDuration(latest.durationSec)}.`;

  return (
    <div className="chart-wrap volume-chart">
      <div className="chart-head">
        <Segmented label="Volume measure" options={METRICS} value={metric} onChange={setMetric} />
      </div>
      <ChartBox height={200}>
        <BarChart
          data={weeks}
          margin={{ top: 8, right: 8, bottom: 0, left: 0 }}
          accessibilityLayer
          role="img"
          aria-label={label}
          className="chart"
        >
          <CartesianGrid {...GRID} />
          <XAxis
            dataKey="weekStart"
            tickFormatter={formatMonthDay}
            tick={AXIS_TICK}
            axisLine={AXIS_LINE}
            tickLine={false}
            minTickGap={16}
          />
          <YAxis
            width={52}
            tick={AXIS_TICK}
            axisLine={false}
            tickLine={false}
            tickFormatter={metric === 'distance' ? (v: number) => `${v} km` : hoursTick}
            allowDecimals={false}
          />
          <Tooltip
            content={VolumeTooltip}
            cursor={{ fill: 'var(--chart-grid)', fillOpacity: 0.5, stroke: 'none' }}
            isAnimationActive={false}
          />
          <Bar
            dataKey={dataKey}
            name={metric === 'distance' ? 'Distance (km)' : 'Time'}
            className={`bar ${metric}`}
            fill={metric === 'distance' ? 'var(--chart-series-1)' : 'var(--chart-series-2)'}
            radius={[4, 4, 0, 0]}
            maxBarSize={36}
            isAnimationActive="auto"
          />
        </BarChart>
      </ChartBox>
      <table className="sr-only">
        <caption>Weekly volume</caption>
        <thead>
          <tr>
            <th scope="col">Week of</th>
            <th scope="col">Distance</th>
            <th scope="col">Time</th>
            <th scope="col">Load (TSS)</th>
          </tr>
        </thead>
        <tbody>
          {weeks.map((w) => (
            <tr key={w.weekStart}>
              <th scope="row">{w.weekStart}</th>
              <td>{km(w.distanceKm)}</td>
              <td>{formatDuration(w.durationSec)}</td>
              <td>{w.tss}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
