/** #1223: the names a short long run has on the screens, in the calendar, the week review and the edit preview. */
import { AthleteProfile, type TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  asEasyRun,
  EXTRA_LONG_RUN_STOP,
  editPlan,
  planAsShown,
  planToIcs,
  planWeekFacts,
  raceWeekView,
  SHORT_LONG_RUN_WHY,
  weekReview,
} from '../src/coach/index';
import { REVIEW_PLAN, reviewProgress, SHORT_LONG_PLAN } from './run-fixtures';

const SUNDAY = '2026-07-05';
const sunday = (p: TrainingPlan) => p.weeks[0]?.days.find((d) => d.date === SUNDAY)?.sessions[0];
const over = (patch: object): TrainingPlan => ({
  ...SHORT_LONG_PLAN,
  weeks: SHORT_LONG_PLAN.weeks.map((w) => ({
    ...w,
    days: w.days.map((d) => ({
      ...d,
      sessions: d.sessions.map((s) => (s.type === 'long' ? { ...s, ...patch } : s)),
    })),
  })),
});

describe('planAsShown', () => {
  it('names it an easy run with the same numbers and says why', () => {
    expect(sunday(planAsShown(SHORT_LONG_PLAN))).toEqual({
      ...sunday(SHORT_LONG_PLAN),
      type: 'easy',
      title: 'Easy run (20 min)',
      description: '20 min at a conversational, aerobic pace.',
      rationale: SHORT_LONG_RUN_WHY,
    });
  });

  it('keeps the name of a run that is done, a longer long run, and one with steps', () => {
    for (const status of ['completed', 'partial'] as const) {
      const done = reviewProgress({ [SUNDAY]: status });
      expect(planAsShown(SHORT_LONG_PLAN, done)).toBe(SHORT_LONG_PLAN);
      expect(planAsShown(SHORT_LONG_PLAN, { ...done, planId: 'x' })).not.toBe(SHORT_LONG_PLAN);
    }
    expect(sunday(planAsShown(SHORT_LONG_PLAN, reviewProgress({ [SUNDAY]: 'missed' })))?.type).toBe(
      'easy',
    );
    for (const patch of [
      { steps: [{ kind: 'steady', intensity: 'E', durationSec: 1200 }] },
      { label: 'M' },
      { rationale: EXTRA_LONG_RUN_STOP },
      { targetDurationSec: undefined },
    ]) {
      const plan = over(patch);
      expect(planAsShown(plan), JSON.stringify(patch)).toBe(plan);
    }
    expect(planAsShown(REVIEW_PLAN)).toBe(REVIEW_PLAN);
  });

  it('keeps a reason of its own', () => {
    const s = { ...(sunday(SHORT_LONG_PLAN) as object), rationale: 'Shorter after your break.' };
    expect(asEasyRun(s as Parameters<typeof asEasyRun>[0]).rationale).toBe(
      'Shorter after your break.',
    );
  });
});

describe('everywhere the plan is told', () => {
  const missed = reviewProgress({ [SUNDAY]: 'missed' });
  const done = reviewProgress({ [SUNDAY]: 'completed' });

  it('calendar, race week, coach facts and week review', () => {
    const ics = (progress: typeof done | null) => planToIcs(SHORT_LONG_PLAN, { progress });
    expect(ics(null)).toContain('Easy run (20 min)');
    expect(ics(null)).not.toContain('Long run');
    expect(ics(done)).toContain('Long run (20 min)');

    const at = (progress: typeof done | null) =>
      raceWeekView({
        raceDate: '2026-07-12',
        asOf: SUNDAY,
        plan: SHORT_LONG_PLAN,
        progress,
        edits: [],
      }).days[0]?.sessions[0];
    expect(at(null)).toMatchObject({ type: 'easy', title: 'Easy run (20 min)' });
    expect(at(done)).toMatchObject({ type: 'long', title: 'Long run (20 min)' });

    const week = SHORT_LONG_PLAN.weeks[0];
    if (!week) throw new Error('no week');
    const titles = (progress?: typeof done) =>
      planWeekFacts(SHORT_LONG_PLAN, week, progress).days.flatMap((d) =>
        d.sessions.map((s) => s.title),
      );
    expect(titles()).toContain('Easy run (20 min)');
    expect(titles(done)).toContain('Long run (20 min)');

    const review = JSON.stringify(
      weekReview({
        weekStart: '2026-06-29',
        asOf: '2026-07-06',
        plan: SHORT_LONG_PLAN,
        progress: missed,
        activities: [],
      }),
    );
    expect(review).not.toMatch(/long run/i);
  });

  it('the preview of an edit', () => {
    const r = editPlan(
      SHORT_LONG_PLAN,
      reviewProgress({}),
      { kind: 'skip', date: SUNDAY },
      { asOf: '2026-07-04', runs: [], profile: AthleteProfile.parse({}) },
    );
    expect(r.summary.toLowerCase()).toContain('easy run');
    expect(r.summary.toLowerCase()).not.toContain('long run');
  });
});
