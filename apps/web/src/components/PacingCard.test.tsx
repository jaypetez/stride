import { pacingPlan, raceDayReadiness } from '@stride/core/science';
import { RaceGoal, type TrainingPlan } from '@stride/schemas';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { PacingCard } from './PacingCard';

const { mockApi } = vi.hoisted(() => ({ mockApi: { pacePlan: vi.fn() } }));
vi.mock('../api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../api')>()),
  api: mockApi,
}));

const HILLY = [
  { distanceM: 0, elevationM: 10 },
  { distanceM: 2000, elevationM: 10 },
  { distanceM: 3000, elevationM: 40 },
  { distanceM: 5000, elevationM: 40 },
  { distanceM: 6000, elevationM: 10 },
  { distanceM: 10_000, elevationM: 10 },
];

const goal = RaceGoal.parse({
  distance: '10k',
  name: '10k',
  date: '2026-07-20',
  goalTimeSec: 2520,
});

/** A one-week taper plan ending on race day. */
const plan: TrainingPlan = {
  id: 'p',
  createdAt: '2026-07-09T00:00:00Z',
  goal,
  startDate: '2026-07-14',
  weeks: [
    {
      weekNumber: 1,
      phase: 'taper',
      focus: 'taper',
      days: [30, 30, 30, 20, 20, 10, 0].map((t, i) => ({
        day: i + 1,
        sessions: [{ type: 'easy', title: 'e', description: '', rationale: '', targetTss: t }],
      })),
    },
  ],
};

/** A view built by the real core functions, as POST /pace-plan returns it. */
function view(over: { strategy?: 'even' | 'negative'; tempC?: number; dewPointC?: number } = {}) {
  return {
    goal,
    distanceM: 10_000,
    target: { sec: 2520, source: 'goal' as const },
    course: { source: 'demo' as const, points: HILLY.length },
    pacing: pacingPlan({ distanceM: 10_000, targetSec: 2520, profile: HILLY, ...over }),
    readiness: raceDayReadiness(plan, [
      { date: '2026-07-12', ctl: 60, atl: 60, tsb: 0 },
      { date: '2026-07-13', ctl: 60, atl: 60, tsb: 0 },
    ]),
  };
}

function renderCard() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <PacingCard demo />
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  vi.clearAllMocks();
});

describe('PacingCard', () => {
  it('shows km splits with grades, the target and the race-day TSB verdict', async () => {
    mockApi.pacePlan.mockResolvedValue(view());
    renderCard();
    const table = await screen.findByRole('table');
    const rows = within(table).getAllByRole('row');
    expect(rows).toHaveLength(11);
    expect(within(rows[3]).getByText('+3%')).toBeInTheDocument();
    expect(within(rows[3]).getByText('4:55/km')).toBeInTheDocument();
    expect(within(rows[6]).getByText('-3%')).toBeInTheDocument();
    expect(within(rows[10]).getByText('42:00')).toBeInTheDocument();
    expect(screen.getByText('Demo rolling course · climb 30 m, descent 30 m')).toBeInTheDocument();
    expect(screen.getByText('goal time')).toBeInTheDocument();
    expect(screen.getByText('in taper window')).toBeInTheDocument();
    expect(screen.getByText(/inside the \+5 to \+25 taper window/)).toBeInTheDocument();
    expect(mockApi.pacePlan).toHaveBeenCalledWith({ demo: true, strategy: 'even' });
  });

  it('switches strategy and units', async () => {
    mockApi.pacePlan.mockResolvedValue(view());
    renderCard();
    await screen.findByRole('table');
    mockApi.pacePlan.mockResolvedValue(view({ strategy: 'negative' }));
    fireEvent.click(screen.getByRole('button', { name: 'Negative' }));
    await waitFor(() =>
      expect(mockApi.pacePlan).toHaveBeenLastCalledWith({ demo: true, strategy: 'negative' }),
    );
    expect(screen.getByRole('button', { name: 'Negative' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    fireEvent.click(screen.getByRole('button', { name: 'Per mile' }));
    const rows = within(await screen.findByRole('table')).getAllByRole('row');
    expect(rows).toHaveLength(8);
    expect(within(rows[7]).getByText(/^7 \(344 m\)$/)).toBeInTheDocument();
    expect(screen.getAllByText(/\/mi$/).length).toBeGreaterThan(0);
  });

  it('opens the printable wristband with cumulative times', async () => {
    mockApi.pacePlan.mockResolvedValue(view());
    const print = vi.fn();
    vi.stubGlobal('print', print);
    renderCard();
    await screen.findByRole('table');
    fireEvent.click(screen.getByRole('button', { name: 'Wristband' }));
    const band = screen.getByRole('list', { name: 'Wristband: cumulative time per km' });
    const marks = within(band).getAllByRole('listitem');
    expect(marks).toHaveLength(10);
    expect(within(marks[9]).getByText('42:00')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Print wristband' }));
    expect(print).toHaveBeenCalled();
    vi.unstubAllGlobals();
  });

  it('heat: shows the adjustment, and too hot shows no splits', async () => {
    mockApi.pacePlan.mockResolvedValue(view({ tempC: 30, dewPointC: 20 }));
    const { unmount } = renderCard();
    expect(await screen.findByText('42:00 +5.1% heat')).toBeInTheDocument();
    unmount();
    mockApi.pacePlan.mockResolvedValue(view({ tempC: 40, dewPointC: 30 }));
    renderCard();
    expect(await screen.findByRole('alert')).toHaveTextContent(/Too hot to race hard/);
    expect(screen.queryByRole('table')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Wristband' })).toBeNull();
  });

  it("shows core's reason when there is nothing to pace", async () => {
    mockApi.pacePlan.mockResolvedValue({ ...view(), pacing: null, reason: 'No goal race set.' });
    renderCard();
    expect(await screen.findByText('No goal race set.')).toBeInTheDocument();
    expect(screen.queryByRole('table')).toBeNull();
  });

  it('paces the new course when another file has the same name and length (#1030)', async () => {
    mockApi.pacePlan.mockResolvedValue(view());
    renderCard();
    await screen.findByRole('table');
    const course = (peak: number) => {
      const pts = [
        [37, 10],
        [37.009, peak],
        [37.018, 10],
      ].map(([lat, ele]) => `<trkpt lat="${lat}" lon="-122"><ele>${ele}</ele></trkpt>`);
      return new File([`<gpx><trk><trkseg>${pts.join('')}</trkseg></trk></gpx>`], 'course.gpx');
    };
    const highest = () =>
      Math.max(
        ...(mockApi.pacePlan.mock.lastCall?.[0].profile ?? []).map(
          (p: { elevationM: number }) => p.elevationM,
        ),
      );
    const input = screen.getByLabelText('Course GPX');
    fireEvent.change(input, { target: { files: [course(40)] } });
    await waitFor(() => expect(highest()).toBeCloseTo(40, 0));
    fireEvent.change(input, { target: { files: [course(90)] } });
    await waitFor(() => expect(highest()).toBeCloseTo(90, 0));
  });

  it('parses a GPX in the browser and sends only resampled profile points', async () => {
    mockApi.pacePlan.mockResolvedValue(view());
    renderCard();
    await screen.findByRole('table');
    const gpx = `<gpx><trk><trkseg>${[
      [37, 10],
      [37.009, 40],
      [37.018, 10],
    ]
      .map(([lat, ele]) => `<trkpt lat="${lat}" lon="-122"><ele>${ele}</ele></trkpt>`)
      .join('')}</trkseg></trk></gpx>`;
    const file = new File([gpx], 'course.gpx', { type: 'application/gpx+xml' });
    fireEvent.change(screen.getByLabelText('Course GPX'), { target: { files: [file] } });
    await waitFor(() => {
      const body = mockApi.pacePlan.mock.calls.at(-1)?.[0];
      expect(body.profile.length).toBeGreaterThan(10);
      expect(body.profile[0]).toEqual({ distanceM: 0, elevationM: 10 });
    });
    expect(await screen.findByText(/Course GPX: course\.gpx/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Clear course' }));
    await waitFor(() =>
      expect(mockApi.pacePlan).toHaveBeenLastCalledWith({ demo: true, strategy: 'even' }),
    );
  });

  it('a bad GPX shows the error', async () => {
    mockApi.pacePlan.mockResolvedValue(view());
    renderCard();
    await screen.findByRole('table');
    const file = new File(['<gpx></gpx>'], 'bad.gpx');
    fireEvent.change(screen.getByLabelText('Course GPX'), { target: { files: [file] } });
    expect(await screen.findByRole('alert')).toHaveTextContent(/at least 2 points/);
  });
});
