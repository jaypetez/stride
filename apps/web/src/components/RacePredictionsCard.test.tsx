import { assessGoal, predictRaces } from '@stride/core/science';
import { AthleteProfile, RaceGoal } from '@stride/schemas';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { GoalGauge } from './GoalGauge';
import { RacePredictionsCard } from './RacePredictionsCard';

const { mockApi } = vi.hoisted(() => ({ mockApi: { predictions: vi.fn() } }));
vi.mock('../api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../api')>()),
  api: mockApi,
}));

const HALF = {
  activityId: 'demo-race-half',
  date: '2026-06-28',
  name: 'City Half Marathon',
  distance: 21_097.5,
  movingTime: 5760,
  vdot: 47.3,
  isRace: true,
};

/** A view built by the real core functions, as GET /predictions returns it. */
function view(goalTimeSec?: number) {
  const predictions = predictRaces({
    profile: AthleteProfile.parse({}),
    raceResults: [HALF],
    asOfDate: '2026-07-09',
  });
  const goal = RaceGoal.parse({
    distance: '10k',
    name: '10k',
    ...(goalTimeSec ? { goalTimeSec } : {}),
  });
  return { ...predictions, goal, assessment: assessGoal(goal, predictions) };
}

function renderCard() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <RacePredictionsCard demo />
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  vi.clearAllMocks();
});

describe('RacePredictionsCard', () => {
  it('shows the fused estimate, its 80% range and both models per distance, the source and the goal rating', async () => {
    mockApi.predictions.mockResolvedValue(view(2520));
    renderCard();
    const table = await screen.findByRole('table');
    const rows = within(table).getAllByRole('row');
    expect(rows).toHaveLength(5);
    expect(within(rows[2]).getByText('43:20')).toBeInTheDocument();
    expect(within(rows[2]).getByText('43:31')).toBeInTheDocument();
    // PLAN-005: the fused median and its 80% band lead the row.
    expect(within(rows[2]).getByText('43:25')).toBeInTheDocument();
    expect(within(rows[2]).getByText('40:33–46:30')).toBeInTheDocument();
    expect(within(rows[0]).getByText('80% range')).toBeInTheDocument();
    expect(screen.getByText(/City Half Marathon on 2026-06-28/)).toBeInTheDocument();
    expect(screen.getByText('stretch')).toBeInTheDocument();
    expect(screen.getByText('Estimate', { selector: '.tag' })).toBeInTheDocument();
  });

  it('the gauge has a text alternative naming the rating and the numbers', async () => {
    mockApi.predictions.mockResolvedValue(view(2520));
    renderCard();
    const gauge = await screen.findByRole('img', { name: /Goal feasibility gauge/ });
    expect(gauge).toHaveAccessibleDescription(/rated stretch: it needs VDOT 49.1/);
    expect(gauge.querySelector('.goal-marker')).toHaveAttribute('data-rating', 'stretch');
  });

  it('without a goal time: predictions but an unrated goal (no gauge)', async () => {
    mockApi.predictions.mockResolvedValue(view());
    renderCard();
    expect(await screen.findByText(/no goal time to rate/)).toBeInTheDocument();
    expect(screen.queryByRole('img', { name: /Goal feasibility gauge/ })).not.toBeInTheDocument();
  });

  it('insufficient data: the reason instead of numbers', async () => {
    const empty = predictRaces({ profile: AthleteProfile.parse({}), asOfDate: '2026-07-09' });
    mockApi.predictions.mockResolvedValue({
      ...empty,
      goal: null,
      assessment: assessGoal(null, empty),
    });
    renderCard();
    expect(await screen.findByText(/Not enough data to predict race times/)).toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });
});

describe('GoalGauge', () => {
  it('renders nothing for an unrated goal', () => {
    const { container } = render(
      <GoalGauge assessment={{ estimate: true, rating: null, reason: 'No goal race set.' }} />,
    );
    expect(container).toBeEmptyDOMElement();
  });

  it('describes a goal already within reach', () => {
    render(<GoalGauge assessment={view(2700).assessment} />);
    expect(screen.getByRole('img')).toHaveAccessibleDescription(
      /rated realistic.*already at or faster than the goal/,
    );
  });
});
