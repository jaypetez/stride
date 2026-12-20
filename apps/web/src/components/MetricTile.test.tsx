import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { MetricTile, type MetricTileData, MetricTileGrid } from './MetricTile';

const TILE: MetricTileData = {
  id: 'form',
  name: 'Form',
  tone: 'accent2',
  valueText: '\u22128.0',
  unitText: null,
  statusWord: 'Building',
  changeText: '3.0 since last week',
  changeDirection: 'down',
  emptyText: null,
  label: 'Form, minus 8.0, Building, down 3.0 since last week',
  sparkline: [
    { date: '2026-07-07', value: -5 },
    { date: '2026-07-08', value: null },
    { date: '2026-07-09', value: -8 },
  ],
};

describe('MetricTile (NAV-011)', () => {
  it('is one link to the metric page with the engine label as its only name', () => {
    render(<MetricTile tile={TILE} />);
    const link = screen.getByRole('link', { name: TILE.label });
    expect(link).toHaveAttribute('href', '#progress/metric/form');
    expect(link).toHaveAttribute('data-testid', 'progress.tile.form');
    expect(link).toHaveClass('tone-accent2');
    // No aria-label (axe label-in-name): the engine label is the link's only
    // accessible text and the visible parts are hidden from assistive tech.
    expect(link).not.toHaveAttribute('aria-label');
    const [label, ...parts] = Array.from(link.children);
    expect(label).toHaveClass('sr-only');
    expect(label).toHaveTextContent(TILE.label);
    for (const el of parts) expect(el).toHaveAttribute('aria-hidden', 'true');
  });

  it('lays out the engine text: value, status word, change with its arrow, sparkline', () => {
    render(<MetricTile tile={TILE} />);
    const link = screen.getByRole('link');
    expect(link).toHaveTextContent('\u22128.0');
    expect(link).toHaveTextContent('Building');
    expect(link).toHaveTextContent('↓ 3.0 since last week');
    const path = link.querySelector('svg.metric-spark path');
    expect(path?.getAttribute('d')?.match(/[ML]/g)).toHaveLength(2); // null points are skipped
  });

  it('shows the unit after the value and no arrow when flat', () => {
    render(
      <MetricTile
        tile={{
          ...TILE,
          id: 'restingHr',
          valueText: '52',
          unitText: 'bpm',
          changeText: 'No change since last week',
          changeDirection: 'flat',
        }}
      />,
    );
    const link = screen.getByRole('link');
    expect(link.querySelector('.metric-unit')).toHaveTextContent('bpm');
    expect(link.querySelector('.metric-change')?.textContent).toBe('No change since last week');
  });

  it('an empty tile shows the reason in place of value, status, change and sparkline', () => {
    render(
      <MetricTile
        tile={{
          ...TILE,
          id: 'hrv',
          name: 'HRV',
          valueText: null,
          statusWord: null,
          changeText: null,
          changeDirection: null,
          emptyText: 'Needs HRV from 3 nights',
          label: 'HRV, no data yet. Needs HRV from 3 nights',
          sparkline: [],
        }}
      />,
    );
    const link = screen.getByRole('link', { name: 'HRV, no data yet. Needs HRV from 3 nights' });
    expect(link).toHaveTextContent('Needs HRV from 3 nights');
    expect(link.querySelector('.metric-value')).toBeNull();
    expect(link.querySelector('svg')).toBeNull();
  });

  it('a grid is a list of tiles in order', () => {
    render(
      <MetricTileGrid
        tiles={[TILE, { ...TILE, id: 'fitness', name: 'Fitness', label: 'Fitness' }]}
      />,
    );
    expect(screen.getAllByRole('listitem')).toHaveLength(2);
    expect(screen.getAllByRole('link').map((l) => l.getAttribute('href'))).toEqual([
      '#progress/metric/form',
      '#progress/metric/fitness',
    ]);
  });
});
