import type { RhrTrend, WellnessDay } from '@stride/schemas';

interface Props {
  days: WellnessDay[];
  trend: RhrTrend;
}

const W = 320;
const H = 72;
const PAD_X = 6;
const PAD_Y = 8;

/**
 * A small resting-HR sparkline (RACE-023): one point per check-in over the
 * trend window, with the normal band (`bandLow..bandHigh`, computed in core)
 * shaded behind it and the baseline as a dashed line. Readings above the band
 * get a larger marker, so "elevated" never relies on colour alone. The SVG's
 * title/desc carry the text alternative.
 */
export function RhrSparkline({ days, trend }: Props) {
  if (days.length < 2) {
    return <p className="muted">Log a resting HR each morning to see your trend.</p>;
  }
  const first = days[0] as WellnessDay;
  const last = days[days.length - 1] as WellnessDay;
  const t0 = Date.parse(`${first.date}T00:00:00Z`);
  const span = Date.parse(`${last.date}T00:00:00Z`) - t0 || 1;
  const values = days.map((d) => d.restingHr);
  const band = trend.bandLow !== null && trend.bandHigh !== null;
  const lo = Math.min(...values, band ? (trend.bandLow as number) : Infinity) - 1;
  const hi = Math.max(...values, band ? (trend.bandHigh as number) : -Infinity) + 1;
  const range = hi - lo || 1;

  const x = (date: string) =>
    PAD_X + ((Date.parse(`${date}T00:00:00Z`) - t0) / span) * (W - 2 * PAD_X);
  const y = (v: number) => H - PAD_Y - ((v - lo) / range) * (H - 2 * PAD_Y);
  const path = days
    .map((d, i) => `${i === 0 ? 'M' : 'L'}${x(d.date).toFixed(1)},${y(d.restingHr).toFixed(1)}`)
    .join(' ');
  const above = (v: number) => band && v > (trend.bandHigh as number);

  const desc =
    `Resting heart rate from ${first.date} to ${last.date}: latest ${last.restingHr} bpm` +
    (trend.baseline !== null
      ? `, 30-day baseline ${trend.baseline} bpm, normal band ${trend.bandLow}–${trend.bandHigh} bpm.`
      : '; not enough readings for a baseline yet.');

  return (
    <svg
      viewBox={`0 0 ${W} ${H}`}
      className="chart rhr-spark"
      role="img"
      aria-labelledby="rhr-title rhr-desc"
    >
      <title id="rhr-title">Resting heart rate trend</title>
      <desc id="rhr-desc">{desc}</desc>
      {band && (
        <rect
          className="rhr-band"
          x={PAD_X}
          width={W - 2 * PAD_X}
          y={y(trend.bandHigh as number)}
          height={y(trend.bandLow as number) - y(trend.bandHigh as number)}
        />
      )}
      {trend.baseline !== null && (
        <line
          className="rhr-baseline"
          x1={PAD_X}
          x2={W - PAD_X}
          y1={y(trend.baseline)}
          y2={y(trend.baseline)}
          strokeDasharray="4 3"
        />
      )}
      <path d={path} className="line rhr" fill="none" />
      {days.map((d) => (
        <circle
          key={d.date}
          className={above(d.restingHr) ? 'rhr-dot elevated' : 'rhr-dot'}
          cx={x(d.date)}
          cy={y(d.restingHr)}
          r={above(d.restingHr) ? 3.5 : 1.8}
        />
      ))}
    </svg>
  );
}
