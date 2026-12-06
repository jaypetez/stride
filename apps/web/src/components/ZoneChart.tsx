import type { HrZoneBreakdown, HrZoneShare } from '@stride/core/science';
import { Bar, BarChart, CartesianGrid, Cell, Tooltip, XAxis, YAxis } from 'recharts';
import { formatDuration } from '../format';
import { AXIS_LINE, AXIS_TICK, ChartBox, GRID, type TipProps, TooltipCard } from './chart-kit';

const zoneLabel = (z: HrZoneShare) => `Z${z.zone} ${z.name}`;
const bpm = (z: HrZoneShare) =>
  z.minBpm > 0 ? `${z.minBpm}–${z.maxBpm} bpm` : `< ${z.maxBpm} bpm`;

function ZoneTooltip({ active, payload }: TipProps) {
  const z = payload?.[0]?.payload as HrZoneShare | undefined;
  if (!active || !z) return null;
  return (
    <TooltipCard
      title={zoneLabel(z)}
      rows={[
        { key: 'pct', label: 'Share', value: `${z.pct}%` },
        { key: 'time', label: 'Time', value: formatDuration(z.seconds) },
        { key: 'bpm', label: 'Heart rate', value: bpm(z) },
      ]}
    />
  );
}

/**
 * Time in HR zones for the analysed activity, plus its easy/hard split against
 * the 80/20 target (RACE-003). Every number comes from core's `hrZoneBreakdown`
 * via `GET /analyze/:id`.
 */
export function ZoneChart({ breakdown }: { breakdown: HrZoneBreakdown | null }) {
  if (!breakdown) {
    return (
      <p className="muted">
        No heart-rate zones for this activity — it needs a heart-rate stream and a threshold HR.
      </p>
    );
  }
  const { zones, easyPct, hardPct, targetEasyPct, meetsTarget } = breakdown;
  const label =
    `Time in heart-rate zones: ` +
    zones.map((z) => `${zoneLabel(z)} ${z.pct}%`).join(', ') +
    `. Easy ${easyPct}%, hard ${hardPct}% against an ${targetEasyPct}/${100 - targetEasyPct} target.`;

  return (
    <div className="chart-wrap zone-chart">
      <ChartBox height={190}>
        <BarChart
          data={zones}
          layout="vertical"
          margin={{ top: 4, right: 16, bottom: 0, left: 0 }}
          accessibilityLayer
          role="img"
          aria-label={label}
          className="chart"
        >
          <CartesianGrid {...GRID} vertical horizontal={false} />
          <XAxis
            type="number"
            domain={[0, 100]}
            ticks={[0, 25, 50, 75, 100]}
            tickFormatter={(v: number) => `${v}%`}
            tick={AXIS_TICK}
            axisLine={AXIS_LINE}
            tickLine={false}
          />
          <YAxis
            type="category"
            dataKey="zone"
            tickFormatter={(zone: number) => {
              const z = zones.find((x) => x.zone === zone);
              return z ? zoneLabel(z) : `Z${zone}`;
            }}
            width={112}
            tick={AXIS_TICK}
            axisLine={false}
            tickLine={false}
          />
          <Tooltip
            content={ZoneTooltip}
            cursor={{ fill: 'var(--chart-grid)', fillOpacity: 0.5, stroke: 'none' }}
            isAnimationActive={false}
          />
          <Bar
            dataKey="pct"
            name="Share of time"
            className="bar zone"
            radius={[0, 4, 4, 0]}
            maxBarSize={22}
            isAnimationActive="auto"
          >
            {zones.map((z) => (
              <Cell key={z.zone} fill={`var(--chart-zone-${z.zone})`} />
            ))}
          </Bar>
        </BarChart>
      </ChartBox>
      <div className="split">
        <div className="split-head">
          <span>
            Easy <strong>{easyPct}%</strong> · Hard <strong>{hardPct}%</strong>
          </span>
          <span className={meetsTarget ? 'split-ok' : 'split-warn'}>
            {meetsTarget
              ? `Meets the ${targetEasyPct}/${100 - targetEasyPct} target`
              : `Below the ${targetEasyPct}% easy target`}
          </span>
        </div>
        <div className="split-bar" aria-hidden="true">
          <span className="split-easy" style={{ width: `${easyPct}%` }} />
          <span className="split-hard" style={{ width: `${hardPct}%` }} />
          <span
            className="split-marker"
            style={{ left: `${targetEasyPct}%` }}
            title={`${targetEasyPct}% easy target`}
          />
        </div>
        <p className="split-legend muted" aria-hidden="true">
          Easy = Z1–Z2 · marker = {targetEasyPct}% target
        </p>
      </div>
      <table className="sr-only">
        <caption>Time in heart-rate zones</caption>
        <thead>
          <tr>
            <th scope="col">Zone</th>
            <th scope="col">Heart rate</th>
            <th scope="col">Time</th>
            <th scope="col">Share</th>
          </tr>
        </thead>
        <tbody>
          {zones.map((z) => (
            <tr key={z.zone}>
              <th scope="row">{zoneLabel(z)}</th>
              <td>{bpm(z)}</td>
              <td>{formatDuration(z.seconds)}</td>
              <td>{z.pct}%</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
