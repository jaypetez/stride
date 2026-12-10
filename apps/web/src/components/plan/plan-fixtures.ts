import {
  buildDanielsPlan,
  buildPlanSkeleton,
  type PlanView,
  planSessions,
  planView,
} from '@stride/core/coach';
import { AthleteProfile, type PlanProgress, type TrainingPlan } from '@stride/schemas';

/**
 * Test fixtures: real plans and plan views built by core, as `GET /plan`
 * returns them. A 12-week Daniels 10k season from Monday 2026-06-15 to the race
 * on 2026-09-06, viewed on Thursday 2026-07-09 (week 4), with week 1's
 * sessions done; and a legacy plan (no steps, no Daniels phase).
 */
export const AS_OF = '2026-07-09T00:00:00Z';

export function danielsPlan(): TrainingPlan {
  return buildDanielsPlan({
    goal: { distance: '10k', name: '10k', date: '2026-09-06' },
    vdot: 48,
    recentWeeklyKm: 45,
    startDate: '2026-06-15',
    weeks: 12,
    asOf: AS_OF,
    planId: 'web-test',
  }).plan;
}

/** Week 1's sessions completed at their planned distance. */
export function weekOneDone(plan: TrainingPlan): PlanProgress {
  return {
    planId: plan.id,
    updatedAt: AS_OF,
    overrides: [],
    entries: planSessions(plan)
      .filter((s) => s.date < '2026-06-22')
      .map((s) => ({
        key: s.key,
        date: s.date,
        index: s.index,
        status: 'completed' as const,
        activityId: `a-${s.key}`,
        actualDistanceM: s.session.targetDistanceM ?? 8000,
        source: 'matcher' as const,
      })),
  };
}

export function danielsView(): PlanView {
  const plan = danielsPlan();
  return planView(plan, weekOneDone(plan), AS_OF);
}

export function legacyPlan(): TrainingPlan {
  const plan = buildPlanSkeleton({
    profile: AthleteProfile.parse({}),
    goal: { distance: '10k', name: '10k' },
    weeks: 3,
    startDate: '2026-07-06',
    planId: 'legacy',
    createdAt: AS_OF,
  });
  for (const w of plan.weeks) {
    delete w.danielsPhase;
    for (const d of w.days) for (const s of d.sessions) delete s.steps;
  }
  return plan;
}

export function legacyView(): PlanView {
  return planView(legacyPlan(), undefined, AS_OF);
}
