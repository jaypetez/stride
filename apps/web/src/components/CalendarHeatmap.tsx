import type { CalendarDay, CalendarHeatmap as Heatmap, Streaks } from '@stride/core/science';
import { type CSSProperties, type KeyboardEvent, useEffect, useRef, useState } from 'react';
import { formatDuration } from '../format';
import './CalendarHeatmap.css';

// Date keys are calendar days, so format them in UTC (no host-zone shift).
const parseKey = (key: string) => new Date(`${key.slice(0, 10)}T00:00:00Z`);
const longDate = new Intl.DateTimeFormat('en-US', {
  weekday: 'short',
  month: 'short',
  day: 'numeric',
  year: 'numeric',
  timeZone: 'UTC',
});
const monthName = new Intl.DateTimeFormat('en-US', { month: 'short', timeZone: 'UTC' });
const formatLongDate = (key: string) => longDate.format(parseKey(key));
const formatMonth = (yyyyMm: string) => monthName.format(parseKey(`${yyyyMm}-01`));

/** Monday-first rows; only Mon/Wed/Fri get a visible label (GitHub style), all get an accessible one. */
const WEEKDAYS = [
  { short: 'Mon', long: 'Monday', show: true },
  { short: 'Tue', long: 'Tuesday', show: false },
  { short: 'Wed', long: 'Wednesday', show: true },
  { short: 'Thu', long: 'Thursday', show: false },
  { short: 'Fri', long: 'Friday', show: true },
  { short: 'Sat', long: 'Saturday', show: false },
  { short: 'Sun', long: 'Sunday', show: false },
] as const;

const LEVELS = [0, 1, 2, 3, 4] as const;

const plural = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;

/** What a day cell says to a screen reader and in its tooltip. */
export function describeDay(d: CalendarDay): string {
  if (d.level === 0) return `${formatLongDate(d.date)}: rest day`;
  const parts = [
    d.distanceKm > 0 ? `${d.distanceKm.toFixed(1)} km` : null,
    d.durationSec > 0 ? formatDuration(d.durationSec) : null,
    `load ${Math.round(d.tss)}`,
  ].filter(Boolean);
  return `${formatLongDate(d.date)}: ${parts.join(', ')} (level ${d.level} of 4)`;
}

/** One-paragraph summary of the whole grid for screen readers. */
export function heatmapSummary(h: Heatmap, s: Streaks): string {
  if (!h.start || !h.end) return 'No training calendar yet.';
  return (
    `Training calendar, ${plural(h.weeks.length, 'week')} from ${formatLongDate(h.start)} ` +
    `to ${formatLongDate(h.end)}: ${plural(h.activeDays, 'active day')}, ` +
    `${h.totalDistanceKm.toFixed(1)} km, total load ${h.totalTss}. ` +
    `Current streak ${plural(s.currentDays, 'day')} (longest ${plural(s.longestDays, 'day')}); ` +
    `${plural(s.currentWeeks, 'active week')} in a row (longest ${plural(s.longestWeeks, 'week')}). ` +
    'Use the arrow keys to move between days.'
  );
}

interface Pos {
  week: number;
  day: number;
}

/** The day under the tooltip and its viewport anchor (bottom-centre of the cell). */
interface Tip extends Pos {
  x: number;
  y: number;
}

/**
 * GitHub-style training calendar (RACE-020): Monday-first rows, one column per
 * week, coloured by core's quartile load levels (`GET /calendar`). A data table
 * with one tab stop: arrow keys move by day/week, Home/End jump within the row,
 * and the focused (or hovered) day shows its tooltip. Every number comes from
 * core; this only paints and formats.
 */
export function CalendarHeatmap({ heatmap, streaks }: { heatmap: Heatmap; streaks: Streaks }) {
  const { weeks } = heatmap;
  const lastWeek = weeks.length - 1;
  // The tab stop starts on the last real day (today).
  const todayDay = Math.max(0, (weeks[lastWeek]?.days ?? []).filter((d) => !d.future).length - 1);
  const [focus, setFocus] = useState<Pos>({ week: lastWeek, day: todayDay });
  const [tip, setTip] = useState<Tip | null>(null);
  // On narrow screens the grid scrolls sideways: start at the newest weeks.
  const scroller = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = scroller.current;
    if (el) el.scrollLeft = el.scrollWidth;
  }, []);

  if (weeks.length === 0) return <p className="muted">No training calendar yet.</p>;

  const dayAt = (p: Pos) => weeks[p.week]?.days[p.day];
  const usable = (p: Pos) => {
    const d = dayAt(p);
    return d !== undefined && !d.future;
  };
  const cellId = (p: Pos) => `cal-${weeks[p.week]?.days[p.day]?.date}`;

  /** Show the tooltip for the cell `el` (fixed-positioned, so the scroll box never clips it). */
  const showTip = (p: Pos, el: HTMLElement) => {
    const r = el.getBoundingClientRect();
    setTip({ ...p, x: r.left + r.width / 2, y: r.bottom });
  };

  const moveTo = (p: Pos, el: HTMLElement) => {
    if (!usable(p)) return;
    setFocus(p);
    // Focusing the target fires its onFocus, which shows its tooltip.
    el.closest('table')
      ?.querySelector<HTMLElement>(`#${cellId(p)}`)
      ?.focus();
  };

  const onKeyDown = (e: KeyboardEvent<HTMLElement>, p: Pos) => {
    const lastUsable = usable({ week: lastWeek, day: p.day }) ? lastWeek : lastWeek - 1;
    const next: Record<string, Pos> = {
      ArrowRight: { week: p.week + 1, day: p.day },
      ArrowLeft: { week: p.week - 1, day: p.day },
      ArrowDown: { week: p.week, day: p.day + 1 },
      ArrowUp: { week: p.week, day: p.day - 1 },
      Home: { week: 0, day: p.day },
      End: { week: lastUsable, day: p.day },
    };
    const target = next[e.key];
    if (!target) {
      if (e.key === 'Escape') setTip(null);
      return;
    }
    e.preventDefault();
    moveTo(target, e.currentTarget);
  };

  const tipDay = tip ? dayAt(tip) : undefined;
  // The column count sizes the month row to match the table's columns.
  const style = { '--cal-weeks': weeks.length } as CSSProperties;

  return (
    <div className="calendar" style={style}>
      <p className="sr-only">{heatmapSummary(heatmap, streaks)}</p>
      <div className="calendar-scroll" ref={scroller}>
        <div className="calendar-months" aria-hidden="true">
          {heatmap.months.map((m) => (
            <span key={m.month} style={{ gridColumn: m.weekIndex + 2 }}>
              {formatMonth(m.month)}
            </span>
          ))}
        </div>
        <table
          aria-label={`Training calendar, ${plural(weeks.length, 'week')}`}
          className="calendar-grid"
          onMouseLeave={() => setTip(null)}
        >
          <tbody>
            {WEEKDAYS.map((wd, day) => (
              <tr key={wd.short}>
                <th scope="row" className="calendar-weekday">
                  <span aria-hidden="true">{wd.show ? wd.short : ''}</span>
                  <span className="sr-only">{wd.long}</span>
                </th>
                {weeks.map((w, week) => {
                  const d = w.days[day] as CalendarDay;
                  if (d.future) {
                    return <td key={d.date} className="calendar-cell future" aria-hidden="true" />;
                  }
                  const pos = { week, day };
                  const focused = focus.week === week && focus.day === day;
                  return (
                    <td
                      key={d.date}
                      id={cellId(pos)}
                      tabIndex={focused ? 0 : -1}
                      aria-label={describeDay(d)}
                      className="calendar-cell"
                      data-date={d.date}
                      data-level={d.level}
                      onFocus={(e) => {
                        setFocus(pos);
                        showTip(pos, e.currentTarget);
                      }}
                      onBlur={() => setTip(null)}
                      onMouseEnter={(e) => showTip(pos, e.currentTarget)}
                      onKeyDown={(e) => onKeyDown(e, pos)}
                    >
                      <span className={`calendar-swatch level-${d.level}`} />
                    </td>
                  );
                })}
              </tr>
            ))}
          </tbody>
        </table>
        {tip && tipDay && (
          // Visual only: the cell's accessible name already says the same thing.
          <div
            aria-hidden="true"
            className={`chart-tooltip calendar-tooltip${tip.week > weeks.length * 0.6 ? ' flip' : ''}`}
            style={{ left: tip.x, top: tip.y }}
          >
            {describeDay(tipDay)}
          </div>
        )}
      </div>
      <div className="calendar-legend">
        <span className="muted">Less</span>
        {LEVELS.map((l) => (
          <span key={l} className={`calendar-swatch level-${l}`} aria-hidden="true" />
        ))}
        <span className="muted">More</span>
        {heatmap.thresholds.length === 3 && (
          <span className="muted calendar-edges">
            Load quartiles: up to {heatmap.thresholds.map((t) => Math.round(t)).join(' · ')}, then
            above
          </span>
        )}
      </div>
    </div>
  );
}
