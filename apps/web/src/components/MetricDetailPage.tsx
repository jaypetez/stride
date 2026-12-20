import { useQuery } from '@tanstack/react-query';
import { type ReactNode, useId, useState } from 'react';
import { api, errorStatus, type MetricRangeOption } from '../api';
import { hrefFor } from '../routes';
import { formatMonthDay } from './chart-kit';
import { ErrorText } from './ErrorText';
import { MetricTileGrid } from './MetricTile';
import { Skeleton } from './Skeleton';

export const METRIC_RANGES: { value: MetricRangeOption; label: string; spoken: string }[] = [
  { value: '4w', label: '4w', spoken: '4 weeks' },
  { value: '3m', label: '3m', spoken: '3 months' },
  { value: '1y', label: '1y', spoken: '1 year' },
  { value: 'all', label: 'All', spoken: 'All time' },
];

/**
 * The detail page's range switch: a radio group (it filters the chart; the
 * page stays the same). Native radios, so arrow keys move the choice; the
 * selection shows by fill and weight as well as the checked state.
 */
function RangeSwitch({
  value,
  onChange,
}: {
  value: MetricRangeOption;
  onChange: (r: MetricRangeOption) => void;
}) {
  const name = useId();
  return (
    <fieldset className="segmented">
      <legend className="sr-only">Range</legend>
      {METRIC_RANGES.map((r) => {
        const on = r.value === value;
        return (
          <label key={r.value} className={on ? 'active' : ''}>
            <input
              type="radio"
              name={name}
              value={r.value}
              checked={on}
              onChange={() => onChange(r.value)}
              data-testid={`metric.range.${r.value}`}
            />
            <span aria-hidden="true">{r.label}</span>
            <span className="sr-only">{r.spoken}</span>
          </label>
        );
      })}
    </fieldset>
  );
}

const CW = 600;
const CH = 220;
const PAD = { l: 44, r: 12, t: 12, b: 26 };

/** The range's series as a line, with the engine's summary as its text alternative and a table toggle. */
function SeriesChart({
  series,
  summary,
  name,
}: {
  series: { date: string; value: number | null }[];
  summary: string;
  name: string;
}) {
  const [table, setTable] = useState(false);
  const id = useId();
  const known = series
    .map((p, i) => ({ i, date: p.date, v: p.value }))
    .filter((p): p is { i: number; date: string; v: number } => p.v !== null);
  if (known.length === 0) return <p className="muted metric-chart-empty">{summary}</p>;
  const lo = Math.min(...known.map((p) => p.v));
  const hi = Math.max(...known.map((p) => p.v));
  const span = hi - lo || 1;
  const n = Math.max(series.length - 1, 1);
  const x = (i: number) => PAD.l + (i / n) * (CW - PAD.l - PAD.r);
  const y = (v: number) => CH - PAD.b - ((v - lo) / span) * (CH - PAD.t - PAD.b);
  const path = known
    .map((p, k) => `${k === 0 ? 'M' : 'L'}${x(p.i).toFixed(1)},${y(p.v).toFixed(1)}`)
    .join(' ');
  const first = series[0];
  const last = series[series.length - 1];
  return (
    <figure className="metric-chart">
      <svg viewBox={`0 0 ${CW} ${CH}`} role="img" aria-labelledby={`${id}-t ${id}-d`}>
        <title id={`${id}-t`}>{name} chart</title>
        <desc id={`${id}-d`}>{summary}</desc>
        <line className="axis" x1={PAD.l} x2={CW - PAD.r} y1={CH - PAD.b} y2={CH - PAD.b} />
        <text className="tick" x={PAD.l - 6} y={y(hi) + 4} textAnchor="end">
          {hi}
        </text>
        <text className="tick" x={PAD.l - 6} y={y(lo) + 4} textAnchor="end">
          {lo}
        </text>
        {first && (
          <text className="tick" x={PAD.l} y={CH - 6}>
            {formatMonthDay(first.date)}
          </text>
        )}
        {last && (
          <text className="tick" x={CW - PAD.r} y={CH - 6} textAnchor="end">
            {formatMonthDay(last.date)}
          </text>
        )}
        <path className="series" d={path} />
        {known.length === 1 && (
          <circle className="series-dot" cx={x(known[0]?.i ?? 0)} cy={y(known[0]?.v ?? 0)} r={4} />
        )}
      </svg>
      <figcaption className="muted">{summary}</figcaption>
      <button
        type="button"
        className="btn-link"
        aria-expanded={table}
        aria-controls={`${id}-table`}
        onClick={() => setTable((t) => !t)}
      >
        {table ? 'Hide table' : 'Show as table'}
      </button>
      {table && (
        <table id={`${id}-table`} className="table metric-table">
          <caption className="sr-only">{name}</caption>
          <thead>
            <tr>
              <th scope="col">Date</th>
              <th scope="col" className="num">
                {name}
              </th>
            </tr>
          </thead>
          <tbody>
            {known.map((p) => (
              <tr key={p.date}>
                <td className="num date">{p.date}</td>
                <td className="num">{p.v}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </figure>
  );
}

/**
 * NAV-011: one metric's page at `#progress/metric/<id>` (docs/design/progress.md
 * §3): headline, range switch and chart, "What it means", "How Stride works it
 * out", the existing cards that belong to the metric, and related tiles. Every
 * number and sentence comes from the engine through `GET /metrics/:id`.
 */
export function MetricDetailPage({
  id,
  demo,
  range,
  onRange,
  cards,
}: {
  id: string;
  demo: boolean;
  range: MetricRangeOption;
  onRange: (r: MetricRangeOption) => void;
  /** The existing cards for this metric (PMC, VDOT, calendar…), reused below the chart. */
  cards?: ReactNode;
}) {
  const { data, isLoading, error } = useQuery({
    queryKey: ['metric', id, range, demo],
    queryFn: () => api.metric(id, range, demo),
    placeholderData: (prev) => (prev?.id === id ? prev : undefined),
    // An unknown metric is a 404: say so at once rather than retrying.
    retry: (count, err) => errorStatus(err) !== 404 && count < 1,
  });
  const notFound = error && errorStatus(error) === 404;
  const h = data?.headline;
  return (
    <article className="metric-page" aria-busy={isLoading}>
      <a className="back-link" href={hrefFor('progress')}>
        ‹ Back to Progress
      </a>
      {isLoading && <Skeleton shape="chart" />}
      {notFound && <p className="muted">There is no metric called “{id}”.</p>}
      {error && !notFound && <ErrorText error={error} />}
      {h && data && (
        <>
          <header className={`metric-headline tone-${h.tone}`}>
            <h2 className="metric-title">{h.name}</h2>
            {h.emptyText ? (
              <p className="metric-empty">{h.emptyText}</p>
            ) : (
              <>
                <p className="metric-big">
                  {h.valueText}
                  {h.unitText && <span className="metric-unit"> {h.unitText}</span>}
                </p>
                {h.statusWord && <p className="metric-status">{h.statusWord}</p>}
                {h.changeText && (
                  <p className="metric-change">
                    {h.changeDirection === 'up' && <span aria-hidden="true">↑ </span>}
                    {h.changeDirection === 'down' && <span aria-hidden="true">↓ </span>}
                    {h.changeDirection && h.changeDirection !== 'flat' && (
                      <span className="sr-only">{h.changeDirection} </span>
                    )}
                    {h.changeText}
                  </p>
                )}
              </>
            )}
          </header>
          <RangeSwitch value={range} onChange={onRange} />
          <SeriesChart series={data.series} summary={data.chartSummary} name={h.name} />
          <section className="metric-section" aria-labelledby={`${id}-means`}>
            <h2 id={`${id}-means`}>What it means</h2>
            <p>{data.explanation ?? h.emptyText}</p>
          </section>
          <section className="metric-section" aria-labelledby={`${id}-method`}>
            <h2 id={`${id}-method`}>How Stride works it out</h2>
            {data.methodsUrl ? (
              <p>
                <a href={data.methodsUrl} target="_blank" rel="noreferrer">
                  Read the method
                </a>
              </p>
            ) : (
              <p className="muted">The Methods page has no section for this metric yet.</p>
            )}
          </section>
        </>
      )}
      {cards && <div className="grid metric-cards">{cards}</div>}
      {data && data.related.length > 0 && (
        <section className="metric-section" aria-labelledby={`${id}-related`}>
          <h2 id={`${id}-related`}>Related</h2>
          <MetricTileGrid tiles={data.related} />
        </section>
      )}
    </article>
  );
}
