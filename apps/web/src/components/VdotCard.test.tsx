import { vdotHistory } from '@stride/core/science';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { VdotCard } from './VdotCard';

const { mockApi } = vi.hoisted(() => ({ mockApi: { vdot: vi.fn() } }));
vi.mock('../api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../api')>()),
  api: mockApi,
}));

const RACE = {
  activityId: 'parkrun',
  date: '2026-06-13',
  distance: 5000,
  movingTime: 1230,
  vdot: 48.4,
  isRace: true,
};
const GOAL = { distanceM: 10_000, date: '2026-09-06', goalTimeSec: 2520, name: '10k' };

function renderCard() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <VdotCard demo={false} />
    </QueryClientProvider>,
  );
}

beforeEach(() => vi.clearAllMocks());

/** Histories come from the real core function, as `GET /vdot` returns them. */
describe('VdotCard (PLAN-045)', () => {
  it('shows the predicted goal time as an estimate, the VDOT and what the goal needs', async () => {
    const history = vdotHistory({
      asOf: '2026-07-09',
      races: [RACE],
      goal: GOAL,
      prediction: { medianSec: 2589, lowSec: 2418, highSec: 2773 },
    });
    mockApi.vdot.mockResolvedValue({ ...history, units: 'imperial' });
    renderCard();
    expect(await screen.findByText('Predicted 10k')).toBeInTheDocument();
    expect(screen.getByText('43:09')).toBeInTheDocument();
    expect(screen.getByText('80% 40:18–46:13 · estimate')).toBeInTheDocument();
    expect(screen.getByText('48.4')).toBeInTheDocument();
    expect(
      screen.getByText(`goal 42:00 needs ${history.goal?.vdot?.toFixed(1)}`),
    ).toBeInTheDocument();
    expect(mockApi.vdot).toHaveBeenCalledWith(false);
    // The races behind it, in the runner's units. The chart is loaded on its own, which takes over a second on a busy
    // machine.
    expect(
      await screen.findByText(/Race 3\.1 mi in 20:30/, undefined, { timeout: 15_000 }),
    ).toBeInTheDocument();
  });

  it('without a goal, shows the VDOT and no predicted time', async () => {
    mockApi.vdot.mockResolvedValue({
      ...vdotHistory({ asOf: '2026-07-09', races: [RACE] }),
      units: 'metric',
    });
    renderCard();
    expect(await screen.findByText('Current VDOT')).toBeInTheDocument();
    expect(screen.queryByText(/Predicted|estimate|needs/)).toBeNull();
  });

  it("with no history, gives core's reason instead of numbers", async () => {
    const empty = vdotHistory({ asOf: '2026-07-09', races: [] });
    expect(empty.reason).toBeTruthy();
    mockApi.vdot.mockResolvedValue({ ...empty, units: 'metric' });
    renderCard();
    expect(await screen.findByText(String(empty.reason))).toBeInTheDocument();
    expect(screen.queryByText('Current VDOT')).toBeNull();
  });

  it('says when the API cannot be reached', async () => {
    mockApi.vdot.mockRejectedValue(new Error('offline'));
    renderCard();
    expect(await screen.findByText('API unavailable.')).toBeInTheDocument();
  });
});
