import {
  PROFILE_SET_NOTE,
  raceLengthText,
  type VdotEvidence,
  type VdotHistory,
} from '@stride/core/science';
import type { Units } from '@stride/schemas';
import {
  Area,
  CartesianGrid,
  ComposedChart,
  Line,
  ReferenceLine,
  Scatter,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { formatRaceTime } from '../format';
import {
  AXIS_LINE,
  AXIS_TICK,
  ChartBox,
  formatLongDate,
  formatMonthDay,
  type TipProps,
  TooltipCard,
} from './chart-kit';

/**
 * Lanes and splits: solid horizontal rules like track lanes (one per VDOT
 * tick from core) and short tick rules on the date axis, like split marks.
 */
const LANES = { stroke: 'var(--chart-grid)', vertical: false };
const GOAL_DASH = '6 4';
const DAY_MS = 86_400_000;

/** Date key -> UTC-midnight epoch ms (layout only: the x position). */
const toMs = (key: string) => Date.parse(`${key.slice(0, 10)}T00:00:00Z`);
const toKey = (ms: number) => new Date(ms).toISOString().slice(0, 10);

interface Row {
  t: number;
  date: string;
  /** Step VDOT (held until the next step). */
  vdot?: number;
  /** Goal-distance time at `vdot`, from core. */
  goalTimeSec?: number | null;
  /** Band [low, high] VDOT and the times behind it, from core. */
  band?: [number, number];
  medianVdot?: number;
  lowSec?: number;
  highSec?: number;
  medianSec?: number;
}

interface Dot {
  t: number;
  vdot: number;
  date: string;
  evidence: VdotEvidence;
}

const KIND_LABEL: Record<VdotEvidence['kind'], string> = {
  start: 'Carried in',
  race: 'Race',
  time_trial: 'Time trial',
  checkpoint: 'Checkpoint',
  break: 'Training break',
};

/** A profile VDOT dated inside the window: set that day, not carried in. */
const setInProfile = (e: VdotEvidence) => e.kind === 'start' && e.note === PROFILE_SET_NOTE;

/** One readable phrase per evidence item (core's numbers, formatted), a race's length in `units`. */
export function describeEvidence(e: VdotEvidence, units: Units): string {
  if (setInProfile(e)) return 'Set in the profile';
  if (e.kind === 'start') return `Carried in from the ${e.ref.replace('_', ' ')}`;
  if (e.kind === 'break') return `${e.gapDays}-day break (× ${e.factor})`;
  if (e.kind === 'checkpoint') return `Checkpoint: ${e.note}`;
  const effort =
    e.distanceM && e.timeSec
      ? ` ${raceLengthText(e.distanceM, units)} in ${formatRaceTime(e.timeSec)}`
      : '';
  return `${KIND_LABEL[e.kind]}${effort}, VDOT ${e.vdot ?? '—'}${e.used ? '' : ' (not used)'}`;
}

function VdotTooltip({
  active,
  payload,
  goalLabel,
  units,
}: TipProps & { goalLabel: string; units: Units }) {
  const p = payload?.[0]?.payload as (Row & Partial<Dot>) | undefined;
  if (!active || !p) return null;
  const rows: Array<{ key: string; label: string; value: string; swatch?: string }> = [];
  if (p.evidence) {
    rows.push({
      key: 'ev',
      label: setInProfile(p.evidence) ? 'Profile' : KIND_LABEL[p.evidence.kind],
      value: describeEvidence(p.evidence, units),
    });
  }
  if (p.vdot !== undefined && !p.evidence) {
    rows.push({ key: 'vdot', label: 'VDOT', value: p.vdot.toFixed(1), swatch: 'vdot' });
    if (p.goalTimeSec) {
      rows.push({
        key: 'time',
        label: `${goalLabel} equivalent`,
        value: formatRaceTime(p.goalTimeSec),
      });
    }
  }
  if (p.band && p.lowSec && p.highSec) {
    rows.push({
      key: 'band',
      label: '80% estimate',
      value: `${formatRaceTime(p.lowSec)}–${formatRaceTime(p.highSec)}`,
      swatch: 'band',
    });
  }
  if (rows.length === 0) return null;
  return <TooltipCard title={formatLongDate(p.date)} rows={rows} />;
}

/** Filled dot for evidence that set the value, hollow for evidence that did not, square for a break. */
function EvidenceDot(props: { cx?: number; cy?: number; payload?: Dot }) {
  const { cx, cy, payload } = props;
  if (cx === undefined || cy === undefined || !payload) return <g />;
  const e = payload.evidence;
  if (e.kind === 'break') {
    return (
      <rect
        x={cx - 4.5}
        y={cy - 4.5}
        width={9}
        height={9}
        rx={1.5}
        className="evidence break"
        fill="var(--surface)"
        stroke="var(--chart-series-3)"
        strokeWidth={2}
      />
    );
  }
  return (
    <circle
      cx={cx}
      cy={cy}
      r={5}
      className={`evidence ${e.kind}${e.used ? ' used' : ''}`}
      fill={e.used ? 'var(--chart-series-1)' : 'var(--surface)'}
      stroke={e.used ? 'var(--surface)' : 'var(--chart-series-1)'}
      strokeWidth={2}
    />
  );
}

/**
 * VDOT progression (PLAN-045): a step line that moves only on evidence (dots:
 * filled when the evidence set the value, hollow when it did not, square for
 * a training break), the 80% prediction band to race day, and a dashed lime
 * goal line. One y-scale: the right axis only relabels core's VDOT ticks with
 * the goal-distance finish time. Every number comes from core (`GET /vdot`);
 * the visually hidden tables are the text alternative.
 */
export function VdotChart({ history, units }: { history: VdotHistory; units: Units }) {
  const { steps, band, goal, axis } = history;
  if (steps.length === 0 || !axis) {
    return <p className="muted">{history.reason ?? 'No VDOT history yet.'}</p>;
  }
  const asOfMs = toMs(history.asOf);
  const rows: Row[] = steps.map((s) => ({
    t: toMs(s.date),
    date: s.date,
    vdot: s.vdot,
    goalTimeSec: s.goalTimeSec,
  }));
  const last = steps[steps.length - 1] as (typeof steps)[number];
  // Hold the last step to today; the band takes over from there.
  const today: Row = rows.find((r) => r.t === asOfMs) ?? {
    t: asOfMs,
    date: history.asOf,
    vdot: last.vdot,
    goalTimeSec: last.goalTimeSec,
  };
  if (!rows.includes(today)) rows.push(today);
  for (const p of band?.points ?? []) {
    const fields = {
      band: [p.lowVdot, p.highVdot] as [number, number],
      medianVdot: p.medianVdot,
      lowSec: p.lowSec,
      highSec: p.highSec,
      medianSec: p.medianSec,
    };
    const t = toMs(p.date);
    if (t === asOfMs) Object.assign(today, fields);
    else rows.push({ t, date: p.date, ...fields });
  }
  rows.sort((a, b) => a.t - b.t);

  const dots: Dot[] = steps.flatMap((s) =>
    s.evidence
      .filter((e) => e.kind !== 'start')
      .map((e) => ({
        t: toMs(s.date),
        date: s.date,
        vdot: e.vdot ?? s.vdot,
        evidence: e,
      })),
  );

  const fromMs = toMs(history.from);
  const endMs = band ? toMs(band.raceDate) : asOfMs;
  // Split marks: one tick per four weeks from the window start, plus today.
  const xTicks: number[] = [];
  for (let t = fromMs; t < endMs; t += 28 * DAY_MS) xTicks.push(t);
  if (!xTicks.includes(asOfMs)) xTicks.push(asOfMs);
  xTicks.sort((a, b) => a - b);

  const yTicks = axis.ticks.map((t) => t.vdot);
  const timeAt = new Map(axis.ticks.map((t) => [t.vdot, t.goalTimeSec]));
  const goalLabel = goal?.name ?? 'Goal';
  const prediction = history.prediction;
  const finalBand = band?.points[band.points.length - 1];

  const summary =
    `VDOT from ${history.from} to ${history.asOf}: ${steps.length} steps, changing only on evidence; now ${last.vdot.toFixed(1)}.` +
    (prediction
      ? ` Predicted ${goalLabel} ${formatRaceTime(prediction.medianSec)} (80% ${formatRaceTime(prediction.lowSec)}–${formatRaceTime(prediction.highSec)}).`
      : '') +
    (goal?.goalTimeSec && goal.vdot
      ? ` Goal ${formatRaceTime(goal.goalTimeSec)} needs VDOT ${goal.vdot.toFixed(1)}.`
      : '') +
    (band && finalBand
      ? ` Estimate band to race day ${band.raceDate} widens to ${formatRaceTime(finalBand.lowSec)}–${formatRaceTime(finalBand.highSec)}.`
      : '');

  return (
    <div className="chart-wrap vdot-chart">
      <span id="vdot-title" hidden>
        VDOT progression chart
      </span>
      <span id="vdot-desc" hidden>
        {summary}
      </span>
      <ChartBox height={260}>
        <ComposedChart
          data={rows}
          margin={{ top: 12, right: 8, bottom: 0, left: 0 }}
          accessibilityLayer
          role="img"
          aria-labelledby="vdot-title vdot-desc"
          className="chart vdot-main"
        >
          <CartesianGrid {...LANES} />
          <XAxis
            dataKey="t"
            type="number"
            scale="time"
            domain={[fromMs, endMs]}
            ticks={xTicks}
            tickFormatter={(t: number) => formatMonthDay(toKey(t))}
            tick={AXIS_TICK}
            axisLine={AXIS_LINE}
            tickLine={{ stroke: 'var(--chart-axis)' }}
            tickSize={6}
            minTickGap={24}
          />
          <YAxis
            yAxisId="vdot"
            width={36}
            domain={[axis.min, axis.max]}
            ticks={yTicks}
            interval={0}
            tick={AXIS_TICK}
            axisLine={false}
            tickLine={false}
            allowDecimals={false}
          />
          {goal && (
            <YAxis
              yAxisId="time"
              orientation="right"
              width={56}
              domain={[axis.min, axis.max]}
              ticks={yTicks}
              interval={0}
              tickFormatter={(v: number) => formatRaceTime(timeAt.get(v) ?? 0)}
              tick={AXIS_TICK}
              axisLine={false}
              tickLine={false}
            />
          )}
          <Tooltip
            content={<VdotTooltip goalLabel={goalLabel} units={units} />}
            cursor={{ stroke: 'var(--chart-axis)', strokeDasharray: '3 3' }}
            isAnimationActive={false}
          />
          {band && (
            <Area
              yAxisId="vdot"
              type="linear"
              dataKey="band"
              name="80% estimate band"
              className="band-area"
              stroke="var(--chart-series-1)"
              strokeOpacity={0.5}
              strokeWidth={1}
              fill="var(--chart-series-1)"
              fillOpacity={0.14}
              connectNulls
              dot={false}
              activeDot={false}
              isAnimationActive="auto"
            />
          )}
          <ReferenceLine
            yAxisId="vdot"
            x={asOfMs}
            stroke="var(--chart-axis)"
            strokeOpacity={0.6}
            className="today-rule"
          />
          {goal?.vdot && (
            <ReferenceLine
              yAxisId="vdot"
              y={goal.vdot}
              className="goal-line"
              stroke="var(--chart-series-2)"
              strokeWidth={2}
              strokeDasharray={GOAL_DASH}
              ifOverflow="extendDomain"
            />
          )}
          <Line
            yAxisId="vdot"
            type="stepAfter"
            dataKey="vdot"
            name="VDOT"
            className="line vdot"
            stroke="var(--chart-series-1)"
            strokeWidth={2}
            dot={false}
            activeDot={{ r: 4, stroke: 'var(--surface)', strokeWidth: 2 }}
            isAnimationActive="auto"
          />
          {goal && (
            // Invisible twin of the step line: Recharts only draws an axis that
            // a series is bound to. Same values, same domain: one y-scale.
            <Line
              yAxisId="time"
              type="stepAfter"
              dataKey="vdot"
              className="time-axis-anchor"
              stroke="none"
              dot={false}
              activeDot={false}
              tooltipType="none"
              legendType="none"
              isAnimationActive={false}
            />
          )}
          <Scatter
            yAxisId="vdot"
            data={dots}
            dataKey="vdot"
            name="Evidence"
            className="evidence-dots"
            shape={EvidenceDot}
            isAnimationActive={false}
          />
        </ComposedChart>
      </ChartBox>
      <div className="legend" aria-hidden="true">
        <span className="key vdot">
          <svg width="22" height="10" className="key-swatch" aria-hidden="true">
            <polyline points="0,8 11,8 11,2 22,2" fill="none" />
          </svg>
          VDOT (steps on evidence)
        </span>
        <span className="key evidence">
          <svg width="12" height="12" className="key-swatch" aria-hidden="true">
            <circle cx="6" cy="6" r="4" />
          </svg>
          Race / time trial (hollow: did not set VDOT)
        </span>
        {band && (
          <span className="key band">
            <span className="band-swatch" />
            80% estimate to race day
          </span>
        )}
        {goal?.vdot && (
          <span className="key goal">
            <svg width="22" height="10" className="key-swatch" aria-hidden="true">
              <line x1="0" y1="5" x2="22" y2="5" strokeDasharray={GOAL_DASH} />
            </svg>
            Goal {goal.goalTimeSec ? formatRaceTime(goal.goalTimeSec) : ''}
          </span>
        )}
      </div>
      <table className="sr-only">
        <caption>VDOT steps and the evidence behind each</caption>
        <thead>
          <tr>
            <th scope="col">Date</th>
            <th scope="col">VDOT</th>
            <th scope="col">{goalLabel} equivalent</th>
            <th scope="col">Evidence</th>
          </tr>
        </thead>
        <tbody>
          {steps.map((s) => (
            <tr key={s.date}>
              <th scope="row">{s.date}</th>
              <td>{s.vdot.toFixed(1)}</td>
              <td>{s.goalTimeSec ? formatRaceTime(s.goalTimeSec) : '—'}</td>
              <td>{s.evidence.map((e) => describeEvidence(e, units)).join('; ')}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {band && (
        <table className="sr-only">
          <caption>Estimated {goalLabel} time to race day (80% range)</caption>
          <thead>
            <tr>
              <th scope="col">Date</th>
              <th scope="col">Estimate</th>
              <th scope="col">80% range</th>
            </tr>
          </thead>
          <tbody>
            {band.points.map((p) => (
              <tr key={p.date}>
                <th scope="row">{p.date}</th>
                <td>{formatRaceTime(p.medianSec)}</td>
                <td>
                  {formatRaceTime(p.lowSec)}–{formatRaceTime(p.highSec)}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </div>
  );
}
