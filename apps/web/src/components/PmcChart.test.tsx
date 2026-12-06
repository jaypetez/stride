import { FORM_BANDS } from '@stride/core/science';
import { fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { prefersReducedMotion } from './chart-test-utils';
import { PmcChart } from './PmcChart';

const PMC = [
  { date: '2026-07-07', ctl: 50, atl: 45, tsb: 8 },
  { date: '2026-07-08', ctl: 55, atl: 48, tsb: 7 },
  { date: '2026-07-09', ctl: 56, atl: 50, tsb: 5 },
];

/** `days` daily points ending 2026-07-09. */
function series(days: number) {
  const end = Date.UTC(2026, 6, 9);
  return Array.from({ length: days }, (_, i) => {
    const date = new Date(end - (days - 1 - i) * 86_400_000).toISOString().slice(0, 10);
    return { date, ctl: 40 + i * 0.1, atl: 45, tsb: -5 };
  });
}

const renderChart = (pmc = PMC) => render(<PmcChart pmc={pmc} formBands={FORM_BANDS} />);

afterEach(() => vi.restoreAllMocks());

describe('PmcChart', () => {
  it('renders the chart as an image named by its title', () => {
    renderChart();
    expect(screen.getByRole('img', { name: /Performance management chart/ })).toBeInTheDocument();
  });

  it('describes the chart in text, including the latest values and form band', () => {
    renderChart();
    const desc = document.getElementById('pmc-desc');
    expect(desc).toHaveTextContent('from 2026-07-07 to 2026-07-09');
    expect(desc).toHaveTextContent('Latest: CTL 56, ATL 50, TSB 5 (fresh)');
    expect(screen.getByRole('img', { name: /Performance management chart/ })).toHaveAttribute(
      'aria-labelledby',
      'pmc-title pmc-desc',
    );
  });

  it('draws CTL as an area, ATL as a dashed line and TSB on its own form panel', () => {
    const { container } = renderChart();
    const main = screen.getByRole('img', { name: /Performance management chart/ });
    const form = screen.getByRole('img', { name: /Form \(TSB\)/ });
    expect(main.querySelector('.recharts-area-area')).not.toBeNull();
    expect(main.querySelector('.recharts-area-curve')).not.toBeNull();
    expect(form.querySelector('.tsb .recharts-line-curve')).not.toBeNull();
    // Three series in all: one area curve and two line curves.
    expect(container.querySelectorAll('.recharts-area-curve, .recharts-line-curve')).toHaveLength(
      3,
    );
  });

  it('respects reduced motion: no draw-in animation, ATL keeps its dash pattern', () => {
    prefersReducedMotion();
    renderChart();
    const main = screen.getByRole('img', { name: /Performance management chart/ });
    const atl = main.querySelector('.atl .recharts-line-curve');
    expect(atl?.getAttribute('stroke-dasharray')).toBe('8 5');
    // CTL (area) is solid, so ATL differs by pattern as well as colour.
    expect(
      main.querySelector('.ctl .recharts-area-curve')?.getAttribute('stroke-dasharray'),
    ).toBeNull();
  });

  it('shades the core form bands behind the form line', () => {
    renderChart();
    const form = screen.getByRole('img', { name: /Form \(TSB\)/ });
    const keys = [...form.querySelectorAll('.recharts-reference-area')].map((g) =>
      ['fresh', 'neutral', 'optimal', 'overreaching'].find((k) => g.classList.contains(k)),
    );
    expect(keys).toEqual(expect.arrayContaining(['fresh', 'neutral', 'optimal']));
  });

  it('labels the date axis in month-day form, not raw ISO dates', () => {
    renderChart();
    const form = screen.getByRole('img', { name: /Form \(TSB\)/ });
    const ticks = [
      ...form.querySelectorAll('.recharts-xAxis-tick-labels .recharts-cartesian-axis-tick-value'),
    ]
      .map((t) => t.textContent)
      .join(' ');
    expect(ticks).toMatch(/Jul \d/);
    expect(ticks).not.toMatch(/2026-07/);
  });

  it('is keyboard focusable once (the main panel drives the synced tooltip)', () => {
    renderChart();
    const main = screen.getByRole('img', { name: /Performance management chart/ });
    const form = screen.getByRole('img', { name: /Form \(TSB\)/ });
    expect(main).toHaveAttribute('tabindex', '0');
    expect(form).not.toHaveAttribute('tabindex');
  });

  it('switches range with aria-pressed buttons and trims the data table', () => {
    renderChart(series(400));
    const group = screen.getByRole('group', { name: 'Chart range' });
    const table = screen.getByRole('table', { name: /Fitness, fatigue and form by week/ });
    // Default: 3 months (91 days) -> 13 weekly rows.
    expect(within(group).getByRole('button', { name: '3 months' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    expect(within(table).getAllByRole('row')).toHaveLength(1 + 13);

    fireEvent.click(within(group).getByRole('button', { name: '1 year' }));
    expect(within(group).getByRole('button', { name: '1 year' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    expect(within(table).getAllByRole('row')).toHaveLength(1 + 53);

    fireEvent.click(within(group).getByRole('button', { name: '6 weeks' }));
    expect(within(table).getAllByRole('row')).toHaveLength(1 + 6);
    expect(document.getElementById('pmc-desc')).toHaveTextContent('from 2026-05-29 to 2026-07-09');
  });

  it('has a visually hidden data table as a text alternative', () => {
    renderChart();
    const table = screen.getByRole('table', { name: /Fitness, fatigue and form by week/ });
    expect(table).toHaveClass('sr-only');
    expect(within(table).getByRole('rowheader', { name: '2026-07-09' })).toBeInTheDocument();
  });

  it('renders a fallback message when there is not enough data', () => {
    render(<PmcChart pmc={[]} formBands={FORM_BANDS} />);
    expect(screen.getByText(/Not enough data/)).toBeInTheDocument();
  });
});
