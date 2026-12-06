import { calendarHeatmap, streaks } from '@stride/core/science';
import type { DailyLoad } from '@stride/schemas';
import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { CalendarHeatmap, describeDay, heatmapSummary } from './CalendarHeatmap';

const day = (date: string, tss: number): DailyLoad => ({
  date,
  tss,
  durationSec: tss * 60,
  distanceM: tss * 100,
  method: 'rtss',
  activityIds: [],
});

// Thursday 2026-07-09 is "today": 3 weeks, the last one ends with 3 future days.
const LOADS = [
  day('2026-06-22', 10),
  day('2026-06-24', 20),
  day('2026-07-06', 30),
  day('2026-07-07', 40),
  day('2026-07-08', 50),
];
const AS_OF = '2026-07-09';
const HEATMAP = calendarHeatmap(LOADS, { weeks: 3, throughDate: AS_OF });
const STREAKS = streaks(LOADS, AS_OF);

function setup() {
  render(<CalendarHeatmap heatmap={HEATMAP} streaks={STREAKS} />);
  return screen.getByRole('table', { name: 'Training calendar, 3 weeks' });
}

const focused = () => document.activeElement as HTMLElement;

describe('CalendarHeatmap', () => {
  it('renders 7 weekday rows of day cells, future days hidden', () => {
    const grid = setup();
    const rows = within(grid).getAllByRole('row');
    expect(rows).toHaveLength(7);
    expect(within(rows[0] as HTMLElement).getByRole('rowheader')).toHaveTextContent('Monday');
    // 21 days minus Fri-Sun of the current week.
    expect(within(grid).getAllByRole('cell')).toHaveLength(18);
  });

  it('colours each day by the core level and names it for screen readers', () => {
    const grid = setup();
    const busiest = within(grid).getByRole('cell', { name: /Wed, Jul 8, 2026/ });
    expect(busiest).toHaveAttribute('data-level', '4');
    expect(busiest.querySelector('.calendar-swatch')).toHaveClass('level-4');
    expect(busiest).toHaveAccessibleName(/5\.0 km, 50 min, load 50 \(level 4 of 4\)/);
    const rest = within(grid).getByRole('cell', { name: /Tue, Jun 23, 2026/ });
    expect(rest).toHaveAccessibleName('Tue, Jun 23, 2026: rest day');
    expect(rest).toHaveAttribute('data-level', '0');
  });

  it('has an sr-only summary with totals and streaks', () => {
    setup();
    expect(screen.getByText(/^Training calendar, 3 weeks from Mon, Jun 22, 2026/)).toHaveClass(
      'sr-only',
    );
    expect(heatmapSummary(HEATMAP, STREAKS)).toMatch(
      /5 active days, 15\.0 km, total load 150\. Current streak 3 days \(longest 3 days\); 1 active week in a row \(longest 1 week\)/,
    );
  });

  it('labels months above the column holding the 1st', () => {
    const { container } = render(<CalendarHeatmap heatmap={HEATMAP} streaks={STREAKS} />);
    const months = container.querySelector('.calendar-months');
    expect(months).toHaveAttribute('aria-hidden', 'true');
    expect(months?.textContent).toBe('Jul');
  });

  it('has a single tab stop on today and moves with the arrow keys', () => {
    const grid = setup();
    const tabbable = within(grid)
      .getAllByRole('cell')
      .filter((c) => c.tabIndex === 0);
    expect(tabbable).toHaveLength(1);
    expect(tabbable[0]).toHaveAttribute('data-date', AS_OF);

    act(() => tabbable[0]?.focus());
    fireEvent.keyDown(focused(), { key: 'ArrowLeft' });
    expect(focused()).toHaveAttribute('data-date', '2026-07-02');
    fireEvent.keyDown(focused(), { key: 'ArrowUp' });
    expect(focused()).toHaveAttribute('data-date', '2026-07-01');
    fireEvent.keyDown(focused(), { key: 'Home' });
    expect(focused()).toHaveAttribute('data-date', '2026-06-24');
    fireEvent.keyDown(focused(), { key: 'End' });
    expect(focused()).toHaveAttribute('data-date', '2026-07-08');
    fireEvent.keyDown(focused(), { key: 'ArrowDown' });
    expect(focused()).toHaveAttribute('data-date', AS_OF);
    // The edge of the grid and future days are walls.
    fireEvent.keyDown(focused(), { key: 'ArrowRight' });
    expect(focused()).toHaveAttribute('data-date', AS_OF);
    fireEvent.keyDown(focused(), { key: 'ArrowDown' });
    expect(focused()).toHaveAttribute('data-date', AS_OF);
    // The roving tab stop follows focus.
    expect(focused().tabIndex).toBe(0);
  });

  it('End on a row whose last day is in the future stops at the previous week', () => {
    const grid = setup();
    const sat = within(grid).getByRole('cell', { name: /Sat, Jun 27, 2026/ });
    act(() => sat.focus());
    fireEvent.keyDown(sat, { key: 'End' });
    expect(focused()).toHaveAttribute('data-date', '2026-07-04');
  });

  it('shows a tooltip for the focused or hovered day and hides it on Escape and leave', () => {
    const grid = setup();
    const cell = within(grid).getByRole('cell', { name: /Mon, Jul 6, 2026/ });
    fireEvent.mouseEnter(cell);
    const tip = document.querySelector('.calendar-tooltip');
    expect(tip).toHaveTextContent('Mon, Jul 6, 2026: 3.0 km, 30 min, load 30 (level 2 of 4)');
    expect(tip).toHaveAttribute('aria-hidden', 'true');
    fireEvent.mouseLeave(grid);
    expect(document.querySelector('.calendar-tooltip')).toBeNull();

    act(() => cell.focus());
    expect(document.querySelector('.calendar-tooltip')).not.toBeNull();
    fireEvent.keyDown(cell, { key: 'Escape' });
    expect(document.querySelector('.calendar-tooltip')).toBeNull();
    fireEvent.keyDown(cell, { key: 'a' });
    fireEvent.blur(cell);
    expect(document.querySelector('.calendar-tooltip')).toBeNull();
  });

  it('shows the legend with the core quartile edges', () => {
    setup();
    expect(screen.getByText(/Load quartiles: up to 20 · 30 · 40, then above/)).toBeInTheDocument();
    expect(screen.getByText('Less')).toBeInTheDocument();
  });

  it('describes a no-load activity day without distance or time', () => {
    expect(
      describeDay({
        date: '2026-07-01',
        tss: 0,
        distanceKm: 0,
        durationSec: 0,
        level: 1,
        future: false,
      }),
    ).toBe('Wed, Jul 1, 2026: load 0 (level 1 of 4)');
  });

  it('renders an empty message without data', () => {
    const empty = calendarHeatmap([]);
    render(<CalendarHeatmap heatmap={empty} streaks={streaks([], AS_OF)} />);
    expect(screen.getByText('No training calendar yet.')).toBeInTheDocument();
    expect(heatmapSummary(empty, streaks([], AS_OF))).toBe('No training calendar yet.');
  });
});
