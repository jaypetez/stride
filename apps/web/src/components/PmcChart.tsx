import type { FormBand } from '@stride/core/science';
import type { PmcPoint } from '@stride/schemas';
import { useState } from 'react';
import {
  Area,
  CartesianGrid,
  ComposedChart,
  Line,
  ReferenceArea,
  ReferenceLine,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { formatFixed } from '../format';
import {
  AXIS_LINE,
  AXIS_TICK,
  ChartBox,
  formatLongDate,
  formatMonthDay,
  GRID,
  Segmented,
  type TipProps,
  TooltipCard,
} from './chart-kit';

interface Props {
  pmc: PmcPoint[];
  /** Form (TSB) bands from core (`FORM_BANDS`), served by `GET /pmc`. */
  formBands: readonly FormBand[];
}

type RangeKey = '6w' | '3m' | '6m' | '1y';

const RANGES: ReadonlyArray<{ value: RangeKey; label: string; days: number }> = [
  { value: '6w', label: '6 weeks', days: 42 },
  { value: '3m', label: '3 months', days: 91 },
  { value: '6m', label: '6 months', days: 182 },
  { value: '1y', label: '1 year', days: 365 },
];

/**
 * Series differ by colour AND mark (area / dashed line / own panel), so the
 * chart still reads for colour-blind users and in greyscale (WCAG 1.4.1).
 */
const SERIES = [
  { key: 'ctl', label: 'CTL — fitness' },
  { key: 'atl', label: 'ATL — fatigue' },
  { key: 'tsb', label: 'TSB — form' },
] as const;
const ATL_DASH = '8 5';
const SYNC_ID = 'pmc';

const fmt = (v: number) => formatFixed(v);

/** One sample per week (plus the latest day) for the screen-reader data table. */
function weeklySamples(data: PmcPoint[]): PmcPoint[] {
  const out: PmcPoint[] = [];
  for (let i = data.length - 1; i >= 0; i -= 7) out.unshift(data[i] as PmcPoint);
  return out;
}

/** Which core band a TSB value sits in (the thresholds are core's, not ours). */
function bandOf(bands: readonly FormBand[], tsb: number): FormBand | undefined {
  return bands.find((b) => (b.min === null || tsb >= b.min) && (b.max === null || tsb < b.max));
}

/** Tooltip with all three values; Recharts clones it with `active`/`payload`. */
function PmcTooltip({ active, payload, bands }: TipProps & { bands: readonly FormBand[] }) {
  const p = payload?.[0]?.payload as PmcPoint | undefined;
  if (!active || !p) return null;
  const band = bandOf(bands, p.tsb);
  return (
    <TooltipCard
      title={formatLongDate(p.date)}
      rows={[
        { key: 'ctl', label: 'Fitness (CTL)', value: fmt(p.ctl), swatch: 'ctl' },
        { key: 'atl', label: 'Fatigue (ATL)', value: fmt(p.atl), swatch: 'atl' },
        {
          key: 'tsb',
          label: 'Form (TSB)',
          value: band ? `${fmt(p.tsb)} · ${band.label}` : fmt(p.tsb),
          swatch: 'tsb',
        },
      ]}
    />
  );
}

/**
 * Performance management chart (RACE-003): fitness (CTL) as a filled area and
 * fatigue (ATL) as a dashed line on one panel, form (TSB) on its own panel over
 * core's shaded form bands (one y-scale per panel, never a dual axis). Hover
 * or focus the chart and use the arrow keys for a tooltip with all three
 * values; the visually hidden weekly table is the text alternative.
 */
export function PmcChart({ pmc, formBands }: Props) {
  const [range, setRange] = useState<RangeKey>('3m');
  if (pmc.length < 2) {
    return (
      <p className="muted">Not enough data yet — sync some activities to see your fitness trend.</p>
    );
  }
  const days = RANGES.find((r) => r.value === range)?.days ?? 91;
  const data = pmc.slice(-days);
  const first = data[0] as PmcPoint;
  const last = data[data.length - 1] as PmcPoint;
  const lastBand = bandOf(formBands, last.tsb);

  // Form panel domain: the data plus some headroom, always showing 0 and the
  // band edges nearest to it so the bands give context.
  const tsbs = data.map((p) => p.tsb);
  const lo = Math.floor(Math.min(...tsbs, -20) / 10) * 10 - 5;
  const hi = Math.ceil(Math.max(...tsbs, 10) / 10) * 10 + 5;
  const bands = formBands
    .map((b) => ({ ...b, y1: Math.max(b.min ?? lo, lo), y2: Math.min(b.max ?? hi, hi) }))
    .filter((b) => b.y2 > b.y1);
  // Label the band edges (from core) and zero; skip edges crowding the zero line.
  const tsbTicks = [
    ...new Set([
      0,
      ...formBands
        .flatMap((b) => [b.min, b.max])
        .filter((v): v is number => v !== null && v > lo && v < hi && Math.abs(v) >= 10),
    ]),
  ].sort((a, b) => a - b);

  const summary =
    `Daily fitness (CTL), fatigue (ATL) and form (TSB) from ${first.date} to ${last.date}. ` +
    `Latest: CTL ${fmt(last.ctl)}, ATL ${fmt(last.atl)}, TSB ${fmt(last.tsb)}` +
    (lastBand ? ` (${lastBand.label.toLowerCase()}).` : '.');
  const tip = <PmcTooltip bands={formBands} />;
  const xAxis = (show: boolean) => (
    <XAxis
      dataKey="date"
      tickFormatter={formatMonthDay}
      tick={show ? AXIS_TICK : false}
      axisLine={AXIS_LINE}
      tickLine={false}
      minTickGap={28}
      height={show ? 24 : 4}
    />
  );

  return (
    <div className="chart-wrap pmc-chart">
      <div className="chart-head">
        <Segmented label="Chart range" options={RANGES} value={range} onChange={setRange} />
      </div>
      <span id="pmc-title" hidden>
        Performance management chart
      </span>
      <span id="pmc-desc" hidden>
        {summary}
      </span>
      <ChartBox height={220}>
        <ComposedChart
          data={data}
          syncId={SYNC_ID}
          margin={{ top: 8, right: 8, bottom: 0, left: 0 }}
          accessibilityLayer
          role="img"
          aria-labelledby="pmc-title pmc-desc"
          className="chart pmc-main"
        >
          <CartesianGrid {...GRID} />
          {xAxis(false)}
          <YAxis
            width={36}
            tick={AXIS_TICK}
            axisLine={false}
            tickLine={false}
            allowDecimals={false}
          />
          <Tooltip
            content={tip}
            cursor={{ stroke: 'var(--chart-axis)', strokeDasharray: '3 3' }}
            isAnimationActive={false}
          />
          <Area
            type="monotone"
            dataKey="ctl"
            name="Fitness (CTL)"
            className="line ctl"
            stroke="var(--chart-fitness)"
            strokeWidth={2}
            fill="var(--chart-fitness)"
            fillOpacity={0.18}
            dot={false}
            activeDot={{ r: 4, stroke: 'var(--surface)', strokeWidth: 2 }}
            isAnimationActive="auto"
          />
          <Line
            type="monotone"
            dataKey="atl"
            name="Fatigue (ATL)"
            className="line atl"
            stroke="var(--chart-fatigue)"
            strokeWidth={2}
            strokeDasharray={ATL_DASH}
            dot={false}
            activeDot={{ r: 4, stroke: 'var(--surface)', strokeWidth: 2 }}
            isAnimationActive="auto"
          />
        </ComposedChart>
      </ChartBox>
      <ChartBox height={140}>
        <ComposedChart
          data={data}
          syncId={SYNC_ID}
          margin={{ top: 4, right: 8, bottom: 0, left: 0 }}
          // One tab stop: the main panel drives the keyboard tooltip (synced here).
          accessibilityLayer={false}
          role="img"
          aria-label={`Form (TSB) over shaded form bands. Latest TSB ${fmt(last.tsb)}.`}
          className="chart pmc-form"
        >
          {bands.map((b) => (
            <ReferenceArea
              key={b.key}
              y1={b.y1}
              y2={b.y2}
              className={`band ${b.key}`}
              fill={`var(--chart-band-${b.key})`}
              fillOpacity={b.key === 'neutral' ? 0.06 : 0.12}
              stroke="none"
              ifOverflow="hidden"
            />
          ))}
          {xAxis(true)}
          <YAxis
            width={36}
            domain={[lo, hi]}
            ticks={tsbTicks}
            interval={0}
            tick={AXIS_TICK}
            axisLine={false}
            tickLine={false}
            allowDecimals={false}
          />
          <ReferenceLine y={0} stroke="var(--chart-axis)" strokeOpacity={0.6} />
          {/* Cursor only: the synced tooltip shows once, on the main panel. */}
          <Tooltip
            content={() => null}
            cursor={{ stroke: 'var(--chart-axis)' }}
            isAnimationActive={false}
          />
          <Line
            type="monotone"
            dataKey="tsb"
            name="Form (TSB)"
            className="line tsb"
            stroke="var(--chart-form)"
            strokeWidth={2}
            dot={false}
            activeDot={{ r: 4, stroke: 'var(--surface)', strokeWidth: 2 }}
            isAnimationActive="auto"
          />
        </ComposedChart>
      </ChartBox>
      <div className="legend" aria-hidden="true">
        {SERIES.map((s) => (
          <span key={s.key} className={`key ${s.key}`}>
            <svg width="22" height="10" className="key-swatch" aria-hidden="true">
              {s.key === 'ctl' && <rect x="0" y="2" width="22" height="8" className="fill" />}
              <line
                x1="0"
                y1="3"
                x2="22"
                y2="3"
                strokeDasharray={s.key === 'atl' ? ATL_DASH : undefined}
              />
            </svg>
            {s.label}
          </span>
        ))}
        {formBands
          .filter((b) => b.key !== 'neutral')
          .map((b) => (
            <span key={b.key} className={`key band ${b.key}`}>
              <span className="band-swatch" />
              {b.label}
            </span>
          ))}
      </div>
      <table className="sr-only">
        <caption>Fitness, fatigue and form by week</caption>
        <thead>
          <tr>
            <th scope="col">Date</th>
            <th scope="col">Fitness (CTL)</th>
            <th scope="col">Fatigue (ATL)</th>
            <th scope="col">Form (TSB)</th>
          </tr>
        </thead>
        <tbody>
          {weeklySamples(data).map((p) => (
            <tr key={p.date}>
              <th scope="row">{p.date}</th>
              <td>{fmt(p.ctl)}</td>
              <td>{fmt(p.atl)}</td>
              <td>{fmt(p.tsb)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
