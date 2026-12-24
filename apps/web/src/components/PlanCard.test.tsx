import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen } from '@testing-library/react';
import { DetailedError } from 'hono/client';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { NO_PLAN_TEXT, NO_SEED_TEXT, PlanCard } from './PlanCard';
import { AS_OF, danielsPlan, danielsView, legacyPlan, legacyView } from './plan/plan-fixtures';

const { mockApi, planResult } = vi.hoisted(() => {
  const planResult = (overrides: Record<string, unknown> = {}) => ({
    plan: {
      id: 'b1',
      createdAt: '2026-07-09T00:00:00Z',
      kind: 'build',
      goal: { distance: '10k' },
      startDate: '2026-07-13',
      summary: 'Fitness build, 8 weeks: base → build.',
      weeks: [],
    },
    validation: { valid: true, violations: [], repaired: false },
    disclaimer: 'Not medical advice.',
    flags: [],
    seed: { weeklyMinutes: 192, longestRunMin: 74.6, vdot: 45, runCount: 12 },
    ...overrides,
  });
  return { mockApi: { plan: vi.fn(), storedPlan: vi.fn() }, planResult };
});

vi.mock('../api', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../api')>()),
  api: mockApi,
}));

/** The 404 `GET /plan` answers when no plan is saved. */
function notFound() {
  return new DetailedError('404 Error', {
    statusCode: 404,
    detail: { data: { error: 'No saved plan', requestId: 'req-1' }, statusText: 'Not Found' },
  });
}

/** `GET /plan` for a saved plan: the plan's fields, progress, the plan view and the disclaimer. */
function stored(plan = danielsPlan(), visuals = danielsView()) {
  return {
    ...plan,
    progress: { planId: plan.id, asOf: AS_OF.slice(0, 10) },
    visuals,
    disclaimer: 'Not medical advice.',
  };
}

function renderCard(demo = true) {
  const client = new QueryClient({ defaultOptions: { mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <PlanCard demo={demo} note="" />
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  mockApi.plan.mockResolvedValue(planResult());
  mockApi.storedPlan.mockRejectedValue(notFound());
});

describe('PlanCard Race | Build fitness toggle (MVP-026)', () => {
  it('starts on Race, with the toggle state exposed via aria-pressed', () => {
    renderCard();
    expect(screen.getByRole('group', { name: 'Plan type' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Race' })).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('button', { name: 'Build fitness' })).toHaveAttribute(
      'aria-pressed',
      'false',
    );
    expect(screen.getByRole('combobox', { name: 'Race' })).toBeInTheDocument();
  });

  it('build mode hides the race picker and sends kind build with the weeks', async () => {
    renderCard();
    fireEvent.click(screen.getByRole('button', { name: 'Build fitness' }));
    expect(screen.getByRole('button', { name: 'Build fitness' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    expect(screen.queryByRole('combobox', { name: 'Race' })).not.toBeInTheDocument();
    const weeks = screen.getByRole('spinbutton', { name: 'Weeks' });
    expect(weeks).toHaveAttribute('min', '4');
    expect(weeks).toHaveAttribute('max', '16');
    fireEvent.change(weeks, { target: { value: '10' } });
    fireEvent.click(screen.getByRole('button', { name: 'Generate build plan' }));

    expect(
      await screen.findByText('Based on your last 4 weeks: 3.2 h/week, longest run 75 min.'),
    ).toBeInTheDocument();
    expect(mockApi.plan).toHaveBeenCalledWith({
      demo: true,
      kind: 'build',
      weeks: 10,
      note: undefined,
    });
  });

  it('shows the gentle-default line when the plan had no seed', async () => {
    mockApi.plan.mockResolvedValue(planResult({ seed: undefined }));
    renderCard();
    fireEvent.click(screen.getByRole('button', { name: 'Build fitness' }));
    fireEvent.click(screen.getByRole('button', { name: 'Generate build plan' }));
    expect(await screen.findByText(NO_SEED_TEXT)).toBeInTheDocument();
  });

  it('rejects build weeks outside 4–16 without calling the API', () => {
    renderCard();
    fireEvent.click(screen.getByRole('button', { name: 'Build fitness' }));
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Weeks' }), {
      target: { value: '20' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Generate build plan' }));
    expect(screen.getByRole('alert')).toHaveTextContent(
      'Weeks must be a whole number from 4 to 16.',
    );
    expect(mockApi.plan).not.toHaveBeenCalled();
  });

  it('race plans show no seed line', async () => {
    mockApi.plan.mockResolvedValue(
      planResult({
        plan: {
          id: 'r1',
          createdAt: '2026-07-09T00:00:00Z',
          goal: { distance: '10k' },
          startDate: '2026-07-13',
          summary: 'Race plan',
          weeks: [],
        },
      }),
    );
    renderCard();
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));
    expect(await screen.findByText('Race plan')).toBeInTheDocument();
    expect(screen.queryByText(/Based on your last 4 weeks/)).not.toBeInTheDocument();
    expect(mockApi.plan).toHaveBeenCalledWith({
      demo: true,
      race: '10k',
      weeks: 8,
      note: undefined,
    });
  });
});

describe('PlanCard "Add to calendar" (RACE-025)', () => {
  const week = {
    weekNumber: 1,
    phase: 'base',
    focus: 'Aerobic base',
    days: [
      {
        day: 2,
        date: '2026-07-14',
        sessions: [
          {
            type: 'easy',
            title: 'Easy run (40 min)',
            description: 'Conversational, aerobic pace.',
            date: '2026-07-14',
            targetPaceSecPerKm: 400,
            rationale: 'Build the base.',
          },
        ],
      },
    ],
  };

  it('offers a .ics download of the plan on screen', async () => {
    mockApi.plan.mockResolvedValue(
      planResult({
        plan: {
          id: 'r1',
          createdAt: '2026-07-09T00:00:00Z',
          goal: { distance: '10k', name: '10k' },
          startDate: '2026-07-13',
          summary: 'Race plan',
          weeks: [week],
        },
      }),
    );
    renderCard();
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));
    const link = await screen.findByRole('link', { name: 'Add to calendar' });
    expect(link).toHaveAttribute('download', 'stride-plan.ics');
    const href = link.getAttribute('href') ?? '';
    expect(href.startsWith('data:text/calendar;charset=utf-8,')).toBe(true);
    const ics = decodeURIComponent(href.slice(href.indexOf(',') + 1));
    expect(ics.startsWith('BEGIN:VCALENDAR\r\n')).toBe(true);
    expect(ics).toContain('UID:r1-20260714-1@stride');
    expect(ics).toContain('DTSTART;VALUE=DATE:20260714');
    expect(ics).toContain('SUMMARY:Easy run (40 min)');
    expect(ics).toContain('DTSTAMP:20260709T000000Z');
  });

  it('offers no download for a plan that failed the guardrails', async () => {
    mockApi.plan.mockResolvedValue(
      planResult({
        validation: { valid: false, violations: [{ rule: 'ramp', message: 'too fast' }] },
      }),
    );
    renderCard();
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));
    expect(await screen.findByText('Guardrail issues: 1')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Add to calendar' })).not.toBeInTheDocument();
  });
});

describe('PlanCard saved plan and plan view (PLAN-043)', () => {
  it('invites generation when no plan is saved', async () => {
    renderCard(false);
    expect(await screen.findByText(NO_PLAN_TEXT)).toBeInTheDocument();
    expect(mockApi.storedPlan).toHaveBeenCalledWith(false);
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });

  it('loads the saved plan on mount: week table, strip, week detail on today, caps', async () => {
    const view = danielsView();
    mockApi.storedPlan.mockResolvedValue(stored());
    const { container } = renderCard();
    const rows = await screen.findAllByRole('row');
    // Header + one row per week (the accessible data layer).
    expect(rows).toHaveLength(13);
    expect(screen.getByRole('table')).toHaveAccessibleName(view.summary);
    expect(container.querySelector('tbody tr[aria-current="true"] th')).toHaveTextContent('4');
    // The lazy season strip, named by the computed sentence.
    expect(
      await screen.findByRole('img', { name: `Season strip. ${view.summary}` }, { timeout: 5000 }),
    ).toBeInTheDocument();
    // Week detail opens on today's week, with the today marker.
    expect(screen.getByRole('list', { name: 'Week 4, day by day' })).toBeInTheDocument();
    expect(container.querySelector('.today-marker')).toHaveTextContent('Today');
    expect(screen.getByText('Intensity vs caps')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Why this pace?' })).toHaveAttribute(
      'href',
      expect.stringMatching(/docs\/science\/daniels\.md#paces$/),
    );
    expect(screen.getByRole('link', { name: 'Add to calendar' })).toBeInTheDocument();
    expect(screen.getByText('Not medical advice.')).toBeInTheDocument();
  });

  it('steps through weeks and jumps back to this week', async () => {
    mockApi.storedPlan.mockResolvedValue(stored());
    renderCard();
    await screen.findByRole('list', { name: 'Week 4, day by day' });
    expect(screen.queryByRole('button', { name: 'This week' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Next week' }));
    expect(screen.getByRole('list', { name: 'Week 5, day by day' })).toBeInTheDocument();
    expect(document.querySelector('.today-marker')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'This week' }));
    expect(screen.getByRole('list', { name: 'Week 4, day by day' })).toBeInTheDocument();
    for (let i = 0; i < 3; i++)
      fireEvent.click(screen.getByRole('button', { name: 'Previous week' }));
    expect(screen.getByRole('list', { name: 'Week 1, day by day' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Previous week' })).toBeDisabled();
  });

  it('marks a re-planned plan with its revision, day and reason (PLAN-031)', async () => {
    const plan = {
      ...danielsPlan(),
      revision: 2,
      replannedFrom: '2026-07-09',
      replanReason: 'Missed a week sick',
    };
    mockApi.storedPlan.mockResolvedValue(stored(plan));
    const { container } = renderCard();
    await screen.findAllByRole('row');
    expect(container.querySelector('.replan-note')).toHaveTextContent(
      'Re-planned · revision 2 from Jul 9: Missed a week sick',
    );
  });

  it('shows no re-plan note for a plan as built', async () => {
    mockApi.storedPlan.mockResolvedValue(stored());
    const { container } = renderCard();
    await screen.findAllByRole('row');
    expect(container.querySelector('.replan-note')).toBeNull();
  });

  it('renders a plan saved by the legacy planner (no steps, no Daniels phase)', async () => {
    mockApi.storedPlan.mockResolvedValue(stored(legacyPlan(), legacyView()));
    const { container } = renderCard();
    expect(await screen.findAllByRole('row')).toHaveLength(4);
    expect(container.querySelectorAll('svg.workout-glyph')).toHaveLength(0);
    expect(container.querySelector('.plate-label')).toHaveTextContent(/^Week 1 · /);
  });

  it('sends the goal time and availability with a race plan', async () => {
    renderCard();
    fireEvent.change(screen.getByRole('textbox', { name: 'Goal time' }), {
      target: { value: '41:00' },
    });
    fireEvent.change(screen.getByRole('combobox', { name: 'Run days' }), {
      target: { value: '4' },
    });
    fireEvent.change(screen.getByRole('combobox', { name: 'Long-run day' }), {
      target: { value: '6' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));
    await screen.findByText('Fitness build, 8 weeks: base → build.');
    expect(mockApi.plan).toHaveBeenCalledWith({
      demo: true,
      race: '10k',
      weeks: 8,
      note: undefined,
      goalTimeSec: 2460,
      preferences: { runDaysPerWeek: 4, longRunDay: 6 },
    });
  });

  it('rejects a malformed goal time without calling the API', () => {
    renderCard();
    fireEvent.change(screen.getByRole('textbox', { name: 'Goal time' }), {
      target: { value: 'fast' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Generate plan' }));
    expect(screen.getByRole('alert')).toHaveTextContent('Goal time must be h:mm:ss or mm:ss');
    expect(screen.getByRole('textbox', { name: 'Goal time' })).toHaveAttribute(
      'aria-invalid',
      'true',
    );
    expect(mockApi.plan).not.toHaveBeenCalled();
  });

  it('a safety stop says that nothing was saved, and claims no guardrail pass (#1060)', async () => {
    mockApi.plan.mockResolvedValue(
      planResult({ halted: true, saved: false, flags: ['Stop exercising and seek advice.'] }),
    );
    renderCard(false);
    fireEvent.click(await screen.findByRole('button', { name: 'Generate plan' }));
    expect(await screen.findByText(/Nothing was saved: a plan and goal/)).toBeInTheDocument();
    expect(screen.getByText(/Stop exercising and seek advice/)).toBeInTheDocument();
    expect(screen.queryByText(/Passes all guardrails/)).not.toBeInTheDocument();
  });

  it('a generated plan replaces the saved one on screen', async () => {
    mockApi.storedPlan.mockResolvedValue(stored());
    renderCard();
    expect(await screen.findAllByRole('row')).toHaveLength(13);
    fireEvent.click(screen.getByRole('button', { name: 'Build fitness' }));
    fireEvent.click(screen.getByRole('button', { name: 'Generate build plan' }));
    expect(await screen.findByText(/Based on your last 4 weeks/)).toBeInTheDocument();
    // The mocked build plan has no weeks: only the header row is left.
    expect(screen.getAllByRole('row')).toHaveLength(1);
  });
});
