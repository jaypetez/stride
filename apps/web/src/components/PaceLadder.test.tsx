import { pacesView } from '@stride/core/coach';
import type { PacesView } from '@stride/schemas';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { PaceLadder, PacesCard } from './PaceLadder';

const { mockApi } = vi.hoisted(() => ({ mockApi: { paces: vi.fn() } }));
vi.mock('../api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../api')>()),
  api: mockApi,
}));

const NOW = '2026-07-09T00:00:00Z';
const PARKRUN = {
  activityId: '987654',
  date: '2026-06-13',
  distance: 5000,
  movingTime: 1230,
  vdot: 48.4,
  isRace: true,
  source: 'strava',
};

/** A view built by the real core function, as GET /paces returns it. */
function view(opts: { units?: 'metric' | 'imperial'; asOf?: string } = {}): PacesView {
  return pacesView({ asOf: opts.asOf ?? NOW, races: [PARKRUN] }, opts.units ?? 'metric');
}

describe('PaceLadder (PLAN-044)', () => {
  it('renders the ladder as a table: five rows with letter, name, pace and per 400 m', () => {
    const v = view();
    render(<PaceLadder view={v} />);
    const table = screen.getByRole('table', { name: /Daniels training paces at VDOT 48\.4/ });
    expect(within(table).getByRole('columnheader', { name: 'Pace /km' })).toBeInTheDocument();
    expect(within(table).getByRole('columnheader', { name: 'Per 400 m' })).toBeInTheDocument();
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(5);
    const lanes = v.ladder?.lanes ?? [];
    rows.forEach((row, i) => {
      const lane = lanes[i];
      if (!lane) throw new Error('missing lane');
      const header = within(row).getByRole('rowheader');
      expect(header).toHaveTextContent(`${lane.zone}${lane.name}`);
      expect(row).toHaveTextContent(lane.label);
      expect(row).toHaveTextContent(lane.per400Label);
    });
    // E is drawn as a range; the other paces are one value.
    expect(lanes[0]?.label).toMatch(/–/);
    expect(rows[0]).toHaveTextContent(/\d:\d\d–\d:\d\d/);
  });

  it('draws each lane in a decorative cell with its letter and its zone colour', () => {
    const { container } = render(<PaceLadder view={view()} />);
    const cells = container.querySelectorAll('tbody td.lane-cell');
    expect(cells).toHaveLength(5);
    cells.forEach((cell, i) => {
      expect(cell).toHaveAttribute('aria-hidden', 'true');
      const mark = cell.querySelector('.lane-mark') as HTMLElement;
      expect(mark.style.getPropertyValue('--zone')).toBe(`var(--chart-zone-${i + 1})`);
      expect(cell.querySelector('.lane-letter')).toHaveTextContent('EMTIR'[i] as string);
    });
    // E spans a range; M..R are single points.
    expect(cells[0]?.querySelector('.lane-mark.point')).toBeNull();
    expect(cells[1]?.querySelector('.lane-mark.point')).not.toBeNull();
  });

  it('shows the provenance plate and links "why this pace?" to the methods page anchors', () => {
    render(<PaceLadder view={view()} />);
    expect(screen.getByText('VDOT 48.4')).toBeInTheDocument();
    expect(screen.getByText('from 5k race')).toBeInTheDocument();
    expect(screen.getByText('26 days ago')).toBeInTheDocument();
    expect(screen.queryByText(/Stale|Expired/)).toBeNull();
    expect(screen.getByRole('link', { name: 'Why this pace?' }).getAttribute('href')).toMatch(
      /docs\/science\/daniels\.md#paces$/,
    );
    expect(
      screen.getByRole('link', { name: 'Where does my VDOT come from?' }).getAttribute('href'),
    ).toMatch(/docs\/science\/daniels\.md#vdot$/);
  });

  it('keeps "View on Strava" for a Strava-sourced race', () => {
    render(<PaceLadder view={view()} />);
    expect(screen.getByRole('link', { name: 'View on Strava' })).toHaveAttribute(
      'href',
      'https://www.strava.com/activities/987654',
    );
  });

  it('badges a stale or expired VDOT and offers the time-trial entry point', () => {
    const { unmount } = render(<PaceLadder view={view({ asOf: '2026-09-01T00:00:00Z' })} />);
    expect(screen.getByText('Stale')).toBeInTheDocument();
    expect(screen.getByText(/stride time-trial add/)).toBeInTheDocument();
    unmount();
    render(<PaceLadder view={view({ asOf: '2026-12-01T00:00:00Z' })} />);
    expect(screen.getByText('Expired')).toBeInTheDocument();
  });

  it('miles: per-mile header', () => {
    render(<PaceLadder view={view({ units: 'imperial' })} />);
    expect(screen.getByRole('columnheader', { name: 'Pace /mi' })).toBeInTheDocument();
  });

  it('without a VDOT: the reason and the time-trial hint, no table', () => {
    render(<PaceLadder view={pacesView({ asOf: NOW }, 'metric')} />);
    expect(screen.getByText(/No current VDOT yet/)).toBeInTheDocument();
    expect(screen.getByText(/stride time-trial add/)).toBeInTheDocument();
    expect(screen.queryByRole('table')).toBeNull();
  });
});

describe('PacesCard', () => {
  beforeEach(() => mockApi.paces.mockReset());

  it('fetches GET /paces and renders the ladder in a "Paces" card', async () => {
    mockApi.paces.mockResolvedValue(view());
    render(
      <QueryClientProvider client={new QueryClient()}>
        <PacesCard demo />
      </QueryClientProvider>,
    );
    expect(await screen.findByRole('table', { name: /training paces/ })).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 2, name: 'Paces' })).toBeInTheDocument();
    expect(mockApi.paces).toHaveBeenCalledWith(true);
  });
});
