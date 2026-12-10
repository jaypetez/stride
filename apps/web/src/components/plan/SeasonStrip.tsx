import type { PlanView } from '@stride/core/coach';
import {
  Bar,
  CartesianGrid,
  ComposedChart,
  ReferenceArea,
  ReferenceLine,
  XAxis,
  YAxis,
} from 'recharts';
import { AXIS_LINE, AXIS_TICK, ChartBox } from '../chart-kit';

/** Lanes, not gridlines: one hairline per y tick, like track lanes. */
const LANES = { stroke: 'var(--border)', vertical: false };
/** Phase bands alternate between the two surfaces. */
const BAND_FILL = ['var(--surface)', 'var(--surface-raised)'] as const;

interface Row {
  week: number;
  planned: number;
  done: number;
  letters: string;
}

/** The week number over its quality letters (M/T/I/R), from core. */
function WeekTick(props: {
  x?: number | string;
  y?: number | string;
  payload?: { value: number };
  letters: Map<number, string>;
}) {
  const { x, y, payload, letters } = props;
  if (x === undefined || y === undefined || !payload) return <g />;
  const q = letters.get(payload.value) ?? '';
  return (
    <g transform={`translate(${x},${y})`} className="strip-tick">
      <text dy={12} textAnchor="middle" fill="var(--chart-axis)" fontSize={11}>
        {payload.value}
      </text>
      {q && (
        <text
          dy={26}
          textAnchor="middle"
          className="strip-letters"
          fill="var(--text)"
          fontSize={10}
          fontWeight={700}
        >
          {q}
        </text>
      )}
    </g>
  );
}

/**
 * The season strip (PLAN-043): one bar pair per week from core's
 * `seasonStrip` — planned km hollow (cyan outline), completed km solid (lime)
 * — over the Daniels phase bands, with the quality letters under each week,
 * the race-week line and the today line. A drawing named by core's computed
 * sentence; the week table below is the data layer. No animation: the strip
 * is static, so `prefers-reduced-motion` has nothing to skip.
 */
export function SeasonStrip({ view }: { view: PlanView }) {
  const { strip } = view;
  const rows: Row[] = strip.weeks.map((w) => ({
    week: w.weekNumber,
    planned: w.plannedKm,
    done: w.completedKm,
    letters: w.qualityLetters.join(''),
  }));
  const letters = new Map(rows.map((r) => [r.week, r.letters]));
  return (
    <div className="chart-wrap season-strip">
      <ChartBox height={246}>
        <ComposedChart
          data={rows}
          margin={{ top: 38, right: 8, bottom: 30, left: 0 }}
          accessibilityLayer
          role="img"
          aria-label={`Season strip. ${view.summary}`}
          className="chart season-chart"
          barCategoryGap="22%"
        >
          {strip.bands.map((b, i) => (
            <ReferenceArea
              key={`${b.phase}-${b.fromWeek}`}
              xAxisId="planned"
              x1={b.fromWeek}
              x2={b.toWeek}
              fill={BAND_FILL[i % 2]}
              fillOpacity={1}
              stroke="none"
              ifOverflow="visible"
              className={`phase-band phase-${b.phase}`}
              label={{
                value: `Phase ${b.phase}`,
                position: 'top',
                fill: 'var(--text-muted)',
                fontSize: 11,
                fontWeight: 600,
                offset: 18,
              }}
            />
          ))}
          <CartesianGrid {...LANES} />
          <XAxis
            xAxisId="planned"
            dataKey="week"
            type="category"
            interval={0}
            height={34}
            tick={(p: object) => <WeekTick {...p} letters={letters} />}
            axisLine={AXIS_LINE}
            tickLine={{ stroke: 'var(--chart-axis)' }}
            tickSize={4}
          />
          {/* Same categories, hidden: the done bar overlays the planned bar exactly. */}
          <XAxis xAxisId="done" dataKey="week" type="category" hide />
          <YAxis
            width={40}
            domain={[0, 'auto']}
            tick={AXIS_TICK}
            axisLine={false}
            tickLine={false}
            allowDecimals={false}
            tickFormatter={(v: number) => `${v}`}
            label={{
              value: 'km',
              position: 'insideTopLeft',
              offset: -18,
              fill: 'var(--chart-axis)',
              fontSize: 11,
            }}
          />
          <Bar
            xAxisId="planned"
            dataKey="planned"
            name="Planned km"
            className="bar planned"
            fill="transparent"
            stroke="var(--chart-series-1)"
            strokeWidth={1.5}
            maxBarSize={28}
            isAnimationActive={false}
          />
          <Bar
            xAxisId="done"
            dataKey="done"
            name="Completed km"
            className="bar done"
            fill="var(--chart-series-2)"
            maxBarSize={28}
            isAnimationActive={false}
          />
          {strip.todayWeek !== null && (
            <ReferenceLine
              xAxisId="planned"
              x={strip.todayWeek}
              className="today-rule"
              stroke="var(--accent-text)"
              strokeWidth={2}
              label={{
                value: 'Today',
                position: 'top',
                fill: 'var(--accent-text)',
                fontSize: 11,
                fontWeight: 700,
              }}
            />
          )}
          {strip.raceWeek !== null && (
            <ReferenceLine
              xAxisId="planned"
              x={strip.raceWeek}
              className="race-rule"
              stroke="var(--text)"
              strokeDasharray="4 3"
              label={{
                value: 'Race',
                position: 'top',
                fill: 'var(--text)',
                fontSize: 11,
                fontWeight: 700,
              }}
            />
          )}
        </ComposedChart>
      </ChartBox>
      <p className="strip-key" aria-hidden="true">
        <span className="key planned">Planned</span>
        <span className="key done">Completed</span>
        <span className="key letters">M T I R quality sessions</span>
      </p>
    </div>
  );
}
