import { demoMetricDetail, demoMetricHub } from '@stride/core';
import { pacesView } from '@stride/core/coach';
import { trainingCalendar, vdotHistory } from '@stride/core/science';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { DetailedError } from 'hono/client';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from './App';

const { NEXT_TITLE, DISCLAIMER, STOP_FLAG, WARN_FLAG, fixtures, mockApi } = vi.hoisted(() => {
  const NEXT_TITLE = 'Easy aerobic run';
  const DISCLAIMER = 'Stride is for informational purposes only and is not medical advice.';
  const STOP_FLAG =
    'Symptoms you described (e.g. chest pain, dizziness, fainting) can be serious. ' +
    'Stop exercising and seek advice from a medical professional before continuing.';
  const WARN_FLAG =
    'You mentioned pain, injury, or illness — prioritize recovery and do not push through it.';
  const pmc = {
    pmc: [
      { date: '2026-07-06', ctl: 50, atl: 40, tsb: 12 },
      { date: '2026-07-07', ctl: 52, atl: 45, tsb: 8 },
      { date: '2026-07-08', ctl: 55, atl: 48, tsb: 7 },
    ],
    acwr: [{ date: '2026-07-08', acwr: 1.1, acuteLoad: 55, chronicLoad: 50, flag: 'ok' }],
    latest: { date: '2026-07-08', ctl: 55, atl: 48, tsb: 7 },
    latestAcwr: { date: '2026-07-08', acwr: 1.1, acuteLoad: 55, chronicLoad: 50, flag: 'ok' },
    rampRatePerWeek: 2.5,
    formBands: [
      { key: 'fresh', label: 'Fresh', min: 5, max: null },
      { key: 'neutral', label: 'Neutral', min: -10, max: 5 },
      { key: 'optimal', label: 'Optimal training', min: -30, max: -10 },
      { key: 'overreaching', label: 'Overreaching', min: null, max: -30 },
    ],
    weeklyVolume: [
      { weekStart: '2026-06-29', distanceKm: 38.4, durationSec: 12_600, tss: 290 },
      { weekStart: '2026-07-06', distanceKm: 21.6, durationSec: 7_200, tss: 160 },
    ],
  };
  const activity = {
    id: 'demo-1',
    source: 'strava',
    sportType: 'run',
    name: 'Morning Run',
    startDate: '2026-07-08T06:00:00Z',
    startDateLocal: '2026-07-08T08:00:00',
    distance: 10000,
    movingTime: 3000,
    elapsedTime: 3100,
    totalElevationGain: 50,
    averageHeartrate: 150,
    hasHeartrate: true,
    trainer: false,
    manual: false,
  };
  const analyze = (flags: string[] = []) => ({
    metrics: {
      activityId: 'demo-1',
      tss: 65,
      method: 'rtss',
      durationSec: 3000,
      distanceM: 10000,
      averagePaceSecPerKm: 300,
      aerobicDecouplingPct: 4,
    },
    hrZones: {
      zones: [
        { zone: 1, name: 'Recovery', minBpm: 0, maxBpm: 145, seconds: 900, pct: 30 },
        { zone: 2, name: 'Aerobic', minBpm: 145, maxBpm: 153, seconds: 1500, pct: 50 },
        { zone: 3, name: 'Tempo', minBpm: 153, maxBpm: 162, seconds: 300, pct: 10 },
        { zone: 4, name: 'Threshold', minBpm: 162, maxBpm: 170, seconds: 300, pct: 10 },
        { zone: 5, name: 'VO2max', minBpm: 170, maxBpm: 190, seconds: 0, pct: 0 },
      ],
      totalSec: 3000,
      easyPct: 80,
      hardPct: 20,
      targetEasyPct: 80,
      meetsTarget: true,
    },
    analysis: {
      activity,
      headline: '65 TSS steady run',
      explanation: 'A solid aerobic effort with controlled decoupling.',
      flags,
      disclaimer: DISCLAIMER,
    },
    disclaimer: DISCLAIMER,
    flags,
  });
  const next = (flags: string[] = []) => ({
    context: { fitness: pmc.latest, acwr: pmc.latestAcwr },
    workout: {
      type: 'easy',
      title: NEXT_TITLE,
      description: 'Keep it conversational.',
      targetDurationSec: 2400,
      targetHrZone: 2,
      targetTss: 40,
      rationale: 'Form is fresh; bank easy aerobic volume.',
    },
    disclaimer: DISCLAIMER,
    flags,
  });
  const plan = (overrides: Record<string, unknown> = {}) => ({
    plan: {
      id: 'p1',
      createdAt: '2026-07-09T00:00:00Z',
      goal: { distance: '10k' },
      startDate: '2026-07-13',
      summary: 'Test plan',
      weeks: [],
    },
    validation: { valid: true, violations: [], repaired: false },
    disclaimer: DISCLAIMER,
    flags: [],
    ...overrides,
  });
  const wellness = (overrides: Record<string, unknown> = {}) => ({
    days: [
      { date: '2026-07-07', restingHr: 50 },
      { date: '2026-07-08', restingHr: 51 },
      { date: '2026-07-09', restingHr: 49 },
    ],
    trend: {
      asOf: '2026-07-09',
      flag: 'normal',
      reason: 'Resting HR 49 bpm is within your normal range.',
      latest: 49,
      latestDate: '2026-07-09',
      mean7: 50,
      baseline: 50,
      sd: 1,
      latestDelta: -1,
      mean7Delta: 0,
      bandLow: 47,
      bandHigh: 53,
      recentCount: 3,
      baselineCount: 20,
    },
    readiness: {
      score: 90,
      level: 'high',
      reasons: ['Resting HR 49 bpm is within your normal range.', 'Form (TSB 7) is fresh.'],
      insufficientData: false,
    },
    ...overrides,
  });
  const shoe = (overrides: Record<string, unknown> = {}) => ({
    id: 'g10001',
    name: 'Daily trainer',
    primary: true,
    retired: false,
    retireLimitKm: 700,
    distanceKm: 652.4,
    distanceSource: 'strava',
    ledgerKm: 30.7,
    activityCount: 3,
    stravaDistanceKm: 652.4,
    fraction: 0.932,
    percent: 93,
    remainingKm: 47.6,
    status: 'warn',
    ...overrides,
  });
  const shoes = (
    list = [
      shoe(),
      shoe({
        id: 'g10002',
        name: 'Race flats',
        primary: false,
        distanceKm: 36.1,
        distanceSource: 'ledger',
        stravaDistanceKm: null,
        retireLimitKm: 400,
        fraction: 0.09,
        percent: 9,
        remainingKm: 363.9,
        status: 'ok',
      }),
    ],
  ) => ({
    shoes: list,
    defaultRetireLimitKm: 700,
    warnFraction: 0.9,
  });
  const fixtures = { pmc, activity, analyze, next, plan, wellness, shoe, shoes };
  const mockApi = {
    health: vi.fn(),
    profile: vi.fn(),
    pmc: vi.fn(),
    activities: vi.fn(),
    analyze: vi.fn(),
    next: vi.fn(),
    plan: vi.fn(),
    wellness: vi.fn(),
    checkIn: vi.fn(),
    heldTraining: vi.fn(),
    reportNote: vi.fn(),
    deleteAnswer: vi.fn(),
    confirmCleared: vi.fn(),
    shoes: vi.fn(),
    races: vi.fn(),
    raceVerdict: vi.fn(),
    predictions: vi.fn(),
    pacePlan: vi.fn(),
    calendar: vi.fn(),
    vdot: vi.fn(),
    paces: vi.fn(),
    storedPlan: vi.fn(),
    metrics: vi.fn(),
    metric: vi.fn(),
    prs: vi.fn(),
    activity: vi.fn(),
  };
  return { NEXT_TITLE, DISCLAIMER, STOP_FLAG, WARN_FLAG, fixtures, mockApi };
});

// Keep the real `errorMessage`/`errorStatus` helpers; only the network calls are mocked.
vi.mock('./api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('./api')>()),
  api: mockApi,
}));

/** The error `parseResponse` throws for a non-2xx API answer `{ error, requestId }`. */
function apiError(status: number, error: string) {
  return new DetailedError(`${status} Error`, {
    statusCode: status,
    detail: { data: { error, requestId: 'req-1' }, statusText: 'Error' },
  });
}

beforeEach(() => {
  vi.clearAllMocks();
  window.history.replaceState(null, '', '/');
  mockApi.health.mockResolvedValue({ status: 'ok', version: 'test' });
  mockApi.profile.mockResolvedValue({});
  mockApi.pmc.mockResolvedValue(fixtures.pmc);
  mockApi.activities.mockResolvedValue([fixtures.activity]);
  mockApi.activity.mockResolvedValue({ ...fixtures.activity, route: null });
  mockApi.prs.mockResolvedValue({ records: [], missing: [] });
  mockApi.analyze.mockResolvedValue(fixtures.analyze());
  mockApi.next.mockResolvedValue(fixtures.next());
  mockApi.plan.mockResolvedValue(fixtures.plan());
  mockApi.storedPlan.mockRejectedValue(apiError(404, 'No saved plan'));
  mockApi.wellness.mockResolvedValue(fixtures.wellness());
  mockApi.checkIn.mockResolvedValue({ ...fixtures.wellness(), saved: true });
  mockApi.heldTraining.mockResolvedValue({ training: null, until: null, unreadable: false });
  mockApi.reportNote.mockResolvedValue({ saved: false, training: null });
  mockApi.deleteAnswer.mockResolvedValue({ deleted: true });
  mockApi.confirmCleared.mockResolvedValue({ cleared: true });
  mockApi.shoes.mockResolvedValue(fixtures.shoes());
  mockApi.races.mockResolvedValue({ races: [], candidates: [], demo: true });
  mockApi.vdot.mockResolvedValue(vdotHistory({ asOf: '2026-07-09' }));
  mockApi.paces.mockResolvedValue(pacesView({ asOf: '2026-07-09' }, 'metric'));
  mockApi.metrics.mockResolvedValue(demoMetricHub(METRICS_NOW));
  mockApi.metric.mockImplementation(async (id: string, range: '4w' | '3m' | '1y' | 'all') =>
    demoMetricDetail(id as Parameters<typeof demoMetricDetail>[0], range, METRICS_NOW),
  );
  mockApi.calendar.mockResolvedValue(
    trainingCalendar(
      [
        {
          date: '2026-07-07',
          tss: 40,
          durationSec: 2400,
          distanceM: 8000,
          method: 'rtss',
          activityIds: [],
        },
        {
          date: '2026-07-08',
          tss: 60,
          durationSec: 3600,
          distanceM: 12_000,
          method: 'rtss',
          activityIds: [],
        },
      ],
      '2026-07-09',
      { weeks: 4 },
    ),
  );
  mockApi.predictions.mockResolvedValue({
    estimate: true,
    asOfDate: '2026-07-09',
    source: null,
    predictions: [],
    reason: 'Not enough data to predict race times.',
    notes: [],
    goal: null,
    assessment: { estimate: true, rating: null, reason: 'No goal race set.' },
  });
  mockApi.pacePlan.mockResolvedValue({
    goal: null,
    distanceM: 0,
    target: null,
    course: { source: 'flat', points: 0 },
    pacing: null,
    reason: 'No goal race set: run `stride plan --race <distance>` first.',
    readiness: {
      raceDate: null,
      asOfDate: null,
      daysToRace: null,
      projectedTsb: null,
      projectedCtl: null,
      projectedAtl: null,
      window: { min: 5, max: 25 },
      verdict: 'unknown',
      inWindow: false,
      message: 'No saved training plan.',
    },
  });
});

/** Render the app at a hash route (`''` is Today). */
const METRICS_NOW = '2026-07-09T00:00:00Z';

function renderApp(hash = '') {
  window.history.replaceState(null, '', hash ? `/#${hash}` : '/');
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <App />
    </QueryClientProvider>,
  );
}

/**
 * The charts are lazy-loaded (code-split Recharts): allow for the first import.
 * Under parallel load (turbo, coverage, slow macOS runners) that import alone
 * has taken over 5 s, so this wait and the test timeout (vitest.config.ts) sit
 * well above it.
 */
const LAZY = { timeout: 15_000 };

/** Follow a nav link the way the browser does: a new history entry, then `hashchange`. */
async function go(hash: string) {
  await act(async () => {
    window.history.pushState(null, '', `#${hash}`);
    window.dispatchEvent(new HashChangeEvent('hashchange'));
  });
}

function card(name: string): HTMLElement {
  // Only card headings: a metric page's own title can share the card's name.
  const sections = screen
    .getAllByRole('heading', { level: 2, name })
    .map((h) => h.closest('section.card'))
    .filter((s): s is HTMLElement => s instanceof HTMLElement);
  const [section] = sections;
  if (!section || sections.length > 1) throw new Error(`no single card for ${name}`);
  return section;
}

describe('App', () => {
  it('renders the Stride header and Strava attribution', () => {
    renderApp();
    expect(screen.getByRole('heading', { level: 1, name: /Stride/ })).toBeInTheDocument();
    expect(screen.getByText(/Powered by Strava/)).toBeInTheDocument();
  });

  it('shows the next workout and PMC fitness stat once queries resolve', async () => {
    renderApp();
    expect(await screen.findByText(NEXT_TITLE)).toBeInTheDocument();
    await waitFor(() => {
      expect(within(card('Current form')).getByText(/Fitness \(CTL\)/)).toBeInTheDocument();
    });
  });

  it('renders the RACE-003 charts on their metric pages: PMC, weekly volume and HR zones', async () => {
    renderApp('progress/metric/form');
    expect(
      await within(card('Fitness trend')).findByRole(
        'img',
        { name: /Performance management chart/ },
        LAZY,
      ),
    ).toBeInTheDocument();
    await go('progress/metric/weeklyVolume');
    expect(
      await within(card('Weekly volume')).findByRole('img', { name: /Weekly distance/ }, LAZY),
    ).toBeInTheDocument();
    await go('progress/metric/intensity');
    const zones = card('Time in zones');
    expect(
      await within(zones).findByRole('img', { name: /Time in heart-rate zones/ }, LAZY),
    ).toBeInTheDocument();
    expect(within(zones).getByText('Meets the 80/20 target')).toBeInTheDocument();
  });

  it('announces loading with role="status" and aria-busy', () => {
    mockApi.next.mockReturnValue(new Promise(() => {}));
    renderApp();
    const next = card('Next workout');
    expect(next).toHaveAttribute('aria-busy', 'true');
    expect(within(next).getByRole('status')).toHaveTextContent('Loading…');
  });
});

describe('Current form (#1031)', () => {
  it('shows values that round to zero without a minus sign', async () => {
    mockApi.pmc.mockResolvedValue({
      ...fixtures.pmc,
      latest: { date: '2026-07-08', ctl: 40, atl: 40.3, tsb: -0.3 },
      rampRatePerWeek: -0.04,
    });
    renderApp();
    await waitFor(() => expect(card('Current form')).toHaveTextContent(/Form \(TSB\)0/));
    expect(card('Current form')).toHaveTextContent(/Ramp \/ wk0\.0/);
    expect(card('Current form')).not.toHaveTextContent('-0');
  });
});

describe('activity list thumbnails (MAP-031)', () => {
  it('draws an SVG route thumbnail for runs with a line, none for runs without', async () => {
    mockApi.activities.mockResolvedValue([
      { ...fixtures.activity, routePolyline: '_p~iF~ps|U_ulLnnqC_mqNvxq`@' },
      { ...fixtures.activity, id: 'treadmill', name: 'Treadmill', routePolyline: null },
    ]);
    renderApp('progress/runs');
    const card = (await screen.findByText('Treadmill')).closest('section') as HTMLElement;
    const rows = within(card).getAllByRole('row').slice(1);
    expect(within(rows[0]).getByTestId('route-thumb')).toBeInTheDocument();
    expect(within(rows[1]).queryByTestId('route-thumb')).not.toBeInTheDocument();
  });
});

describe('mode toggle', () => {
  it('exposes the selected mode with aria-pressed', () => {
    renderApp();
    const demo = screen.getByRole('button', { name: 'Demo' });
    const live = screen.getByRole('button', { name: 'My data' });
    expect(demo).toHaveAttribute('aria-pressed', 'true');
    expect(live).toHaveAttribute('aria-pressed', 'false');
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();

    fireEvent.click(live);
    expect(demo).toHaveAttribute('aria-pressed', 'false');
    expect(live).toHaveAttribute('aria-pressed', 'true');
  });

  it('switches every query to live data', async () => {
    renderApp();
    await screen.findByText(NEXT_TITLE);
    fireEvent.click(screen.getByRole('button', { name: 'My data' }));

    expect(await screen.findByText(/Showing your synced data/)).toBeInTheDocument();
    await waitFor(() => {
      expect(mockApi.pmc).toHaveBeenCalledWith(false);
      expect(mockApi.next).toHaveBeenCalledWith(false, '');
      expect(mockApi.analyze).toHaveBeenCalledWith('last', '');
    });
    // The mode is app state: it holds across sections.
    await go('progress/runs');
    await waitFor(() => expect(mockApi.activities).toHaveBeenCalledWith(false));
    expect(mockApi.activities).not.toHaveBeenCalledWith(true);
  });
});

describe('empty states', () => {
  it('shows empty messages when live mode has no data', async () => {
    mockApi.pmc.mockResolvedValue({
      ...fixtures.pmc,
      pmc: [],
      latest: null,
      latestAcwr: null,
      weeklyVolume: [],
    });
    mockApi.activities.mockResolvedValue([]);
    mockApi.analyze.mockRejectedValue(apiError(404, 'Activity "last" not found'));
    renderApp();
    fireEvent.click(screen.getByRole('button', { name: 'My data' }));

    expect(await screen.findByText('No training data yet.')).toBeInTheDocument();
    expect(
      await within(card('Latest analysis')).findByText('No activity to analyze yet.'),
    ).toBeInTheDocument();
    await go('progress/runs');
    expect(await screen.findByText('No activities.')).toBeInTheDocument();
    await go('progress/metric/intensity');
    expect(
      await within(card('Time in zones')).findByText('No activity to analyze yet.'),
    ).toBeInTheDocument();
    await go('progress/metric/form');
    expect(await screen.findByText(/Not enough data yet/, {}, LAZY)).toBeInTheDocument();
    await go('progress/metric/weeklyVolume');
    expect(await screen.findByText(/No weekly volume yet/, {}, LAZY)).toBeInTheDocument();
  });
});

describe('error states', () => {
  it("shows the API's own error message", async () => {
    mockApi.next.mockRejectedValue(apiError(429, 'Strava rate limit hit; retry in 15 minutes'));
    mockApi.analyze.mockRejectedValue(apiError(500, 'Store is corrupt'));
    renderApp();

    expect(
      await within(card('Next workout')).findByText('Strava rate limit hit; retry in 15 minutes'),
    ).toBeInTheDocument();
    // A non-404 analyze failure is a real error, not the empty state.
    expect(
      await within(card('Latest analysis')).findByText('Store is corrupt'),
    ).toBeInTheDocument();
    expect(screen.queryByText('No activity to analyze yet.')).not.toBeInTheDocument();
  });

  it('falls back to "API unavailable." when the server never answered', async () => {
    mockApi.pmc.mockRejectedValue(new TypeError('Failed to fetch'));
    renderApp();
    expect(await within(card('Current form')).findByText('API unavailable.')).toBeInTheDocument();
  });

  it('shows the API error for a failed plan instead of a generic hint', async () => {
    mockApi.plan.mockRejectedValue(apiError(400, 'Invalid request — weeks: Too big'));
    renderApp('plan');
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));
    expect(await screen.findByText('Invalid request — weeks: Too big')).toBeInTheDocument();
    expect(screen.queryByText(/is the API running/)).not.toBeInTheDocument();
  });
});

describe('plan form', () => {
  it('rejects an empty weeks input without calling the API', () => {
    renderApp('plan');
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Weeks' }), {
      target: { value: '' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));

    expect(screen.getByRole('alert')).toHaveTextContent('Enter the number of weeks');
    expect(screen.getByRole('spinbutton', { name: 'Weeks' })).toHaveAttribute(
      'aria-invalid',
      'true',
    );
    expect(mockApi.plan).not.toHaveBeenCalled();
  });

  it('submits the parsed weeks, race and demo flag', async () => {
    renderApp('plan');
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Weeks' }), {
      target: { value: '12' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));
    expect(await screen.findByText('Test plan')).toBeInTheDocument();
    expect(mockApi.plan).toHaveBeenCalledWith({
      demo: true,
      race: '10k',
      weeks: 12,
      note: undefined,
    });
    expect(screen.getByText(/Passes all guardrails/)).toBeInTheDocument();
    expect(within(card('Training plan')).getByText(DISCLAIMER)).toBeInTheDocument();
  });

  it('live: a new plan refreshes the saved plan and the pacing card beside it (#1039)', async () => {
    renderApp('plan');
    fireEvent.click(screen.getByRole('button', { name: 'My data' }));
    const pacing = () => mockApi.pacePlan.mock.calls.filter(([b]) => !b.demo).length;
    const stored = () => mockApi.storedPlan.mock.calls.filter(([demo]) => !demo).length;
    await waitFor(() => expect([pacing(), stored()]).toEqual([1, 1]));
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));
    // The plan and its goal race were saved: both cards read them.
    await waitFor(() => expect([pacing(), stored()]).toEqual([2, 2]));
  });

  it('demo: a new plan is not saved, so nothing is fetched again', async () => {
    renderApp('plan');
    await waitFor(() => expect(mockApi.pacePlan).toHaveBeenCalledTimes(1));
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));
    expect(await screen.findByText('Test plan')).toBeInTheDocument();
    expect(mockApi.pacePlan).toHaveBeenCalledTimes(1);
    expect(mockApi.storedPlan).toHaveBeenCalledTimes(1);
  });

  it('lists guardrail violations', async () => {
    mockApi.plan.mockResolvedValue(
      fixtures.plan({
        validation: {
          valid: false,
          repaired: false,
          violations: [
            {
              rule: 'ramp',
              message: 'Weekly load ramps 14% (cap 10%).',
              severity: 'error',
              weekNumber: 3,
            },
            { rule: 'rest', message: 'No rest day this week.', severity: 'warning' },
          ],
        },
      }),
    );
    renderApp('plan');
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));

    expect(await screen.findByText('Guardrail issues: 2')).toBeInTheDocument();
    expect(screen.getByText('Week 3: Weekly load ramps 14% (cap 10%).')).toBeInTheDocument();
    expect(screen.getByText('No rest day this week.')).toBeInTheDocument();
  });
});

describe('safety flags and disclaimer', () => {
  it('shows the disclaimer wherever coach output is shown', async () => {
    renderApp();
    expect(await within(card('Next workout')).findByText(DISCLAIMER)).toBeInTheDocument();
    expect(await within(card('Latest analysis')).findByText(DISCLAIMER)).toBeInTheDocument();
  });

  it('renders STOP and WARN flags above Next and Analyze results', async () => {
    mockApi.next.mockResolvedValue(fixtures.next([STOP_FLAG]));
    mockApi.analyze.mockResolvedValue(fixtures.analyze([WARN_FLAG]));
    renderApp();

    const nextAlert = await within(card('Next workout')).findByRole('alert');
    expect(nextAlert).toHaveTextContent(/STOP/);
    expect(nextAlert).toHaveClass('flag-stop');
    // The banner comes BEFORE the workout title in document order.
    const title = within(card('Next workout')).getByText(NEXT_TITLE);
    expect(
      nextAlert.compareDocumentPosition(title) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();

    const analyzeAlert = await within(card('Latest analysis')).findByRole('alert');
    expect(analyzeAlert).toHaveTextContent(/Warning/);
    expect(analyzeAlert).toHaveClass('flag-warn');
  });

  it('sends the check-in note to every coach call and flags a STOP plan', async () => {
    mockApi.plan.mockResolvedValue(fixtures.plan({ flags: [STOP_FLAG] }));
    renderApp();
    fireEvent.change(screen.getByRole('textbox', { name: /How do you feel today/ }), {
      target: { value: '  chest pain on my last run ' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Check in' }));

    await waitFor(() => {
      expect(mockApi.next).toHaveBeenCalledWith(true, 'chest pain on my last run');
      expect(mockApi.analyze).toHaveBeenCalledWith('demo', 'chest pain on my last run');
    });

    // The note is kept when you move on to Plan.
    await go('plan');
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));
    const alert = await within(card('Training plan')).findByRole('alert');
    expect(alert).toHaveTextContent(/STOP/);
    expect(mockApi.plan).toHaveBeenCalledWith(
      expect.objectContaining({ note: 'chest pain on my last run' }),
    );
  });
});

describe('a kept illness check-in (#1279)', () => {
  const noteBox = () => screen.getByRole('textbox', { name: /How do you feel today/ });
  const live = () => fireEvent.click(screen.getByRole('button', { name: 'My data' }));
  const tell = (note: string) => {
    fireEvent.change(noteBox(), { target: { value: note } });
    fireEvent.click(screen.getByRole('button', { name: 'Check in' }));
  };
  const hold = (training: string, more = {}) =>
    mockApi.heldTraining.mockResolvedValue({
      training,
      until: training === 'stopped' ? null : '2026-07-12',
      unreadable: false,
      ...more,
    });

  it('demo reports nothing, and switching to live sends no note', async () => {
    renderApp();
    tell('chest pain');
    await waitFor(() => expect(mockApi.next).toHaveBeenCalledWith(true, 'chest pain'));
    live();
    await waitFor(() => expect(mockApi.next).toHaveBeenCalledWith(false, ''));
    expect(noteBox()).toHaveValue('');
    await go('plan');
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));
    await waitFor(() => expect(mockApi.plan).toHaveBeenCalled());
    expect(mockApi.plan.mock.calls.at(-1)?.[0]).toMatchObject({ demo: false, note: undefined });
    for (const fn of [mockApi.next, mockApi.analyze]) {
      const sent = fn.mock.calls.filter(([a]) => a === false || a === 'last').map((c) => c[1]);
      expect(sent.every((n) => !n)).toBe(true);
    }
    expect(mockApi.reportNote).not.toHaveBeenCalled();
    expect(mockApi.heldTraining).not.toHaveBeenCalledWith(true);
  });

  it('live reports the note once, on submit, and no plan reports it again', async () => {
    mockApi.reportNote.mockResolvedValue({ saved: true, training: 'rest' });
    renderApp();
    live();
    tell('feverish');
    await waitFor(() => expect(mockApi.next).toHaveBeenCalledWith(false, 'feverish'));
    await go('plan');
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));
    await waitFor(() => expect(mockApi.plan).toHaveBeenCalled());
    expect(mockApi.plan.mock.calls.at(-1)?.[0]).toMatchObject({ note: undefined });
    await go('today');
    expect(mockApi.reportNote.mock.calls).toEqual([['feverish']]);
  });

  it('a report that fails is said, and the note is still screened', async () => {
    mockApi.reportNote.mockRejectedValue(new Error('offline'));
    renderApp();
    live();
    tell('feverish');
    expect(await screen.findByText('API unavailable.')).toBeInTheDocument();
    await waitFor(() => expect(mockApi.next).toHaveBeenCalledWith(false, 'feverish'));
    mockApi.reportNote.mockResolvedValue({ saved: false, training: 'rest', warning: 'Not saved.' });
    tell('feverish');
    expect(await screen.findByText('Not saved.')).toBeInTheDocument();
  });

  it('an eased answer can be deleted, after a question', async () => {
    hold('easy');
    renderApp();
    expect(screen.queryByRole('region', { name: 'Health check-in' })).toBeNull();
    live();
    const line = await screen.findByRole('region', { name: 'Health check-in' });
    expect(line).toHaveTextContent('Your training is eased until the end of 2026-07-12.');
    expect(line).not.toHaveTextContent(/emergency/);
    fireEvent.click(within(line).getByRole('button', { name: 'Delete my answer' }));
    expect(mockApi.deleteAnswer).not.toHaveBeenCalled();
    hold('easy', { training: null });
    fireEvent.click(within(line).getByRole('button', { name: 'Delete' }));
    await waitFor(() =>
      expect(screen.queryByRole('region', { name: 'Health check-in' })).toBeNull(),
    );
    expect(mockApi.deleteAnswer).toHaveBeenCalledTimes(1);
    expect(mockApi.confirmCleared).not.toHaveBeenCalled();
  });

  it("a stop has the emergency line and ends only with the apps' words", async () => {
    hold('stopped');
    renderApp();
    live();
    tell('chest pain');
    await waitFor(() => expect(mockApi.next).toHaveBeenCalledWith(false, 'chest pain'));
    const line = await screen.findByRole('region', { name: 'Health check-in' });
    expect(line).toHaveTextContent('Training is paused.');
    expect(line).toHaveTextContent('call your local emergency number');
    expect(within(line).queryByRole('button', { name: 'Delete my answer' })).toBeNull();
    fireEvent.click(within(line).getByRole('button', { name: 'A clinician has cleared me' }));
    expect(line).toHaveTextContent('Has a clinician cleared you?');
    expect(document.activeElement).toHaveTextContent('Has a clinician cleared you?');
    fireEvent.click(within(line).getByRole('button', { name: 'Cancel' }));
    expect(within(line).getByRole('button', { name: 'A clinician has cleared me' })).toHaveFocus();
    expect(mockApi.confirmCleared).not.toHaveBeenCalled();
    fireEvent.click(within(line).getByRole('button', { name: 'A clinician has cleared me' }));
    hold('stopped', { training: null });
    mockApi.next.mockClear();
    fireEvent.click(within(line).getByRole('button', { name: 'Yes, I am cleared to train' }));
    // The note goes with it, or this tab would show the stop again.
    await waitFor(() => expect(mockApi.next).toHaveBeenLastCalledWith(false, ''));
    expect(noteBox()).toHaveValue('');
    expect(noteBox()).toHaveFocus();
    const said = 'Stride goes back to your plan.';
    expect(screen.getByText(said)).toHaveAttribute('role', 'status');
    tell('legs feel heavy');
    expect(screen.queryByText(said)).toBeNull();
    expect(mockApi.deleteAnswer).not.toHaveBeenCalled();
  });

  it('an answer that cannot be read asks for a new one', async () => {
    hold('stopped', { unreadable: true });
    renderApp();
    live();
    const line = await screen.findByRole('region', { name: 'Health check-in' });
    expect(line).toHaveTextContent('could not read your last health check-in');
    expect(line).toHaveTextContent('stride check-in answer');
    expect(within(line).queryByRole('button')).toBeNull();
  });
});

describe('readiness and resting-HR check-in (RACE-023)', () => {
  const rhrBox = () => screen.getByRole('spinbutton', { name: /Resting HR/ });

  it('shows the readiness score, its reasons and the RHR sparkline', async () => {
    renderApp();
    const readiness = card('Readiness');
    expect(await within(readiness).findByText('90')).toBeInTheDocument();
    expect(within(readiness).getByText('high')).toBeInTheDocument();
    expect(within(readiness).getByText('Form (TSB 7) is fresh.')).toBeInTheDocument();
    expect(
      within(readiness).getByRole('img', { name: /Resting heart rate trend/ }),
    ).toBeInTheDocument();
    expect(mockApi.wellness).toHaveBeenCalledWith(true);
  });

  it('shows a neutral readiness when there is not enough data', async () => {
    mockApi.wellness.mockResolvedValue(
      fixtures.wellness({
        days: [],
        readiness: {
          score: 50,
          level: 'unknown',
          reasons: ['No resting-HR reading.'],
          insufficientData: true,
        },
      }),
    );
    renderApp();
    const readiness = card('Readiness');
    expect(await within(readiness).findByText('not enough data')).toBeInTheDocument();
    expect(within(readiness).getByText(/Log a resting HR each morning/)).toBeInTheDocument();
  });

  it('demo: a resting HR is sent read-only to next and wellness, never saved', async () => {
    renderApp();
    fireEvent.change(rhrBox(), { target: { value: '62' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check in' }));
    await waitFor(() => {
      expect(mockApi.next).toHaveBeenCalledWith(true, '', 62);
      expect(mockApi.wellness).toHaveBeenCalledWith(true, 62);
    });
    expect(mockApi.checkIn).not.toHaveBeenCalled();
  });

  it('live: a resting HR is saved via POST /wellness', async () => {
    renderApp();
    fireEvent.click(screen.getByRole('button', { name: 'My data' }));
    fireEvent.change(rhrBox(), { target: { value: '55' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check in' }));
    await waitFor(() => expect(mockApi.checkIn).toHaveBeenCalledWith({ restingHr: 55 }));
  });

  it('live: a saved check-in refreshes readiness and the advice, not the rest', async () => {
    renderApp();
    fireEvent.click(screen.getByRole('button', { name: 'My data' }));
    const live = (fn: { mock: { calls: unknown[][] } }) =>
      fn.mock.calls.filter(([demo]) => demo === false).length;
    const counts = () => [live(mockApi.wellness), live(mockApi.next), live(mockApi.pmc)];
    await waitFor(() => expect(counts()).toEqual([1, 1, 1]));
    fireEvent.change(rhrBox(), { target: { value: '55' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check in' }));
    await waitFor(() => expect(counts()).toEqual([2, 2, 1]));
  });

  it('live: a check-in that fails says why and keeps the advice', async () => {
    mockApi.checkIn.mockRejectedValue(new Error('offline'));
    renderApp();
    fireEvent.click(screen.getByRole('button', { name: 'My data' }));
    fireEvent.change(rhrBox(), { target: { value: '55' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check in' }));
    expect(await screen.findByText('API unavailable.')).toBeInTheDocument();
    expect(within(card('Next workout')).getByText(NEXT_TITLE)).toBeInTheDocument();
  });

  it('rejects an out-of-range resting HR without calling the API', () => {
    renderApp();
    fireEvent.change(rhrBox(), { target: { value: '300' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check in' }));
    expect(screen.getByRole('alert')).toHaveTextContent(/between 25 and 150/);
    expect(rhrBox()).toHaveAttribute('aria-invalid', 'true');
    expect(mockApi.checkIn).not.toHaveBeenCalled();
  });
});

describe('heat-adjusted paces (RACE-022)', () => {
  const tempBox = () => screen.getByRole('spinbutton', { name: /Temp/ });
  const dewBox = () => screen.getByRole('spinbutton', { name: /Dew point/ });

  it('sends temperature + dew point with the next-workout request and shows the % applied', async () => {
    mockApi.next.mockImplementation(async (...args: unknown[]) =>
      args[3]
        ? {
            ...fixtures.next(),
            workout: {
              ...fixtures.next().workout,
              targetPaceSecPerKm: 421,
              heat: {
                tempC: 30,
                dewPointC: 20,
                sumF: 154,
                pct: 5.1,
                notRecommended: false,
                basePaceSecPerKm: 400,
              },
            },
          }
        : fixtures.next(),
    );
    renderApp();
    fireEvent.change(tempBox(), { target: { value: '30' } });
    fireEvent.change(dewBox(), { target: { value: '20' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check in' }));
    await waitFor(() =>
      expect(mockApi.next).toHaveBeenCalledWith(true, '', undefined, {
        tempC: 30,
        dewPointC: 20,
      }),
    );
    const next = card('Next workout');
    expect(await within(next).findByText('7:01/km (+5.1% heat)')).toBeInTheDocument();
    expect(within(next).getByText(/paces slowed 5.1% from 6:40\/km/)).toBeInTheDocument();
  });

  it('rejects a dew point above the temperature, or only one of the two', () => {
    renderApp();
    fireEvent.change(tempBox(), { target: { value: '20' } });
    fireEvent.click(screen.getByRole('button', { name: 'Check in' }));
    expect(screen.getByRole('alert')).toHaveTextContent(/both temperature and dew point/);
    fireEvent.change(dewBox(), { target: { value: '25' } });
    expect(screen.getByRole('alert')).toHaveTextContent(/Dew point cannot be higher/);
    expect(tempBox()).toHaveAttribute('aria-invalid', 'true');
    expect(mockApi.next).not.toHaveBeenCalledWith(true, '', undefined, expect.anything());
  });
});

describe('shoes card (RACE-021)', () => {
  it('shows each shoe with a labelled progress bar and a retire-soon warning', async () => {
    renderApp('progress/records');
    const shoesCard = card('Shoes');
    const bars = await within(shoesCard).findAllByRole('progressbar');
    expect(bars).toHaveLength(2);
    expect(bars[0]).toHaveAccessibleName('Daily trainer');
    expect(bars[0]).toHaveAttribute('aria-valuetext', '652.4 of 700 km (93%)');
    expect(within(shoesCard).getByText('Retire soon')).toBeInTheDocument();
    expect(within(shoesCard).getByRole('status')).toHaveTextContent(
      'Daily trainer is close to its retirement distance.',
    );
    const links = within(shoesCard).getAllByRole('link', { name: 'View on Strava' });
    expect(links[0]).toHaveAttribute('href', 'https://www.strava.com/shoes/10001');
    expect(mockApi.shoes).toHaveBeenCalledWith(true);
  });

  it('shows the empty state when no shoes are synced', async () => {
    mockApi.shoes.mockResolvedValue(fixtures.shoes([]));
    renderApp('progress/records');
    expect(await within(card('Shoes')).findByText(/No shoes yet/)).toBeInTheDocument();
  });

  it('flags a shoe past its limit as "Retire"', async () => {
    mockApi.shoes.mockResolvedValue(
      fixtures.shoes([
        fixtures.shoe({
          distanceKm: 720,
          fraction: 1.029,
          percent: 102,
          remainingKm: 0,
          status: 'retire',
        }),
      ]),
    );
    renderApp('progress/records');
    const shoesCard = card('Shoes');
    const bar = await within(shoesCard).findByRole('progressbar');
    expect(bar).toHaveAttribute('aria-valuenow', '700');
    expect(within(shoesCard).getByText('Retire')).toBeInTheDocument();
    expect(within(shoesCard).getByText('Limit reached')).toBeInTheDocument();
    expect(within(shoesCard).getByRole('status')).toHaveTextContent(
      'has reached its retirement distance',
    );
  });
});

describe('race predictions (RACE-014)', () => {
  it("renders the race predictions card with core's reason when data is insufficient", async () => {
    renderApp('progress/metric/racePrediction');
    expect(
      await within(card('Race predictions')).findByText('Not enough data to predict race times.'),
    ).toBeInTheDocument();
    expect(mockApi.predictions).toHaveBeenCalledWith(true);
  });
});

describe('training calendar (RACE-020)', () => {
  it('renders the streak tiles and the heatmap grid from core', async () => {
    renderApp('progress/metric/streak');
    const section = card('Training calendar');
    expect(
      await within(section).findByRole('table', { name: 'Training calendar, 4 weeks' }),
    ).toBeInTheDocument();
    expect(within(section).getByText('Day streak')).toBeInTheDocument();
    expect(within(section).getByText('longest 2 days')).toBeInTheDocument();
    expect(within(section).getByText('20.0 km in 4 weeks')).toBeInTheDocument();
    expect(mockApi.calendar).toHaveBeenCalledWith(true);
  });
});

describe('sections (NAV-010)', () => {
  const SECTION_CARDS: Record<string, string[]> = {
    today: ['Current form', 'Next workout', 'Readiness', 'Latest analysis'],
    plan: ['Training plan', 'Paces', 'Race-day pacing'],
    progress: [],
    'progress/runs': ['Recent activities'],
    'progress/records': ['Personal records', 'Races', 'Shoes'],
    you: ['Settings', 'About'],
  };
  /** API calls that belong to other sections and must not run on this one. */
  const NOT_FETCHED: Record<string, (keyof typeof mockApi)[]> = {
    today: [
      'storedPlan',
      'pacePlan',
      'activities',
      'shoes',
      'races',
      'predictions',
      'calendar',
      'vdot',
      'metrics',
      'metric',
    ],
    plan: [
      'next',
      'wellness',
      'analyze',
      'activities',
      'shoes',
      'races',
      'predictions',
      'calendar',
      'vdot',
      'metrics',
      'metric',
    ],
    progress: [
      'next',
      'wellness',
      'storedPlan',
      'pacePlan',
      'paces',
      'pmc',
      'vdot',
      'predictions',
      'calendar',
      'metric',
      'activities',
      'prs',
      'shoes',
      'races',
    ],
    'progress/runs': [
      'next',
      'wellness',
      'storedPlan',
      'pacePlan',
      'pmc',
      'vdot',
      'predictions',
      'calendar',
      'metrics',
      'metric',
      'prs',
      'shoes',
      'races',
    ],
    'progress/records': [
      'next',
      'wellness',
      'storedPlan',
      'pacePlan',
      'paces',
      'pmc',
      'vdot',
      'predictions',
      'calendar',
      'metrics',
      'metric',
      'activities',
    ],
    you: [
      'pmc',
      'next',
      'wellness',
      'analyze',
      'storedPlan',
      'pacePlan',
      'paces',
      'activities',
      'shoes',
      'races',
      'predictions',
      'calendar',
      'vdot',
      'metrics',
      'metric',
    ],
  };
  const cardTitles = () =>
    Array.from(document.querySelectorAll('section.card > h2')).map((h) => h.textContent);

  it.each(Object.keys(SECTION_CARDS))(
    '#%s shows only its own cards and fetches only its data',
    async (section) => {
      renderApp(section);
      expect(cardTitles()).toEqual(SECTION_CARDS[section]);
      // Let every mounted query start before checking what was fetched.
      await act(async () => {});
      for (const call of NOT_FETCHED[section]) {
        expect(mockApi[call], `${section} fetched ${call}`).not.toHaveBeenCalled();
      }
    },
  );

  it('opens on Today with no hash, and marks the current section in the nav', () => {
    renderApp();
    const nav = screen.getByRole('navigation', { name: 'Sections' });
    const links = within(nav).getAllByRole('link');
    expect(links.map((l) => l.textContent)).toEqual(['Today', 'Plan', 'Progress', 'You']);
    expect(within(nav).getByRole('link', { name: 'Today' })).toHaveAttribute(
      'aria-current',
      'page',
    );
    expect(within(nav).getByRole('link', { name: 'Plan' })).toHaveAttribute('href', '#plan');
    expect(within(nav).getByRole('link', { name: 'Plan' })).not.toHaveAttribute('aria-current');
    expect(cardTitles()).toEqual(SECTION_CARDS.today);
    expect(document.title).toBe('Today · Stride');
  });

  it('switches section on hashchange (Back and Forward) and moves focus to it', async () => {
    renderApp('plan');
    expect(cardTitles()).toEqual(SECTION_CARDS.plan);
    await go('progress');
    expect(cardTitles()).toEqual(SECTION_CARDS.progress);
    expect(screen.getByRole('link', { name: 'Progress' })).toHaveAttribute('aria-current', 'page');
    expect(screen.getByRole('main')).toHaveFocus();
    expect(document.title).toBe('Progress · Stride');
    await act(async () => {
      window.history.replaceState(null, '', '/#plan');
      window.dispatchEvent(new PopStateEvent('popstate'));
    });
    expect(cardTitles()).toEqual(SECTION_CARDS.plan);
  });

  it('redirects old links with replaceState, and unknown ones to Today', () => {
    renderApp('shoes');
    expect(window.location.hash).toBe('#progress/records');
    expect(cardTitles()).toEqual(SECTION_CARDS['progress/records']);
  });

  it('sends an unknown hash to Today', () => {
    renderApp('nope/at/all');
    expect(window.location.hash).toBe('#today');
    expect(cardTitles()).toEqual(SECTION_CARDS.today);
  });

  it.each(Object.keys(SECTION_CARDS))('keeps Strava attribution on #%s', (section) => {
    renderApp(section);
    const footer = screen.getByRole('contentinfo');
    expect(within(footer).getByRole('link', { name: 'Powered by Strava' })).toBeInTheDocument();
  });

  it('keeps the "View on Strava" links on Progress', async () => {
    renderApp('progress/runs');
    const activities = card('Recent activities');
    expect(await within(activities).findByRole('link', { name: 'View on Strava' })).toHaveAttribute(
      'href',
      'https://www.strava.com/activities/demo-1',
    );
  });

  it('You switches the data mode for every section', async () => {
    renderApp('you');
    fireEvent.click(screen.getByRole('button', { name: 'Synced data' }));
    expect(screen.getByRole('button', { name: 'My data' })).toHaveAttribute('aria-pressed', 'true');
    await go('today');
    await waitFor(() => expect(mockApi.pmc).toHaveBeenCalledWith(false));
    expect(mockApi.pmc).not.toHaveBeenCalledWith(true);
  });
});

describe('Progress hub and metric pages (NAV-011)', () => {
  it('shows every group with its tiles, each one link with one spoken label', async () => {
    renderApp('progress');
    const hub = await screen.findByRole('region', { name: 'Progress overview' });
    for (const heading of ['Form and load', 'Body', 'Performance', 'History']) {
      expect(
        await within(hub).findByRole('heading', { level: 2, name: heading }),
      ).toBeInTheDocument();
    }
    const view = demoMetricHub(METRICS_NOW);
    const tiles = view.groups.flatMap((g) => g.tiles);
    const links = within(hub).getAllByRole('link');
    expect(links).toHaveLength(13);
    for (const t of tiles) {
      const link = within(hub).getByRole('link', { name: t.label });
      expect(link).toHaveAttribute('href', `#progress/metric/${t.id}`);
      // Nothing inside a tile is separately focusable.
      expect(link.querySelectorAll('a, button, input, [tabindex]')).toHaveLength(0);
    }
    expect(mockApi.metrics).toHaveBeenCalledWith(true);
  });

  it('a metric without data shows the engine empty reason, never a zero', async () => {
    const hub = demoMetricHub(METRICS_NOW);
    const empty = {
      ...hub,
      groups: hub.groups.map((g) => ({
        ...g,
        tiles: g.tiles.map((t) =>
          t.id === 'hrv'
            ? {
                ...t,
                valueText: null,
                unitText: null,
                statusWord: null,
                changeText: null,
                changeDirection: null,
                emptyText: 'Needs HRV from 3 nights',
                label: 'HRV, no data yet. Needs HRV from 3 nights',
                sparkline: [],
              }
            : t,
        ),
      })),
    };
    mockApi.metrics.mockResolvedValue(empty);
    renderApp('progress');
    const tile = await screen.findByRole('link', {
      name: 'HRV, no data yet. Needs HRV from 3 nights',
    });
    expect(tile).toHaveTextContent('Needs HRV from 3 nights');
    expect(tile.querySelector('svg')).toBeNull();
  });

  it('a metric page has the headline, a chart with a text alternative, sections and related tiles', async () => {
    renderApp('progress/metric/loadRatio');
    const detail = demoMetricDetail('loadRatio', '3m', METRICS_NOW);
    expect(
      await screen.findByRole('heading', { level: 2, name: 'Load ratio' }),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '‹ Back to Progress' })).toHaveAttribute(
      'href',
      '#progress',
    );
    for (const h of ['What it means', 'How Stride works it out', 'Related']) {
      expect(screen.getByRole('heading', { level: 2, name: h })).toBeInTheDocument();
    }
    expect(screen.getByRole('img', { name: /Load ratio chart/ })).toBeInTheDocument();
    expect(screen.getAllByText(detail.chartSummary).length).toBeGreaterThan(0);
    expect(screen.getByText(detail.explanation as string)).toBeInTheDocument();
    // NAV-004: the engine's method sentence, with its constants filled in.
    expect(screen.getByText(detail.method)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Read the method' })).toHaveAttribute(
      'href',
      detail.methodsUrl as string,
    );
    for (const t of detail.related) {
      expect(screen.getByRole('link', { name: t.label })).toHaveAttribute(
        'href',
        `#progress/metric/${t.id}`,
      );
    }
    expect(mockApi.metric).toHaveBeenCalledWith('loadRatio', '3m', true);
    // The existing chart card for the metric sits on the page too.
    expect(card('Fitness trend')).toBeInTheDocument();
  });

  it('the range switch is a radio group that refetches, and the choice is kept per metric', async () => {
    renderApp('progress/metric/fitness');
    const group = await screen.findByRole('group', { name: 'Range' });
    expect(within(group).getByRole('radio', { name: '3 months' })).toBeChecked();
    fireEvent.click(within(group).getByRole('radio', { name: '4 weeks' }));
    await waitFor(() => expect(mockApi.metric).toHaveBeenCalledWith('fitness', '4w', true));
    expect(within(group).getByRole('radio', { name: '4 weeks' })).toBeChecked();
    await go('progress/metric/form');
    expect(await screen.findByRole('radio', { name: '3 months' })).toBeChecked();
    await go('progress/metric/fitness');
    expect(await screen.findByRole('radio', { name: '4 weeks' })).toBeChecked();
  });

  it('shows the table toggle for the chart', async () => {
    renderApp('progress/metric/form');
    const toggle = await screen.findByRole('button', { name: 'Show as table' });
    fireEvent.click(toggle);
    expect(screen.getByRole('button', { name: 'Hide table' })).toHaveAttribute(
      'aria-expanded',
      'true',
    );
    expect(screen.getByRole('table', { name: 'Form' })).toBeInTheDocument();
  });

  it('an unknown metric says so', async () => {
    mockApi.metric.mockRejectedValue(apiError(404, 'Metric "nope" not found'));
    renderApp('progress/metric/nope');
    expect(await screen.findByText('There is no metric called “nope”.')).toBeInTheDocument();
  });
});

describe('Progress views: Overview, Runs and Records (NAV-012)', () => {
  const tabs = () => screen.getByRole('tablist', { name: 'Progress views' });

  it('is a tab list with the selected view in the hash; arrow keys move and select', async () => {
    renderApp('progress');
    const overview = within(tabs()).getByRole('tab', { name: 'Overview' });
    expect(overview).toHaveAttribute('aria-selected', 'true');
    expect(overview).toHaveAttribute('tabindex', '0');
    expect(within(tabs()).getByRole('tab', { name: 'Runs' })).toHaveAttribute('tabindex', '-1');
    expect(screen.getByRole('tabpanel', { name: 'Overview' })).toBeInTheDocument();

    overview.focus();
    await act(async () => {
      fireEvent.keyDown(overview, { key: 'ArrowRight' });
    });
    await waitFor(() => expect(window.location.hash).toBe('#progress/runs'));
    const runs = within(tabs()).getByRole('tab', { name: 'Runs' });
    await waitFor(() => expect(runs).toHaveAttribute('aria-selected', 'true'));
    // Focus stays on the tab list, not on the new panel.
    expect(runs).toHaveFocus();
    expect(await screen.findByRole('tabpanel', { name: 'Runs' })).toBeInTheDocument();
    expect(card('Recent activities')).toBeInTheDocument();

    await act(async () => {
      fireEvent.keyDown(runs, { key: 'End' });
    });
    await waitFor(() => expect(window.location.hash).toBe('#progress/records'));
    // The hash changes first; React re-renders on the hashchange event.
    await waitFor(() =>
      expect(within(tabs()).getByRole('tab', { name: 'Records' })).toHaveAttribute(
        'aria-selected',
        'true',
      ),
    );
    expect(within(tabs()).getByRole('tab', { name: 'Records' })).toHaveFocus();
    expect(await screen.findByRole('tabpanel', { name: 'Records' })).toBeInTheDocument();
    expect(card('Personal records')).toBeInTheDocument();

    await act(async () => {
      fireEvent.keyDown(within(tabs()).getByRole('tab', { name: 'Records' }), {
        key: 'ArrowRight',
      });
    });
    await waitFor(() => expect(window.location.hash).toBe('#progress'));
  });

  it('clicking a tab selects it; old links open the right view', async () => {
    renderApp('records');
    expect(window.location.hash).toBe('#progress/records');
    expect(within(tabs()).getByRole('tab', { name: 'Records' })).toHaveAttribute(
      'aria-selected',
      'true',
    );
    fireEvent.click(within(tabs()).getByRole('tab', { name: 'Runs' }));
    await waitFor(() => expect(window.location.hash).toBe('#progress/runs'));
  });

  it('a run name opens the run page with its summary; Back to Runs returns', async () => {
    renderApp('progress/runs');
    const link = await within(card('Recent activities')).findByRole('link', {
      name: 'Morning Run',
    });
    expect(link).toHaveAttribute('href', '#progress/runs/demo-1');
    await go('progress/runs/demo-1');
    expect(
      await screen.findByRole('heading', { level: 2, name: 'Morning Run' }),
    ).toBeInTheDocument();
    expect(screen.queryByRole('tablist')).toBeNull();
    expect(screen.getByText('10.0 km')).toBeInTheDocument();
    expect(screen.getByText('150 bpm')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'View on Strava' })).toHaveAttribute(
      'href',
      'https://www.strava.com/activities/demo-1',
    );
    expect(screen.getByRole('link', { name: '‹ Back to Runs' })).toHaveAttribute(
      'href',
      '#progress/runs',
    );
    expect(mockApi.activity).toHaveBeenCalledWith('demo-1', true);
  });

  it('an old #runs-<id> link opens the run; an unknown run says so', async () => {
    mockApi.activity.mockRejectedValue(apiError(404, 'Activity "nope" not found'));
    renderApp('runs-nope');
    expect(window.location.hash).toBe('#progress/runs/nope');
    expect(await screen.findByText('There is no run with the id “nope”.')).toBeInTheDocument();
  });

  it('race confirm/reject and shoe limits still work from Records', async () => {
    const half = {
      activityId: 'demo-race-half',
      date: '2026-06-28',
      startDate: '2026-06-28T00:00:00.000Z',
      name: 'City Half Marathon',
      source: 'manual',
      sportType: 'run',
      distance: 21097.5,
      movingTime: 5760,
      elapsedTime: 5765,
      vdot: 47.3,
      score: 0.95,
      isRace: true,
      detectedIsRace: true,
      decidedBy: 'scorer',
      reasons: ['Distance 21.10 km is within 2% of a half marathon'],
      detectedAt: '2026-07-09T00:00:00Z',
      distanceLabel: 'half marathon',
    };
    mockApi.races.mockResolvedValue({ races: [half], candidates: [], demo: false });
    mockApi.raceVerdict.mockResolvedValue({ race: half, saved: true });
    renderApp('progress/records');
    fireEvent.click(screen.getByRole('button', { name: 'My data' }));
    const reject = await within(card('Races')).findByRole('button', {
      name: 'Not a race: City Half Marathon',
    });
    fireEvent.click(reject);
    await waitFor(() =>
      expect(mockApi.raceVerdict).toHaveBeenCalledWith('demo-race-half', 'rejected'),
    );
    // Each shoe's bar runs to its retirement limit.
    const bars = await within(card('Shoes')).findAllByRole('progressbar');
    expect(bars[0]).toHaveAttribute('aria-valuemax', '700');
  });
});
