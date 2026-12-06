import { computeHrZones, hrZoneBreakdown } from '@stride/core/science';
import { render, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { prefersReducedMotion } from './chart-test-utils';
import { ZoneChart } from './ZoneChart';

const ZONES = computeHrZones(170, 190);
const breakdown = (secs: Record<string, number>) => hrZoneBreakdown({ hrZoneSeconds: secs }, ZONES);

const POLARIZED = breakdown({ '1': 600, '2': 2700, '3': 200, '4': 300, '5': 200 });
const GREY = breakdown({ '1': 300, '2': 1500, '3': 1200, '4': 600, '5': 400 });

afterEach(() => vi.restoreAllMocks());

describe('ZoneChart', () => {
  it('draws one bar per HR zone, coloured by zone token', () => {
    prefersReducedMotion();
    const { container } = render(<ZoneChart breakdown={POLARIZED} />);
    const chart = screen.getByRole('img', { name: /Time in heart-rate zones/ });
    expect(chart).toHaveAccessibleName(/Z2 Aerobic 67\.5%/);
    expect(chart).toHaveAttribute('tabindex', '0');
    const fills = [...container.querySelectorAll('[fill^="var(--chart-zone-"]')].map((p) =>
      p.getAttribute('fill'),
    );
    expect(fills).toEqual(expect.arrayContaining(['var(--chart-zone-1)', 'var(--chart-zone-2)']));
  });

  it('labels the zone axis with zone names', () => {
    const { container } = render(<ZoneChart breakdown={POLARIZED} />);
    const ticks = [
      ...container.querySelectorAll(
        '.recharts-yAxis-tick-labels .recharts-cartesian-axis-tick-value',
      ),
    ].map((t) => t.textContent);
    expect(ticks).toEqual(expect.arrayContaining(['Z1 Recovery', 'Z5 VO2max']));
  });

  it('shows the 80/20 split with a marker at the core target', () => {
    const { container } = render(<ZoneChart breakdown={POLARIZED} />);
    expect(screen.getByText('Meets the 80/20 target')).toBeInTheDocument();
    expect(container.querySelector('.split-easy')).toHaveStyle({ width: '82.5%' });
    expect(container.querySelector('.split-marker')).toHaveStyle({ left: '80%' });
  });

  it('flags a session below the easy target', () => {
    render(<ZoneChart breakdown={GREY} />);
    expect(screen.getByText('Below the 80% easy target')).toBeInTheDocument();
    expect(screen.getByRole('img', { name: /Easy 45%, hard 55%/ })).toBeInTheDocument();
  });

  it('keeps a visually hidden table of zones', () => {
    render(<ZoneChart breakdown={POLARIZED} />);
    const table = screen.getByRole('table', { name: 'Time in heart-rate zones' });
    expect(table).toHaveClass('sr-only');
    const row = within(table).getByRole('row', { name: /Z2 Aerobic/ });
    expect(row).toHaveTextContent('145–153 bpm');
    expect(row).toHaveTextContent('45 min');
    expect(row).toHaveTextContent('67.5%');
  });

  it('explains when there are no HR zones', () => {
    render(<ZoneChart breakdown={null} />);
    expect(screen.getByText(/No heart-rate zones for this activity/)).toBeInTheDocument();
  });
});
