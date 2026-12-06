import { fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { WeeklyVolumeChart } from './WeeklyVolumeChart';

const WEEKS = [
  { weekStart: '2026-06-22', distanceKm: 32.5, durationSec: 11_400, tss: 260 },
  { weekStart: '2026-06-29', distanceKm: 0, durationSec: 0, tss: 0 },
  { weekStart: '2026-07-06', distanceKm: 41.2, durationSec: 14_700, tss: 330 },
];

describe('WeeklyVolumeChart', () => {
  it('renders one bar per week as a described image', () => {
    const { container } = render(<WeeklyVolumeChart weeks={WEEKS} />);
    const chart = screen.getByRole('img', { name: /Weekly distance for the 3 weeks/ });
    expect(chart).toHaveAccessibleName(/This week: 41\.2 km, 4h05/);
    expect(chart).toHaveAttribute('tabindex', '0');
    expect(container.querySelector('.bar.distance .recharts-bar-rectangle')).not.toBeNull();
  });

  it('labels weeks by month-day on the axis', () => {
    const { container } = render(<WeeklyVolumeChart weeks={WEEKS} />);
    const ticks = [
      ...container.querySelectorAll(
        '.recharts-xAxis-tick-labels .recharts-cartesian-axis-tick-value',
      ),
    ].map((t) => t.textContent);
    expect(ticks).toContain('Jun 22');
    expect(ticks.join(' ')).not.toMatch(/2026-/);
  });

  it('toggles between distance and time', () => {
    const { container } = render(<WeeklyVolumeChart weeks={WEEKS} />);
    const group = screen.getByRole('group', { name: 'Volume measure' });
    expect(within(group).getByRole('button', { name: 'Distance' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    expect(container.querySelector('.bar.distance')).not.toBeNull();

    fireEvent.click(within(group).getByRole('button', { name: 'Time' }));
    expect(within(group).getByRole('button', { name: 'Time' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    expect(screen.getByRole('img', { name: /Weekly time/ })).toBeInTheDocument();
    expect(container.querySelector('.bar.time')).not.toBeNull();
    // Time ticks read as hours, not raw seconds.
    const yTicks = [
      ...container.querySelectorAll(
        '.recharts-yAxis-tick-labels .recharts-cartesian-axis-tick-value',
      ),
    ].map((t) => t.textContent ?? '');
    expect(yTicks.some((t) => /h$/.test(t))).toBe(true);
    expect(yTicks.some((t) => /^\d{4,}$/.test(t))).toBe(false);
  });

  it('keeps a visually hidden table with distance, time and load per week', () => {
    render(<WeeklyVolumeChart weeks={WEEKS} />);
    const table = screen.getByRole('table', { name: 'Weekly volume' });
    expect(table).toHaveClass('sr-only');
    const row = within(table).getByRole('row', { name: /2026-07-06/ });
    expect(row).toHaveTextContent('41.2 km');
    expect(row).toHaveTextContent('4h05');
    expect(row).toHaveTextContent('330');
  });

  it('shows an empty state without weeks', () => {
    render(<WeeklyVolumeChart weeks={[]} />);
    expect(screen.getByText(/No weekly volume yet/)).toBeInTheDocument();
  });
});
