import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { DEMO_VERDICT_NOTE, RacesCard } from './RacesCard';

const { mockApi, race } = vi.hoisted(() => {
  const race = (overrides: Record<string, unknown> = {}) => ({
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
    reasons: [
      'Name suggests a race (marathon, half)',
      'Distance 21.10 km is within 2% of a half marathon',
    ],
    detectedAt: '2026-07-09T00:00:00Z',
    distanceLabel: 'half marathon',
    ...overrides,
  });
  return { mockApi: { races: vi.fn(), raceVerdict: vi.fn() }, race };
});

vi.mock('../api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../api')>()),
  api: mockApi,
}));

/** Stands in for the Personal records card, which shares the Records tab. */
function RecordsProbe({ load }: { load: () => Promise<unknown> }) {
  useQuery({ queryKey: ['prs', false], queryFn: load });
  return null;
}

function renderCard(demo: boolean, loadRecords?: () => Promise<unknown>) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <RacesCard demo={demo} />
      {loadRecords && <RecordsProbe load={loadRecords} />}
    </QueryClientProvider>,
  );
}

const parkrun = race({
  activityId: 'demo-race-parkrun',
  date: '2026-06-13',
  name: 'Saturday parkrun',
  distance: 5000,
  movingTime: 1230,
  vdot: 48.4,
  distanceLabel: '5k',
  reasons: ['Name suggests a race (parkrun)'],
});
const candidate = race({
  activityId: 'demo-hist-41',
  date: '2026-07-05',
  name: 'Long Run',
  distance: 16000,
  movingTime: 5400,
  vdot: 35.6,
  score: 0.35,
  isRace: false,
  detectedIsRace: false,
  distanceLabel: '10 mile',
  reasons: ['Weekend-morning start (Sun 08:00)'],
});

beforeEach(() => {
  vi.clearAllMocks();
  mockApi.races.mockResolvedValue({
    races: [race(), parkrun],
    candidates: [candidate],
    demo: true,
  });
});

describe('RacesCard (RACE-012)', () => {
  it('renders the race timeline with distance badges, finish time, VDOT and medal art', async () => {
    const { container } = renderCard(true);
    const timeline = await screen.findByRole('list', { name: 'Race timeline' });
    const items = Array.from(timeline.querySelectorAll(':scope > li'));
    expect(items).toHaveLength(2);
    const half = items[0] as HTMLElement;
    expect(within(half).getByRole('heading', { name: 'City Half Marathon' })).toBeInTheDocument();
    expect(within(half).getByText('half marathon')).toBeInTheDocument();
    expect(half).toHaveTextContent('Finish time 1:36:00');
    expect(within(half).getByText('VDOT 47.3')).toBeInTheDocument();
    expect(within(half).getByText('Detected')).toBeInTheDocument();
    expect(within(items[1] as HTMLElement).getByText('5k')).toBeInTheDocument();
    // Medal art on every race in the timeline (decorative: the status chip says it).
    expect(timeline.querySelectorAll('img.race-medal')).toHaveLength(2);
    expect(container.querySelector('img.race-medal')).toHaveAttribute('alt', '');
    expect(mockApi.races).toHaveBeenCalledWith(true);
  });

  it('shows the reasons in an accessible disclosure', async () => {
    renderCard(true);
    const timeline = await screen.findByRole('list', { name: 'Race timeline' });
    const [summary] = within(timeline).getAllByText(/Why we think this was a race/, {
      selector: 'summary',
    });
    const details = summary.closest('details') as HTMLDetailsElement;
    expect(details.open).toBe(false);
    expect(within(details).getByText('Name suggests a race (marathon, half)')).toBeInTheDocument();
    expect(summary).toHaveTextContent('confidence 95%');
  });

  it('lists near-miss candidates in a collapsed "Possible races" disclosure without medals', async () => {
    renderCard(true);
    const summary = await screen.findByText('Possible races (1)');
    const details = summary.closest('details') as HTMLDetailsElement;
    expect(details.open).toBe(false);
    const list = within(details).getByRole('list', { name: 'Possible races' });
    expect(within(list).getByRole('heading', { name: 'Long Run' })).toBeInTheDocument();
    expect(within(list).getByText('Possible')).toBeInTheDocument();
    expect(list.querySelector('img.race-medal')).toBeNull();
  });

  it('demo: confirm/reject are disabled and explained, and nothing is sent', async () => {
    renderCard(true);
    await screen.findByRole('list', { name: 'Race timeline' });
    expect(screen.getByText(DEMO_VERDICT_NOTE)).toBeInTheDocument();
    const confirm = screen.getByRole('button', { name: 'Confirm race: City Half Marathon' });
    expect(confirm).toBeDisabled();
    expect(confirm).toHaveAccessibleDescription(DEMO_VERDICT_NOTE);
    expect(screen.getByRole('button', { name: 'Not a race: City Half Marathon' })).toBeDisabled();
    fireEvent.click(confirm);
    expect(mockApi.raceVerdict).not.toHaveBeenCalled();
  });

  it('live: confirm and reject send the verdict and refresh the list', async () => {
    mockApi.races.mockResolvedValue({ races: [race()], candidates: [candidate], demo: false });
    mockApi.raceVerdict.mockResolvedValue({ race: race(), saved: true });
    renderCard(false);
    await screen.findByRole('list', { name: 'Race timeline' });
    expect(screen.queryByText(DEMO_VERDICT_NOTE)).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Confirm race: Long Run' }));
    await waitFor(() =>
      expect(mockApi.raceVerdict).toHaveBeenCalledWith('demo-hist-41', 'confirmed'),
    );
    await waitFor(() => expect(mockApi.races).toHaveBeenCalledTimes(2));
    fireEvent.click(screen.getByRole('button', { name: 'Not a race: City Half Marathon' }));
    await waitFor(() =>
      expect(mockApi.raceVerdict).toHaveBeenCalledWith('demo-race-half', 'rejected'),
    );
  });

  it('live: a verdict also refreshes the personal records on the same tab (#1017)', async () => {
    mockApi.races.mockResolvedValue({ races: [race()], candidates: [], demo: false });
    mockApi.raceVerdict.mockResolvedValue({ race: race(), saved: true });
    const loadRecords = vi.fn().mockResolvedValue({ records: [] });
    renderCard(false, loadRecords);
    fireEvent.click(await screen.findByRole('button', { name: 'Not a race: City Half Marathon' }));
    await waitFor(() => expect(loadRecords).toHaveBeenCalledTimes(2));
  });

  it('reflects a user verdict with aria-pressed and a status chip', async () => {
    mockApi.races.mockResolvedValue({
      races: [race({ decidedBy: 'user', override: 'confirmed' })],
      candidates: [],
      demo: false,
    });
    renderCard(false);
    await screen.findByText('You confirmed');
    expect(
      screen.getByRole('button', { name: 'Confirm race: City Half Marathon' }),
    ).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('button', { name: 'Not a race: City Half Marathon' })).toHaveAttribute(
      'aria-pressed',
      'false',
    );
    expect(screen.queryByText(/Possible races/)).toBeNull();
  });

  it('keeps a View on Strava link for Strava races only', async () => {
    mockApi.races.mockResolvedValue({
      races: [race({ activityId: '987654', source: 'strava' }), parkrun],
      candidates: [],
      demo: false,
    });
    renderCard(false);
    const link = await screen.findByRole('link', { name: 'View on Strava' });
    expect(link).toHaveAttribute('href', 'https://www.strava.com/activities/987654');
    expect(screen.getAllByRole('link', { name: 'View on Strava' })).toHaveLength(1);
  });

  it('shows an empty state when nothing was detected', async () => {
    mockApi.races.mockResolvedValue({ races: [], candidates: [], demo: false });
    renderCard(false);
    expect(await screen.findByText('No races detected yet.')).toBeInTheDocument();
  });

  it('shows the API error message when the list fails', async () => {
    mockApi.races.mockRejectedValue(new Error('boom'));
    renderCard(true);
    expect(await screen.findByText('API unavailable.')).toBeInTheDocument();
  });
});
