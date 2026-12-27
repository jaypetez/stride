/**
 * No run is a few metres long, or less (#1201). In what is left of a small week
 * the long run can be nearly all the running, so its share of the week shrank
 * it round by round to a few metres, or below zero. It is a rest day now.
 *
 * Twin of SmallRunsTest.kt.
 */
import type { RaceGoal, TrainingPlan, WorkoutSuggestion } from '@stride/schemas';
import { PlanPreferences } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildAthletePlan,
  danielsPlanInputs,
  editPlan,
  type PlanEditRequest,
  planDayDate,
  REPLAN_GONE_RUN_M,
  ReplanError,
  replan,
} from '../src/coach/index';
import { addDays } from '../src/science/index';
import { GOALS, history, live, PROFILE, prng, START } from './disruptions.fixtures';

const isRun = (s: WorkoutSuggestion) =>
  s.type !== 'rest' && s.type !== 'race' && s.type !== 'cross_training';

function built(goal: RaceGoal | null, weeks: number, km: number, vdot: number, runDays: number) {
  const preferences = PlanPreferences.parse({ runDaysPerWeek: runDays });
  const inputs = danielsPlanInputs({
    profile: PROFILE,
    runs: history(km),
    asOf: addDays(START, -1),
    currentVdot: { vdot, source: 'race' },
  });
  const race = { ...goal, preferences, date: addDays(START, weeks * 7 - 1) } as RaceGoal;
  return buildAthletePlan(inputs, {
    goal: goal ? race : { distance: '10k', name: '10k', preferences },
    startDate: START,
    weeks,
    asOf: START,
    planId: 'p',
    ...(goal ? {} : { kind: 'build' as const }),
  }).result.plan;
}

/** `plan` re-planned, or null when the rebuilt weeks cannot pass. */
function again(...args: Parameters<typeof replan>): TrainingPlan | null {
  try {
    return replan(...args).plan;
  } catch (e) {
    // One case of this grid (half, 6 weeks, 30 km, 5 days, VDOT 40): its rebuilt taper grows by 0.1 km.
    if (e instanceof ReplanError) return null;
    throw e;
  }
}

/** The runs of `plan` with next to nothing in them. */
const tooShort = (plan: TrainingPlan, label: string) =>
  plan.weeks.flatMap((w) =>
    w.days.flatMap((d) =>
      d.sessions
        .filter(isRun)
        .filter((s) => (s.targetDistanceM ?? 0) < REPLAN_GONE_RUN_M)
        .map((s) => `${label}: ${planDayDate(plan, w, d)} ${s.title} ${s.targetDistanceM} m`),
    ),
  );

/** `plan` with a long run of -5 m in place of the runs of `date`, as a small plan could hold before #1201. */
function withGoneRun(plan: TrainingPlan, date: string): TrainingPlan {
  const cut = { type: 'long' as const, targetDistanceM: -5, targetDurationSec: 1, targetTss: 0 };
  return {
    ...plan,
    weeks: plan.weeks.map((w) => ({
      ...w,
      days: w.days.map((d) =>
        planDayDate(plan, w, d) === date
          ? {
              ...d,
              sessions: d.sessions.map((s) => (isRun(s) ? { ...s, ...cut, steps: undefined } : s)),
            }
          : d,
      ),
    })),
  };
}

describe('plans of 15 to 30 km a week', () => {
  for (const goal of [...GOALS, null]) {
    const name = goal?.distance ?? 'build';
    it(`${name}: no run of a few metres, built or rebuilt`, { timeout: 120_000 }, () => {
      const rnd = prng(1201);
      const pick = <T>(a: readonly T[]) => a[Math.floor(rnd() * a.length)] as T;
      const short: string[] = [];
      let plans = 0;
      for (const km of [15, 18, 22, 26, 30]) {
        for (const runDays of [3, 4, 5, 6, 7]) {
          for (const weeks of [6, 10, 16]) {
            const vdot = pick([32, 40, 48, 55]);
            const plan = built(goal, weeks, km, vdot, runDays);
            const label = `${name} ${weeks} weeks ${km} km ${runDays} days VDOT ${vdot}`;
            short.push(...tooShort(plan, label));
            const asOf = addDays(START, weeks * 7 - 2 - Math.floor(rnd() * (weeks * 7 - 3)));
            const lived = live(plan, km, asOf, pick([0, 3]));
            const opts = {
              asOf,
              profile: PROFILE,
              runs: lived.runs,
              currentVdot: { vdot, source: 'race' as const },
            };
            const edits: PlanEditRequest[] = [
              { kind: 'days', runDaysPerWeek: pick([3, 4, 5, 6, 7]) },
              ...(goal ? [-3, -1, 2, 3, 4, 7] : []).map((n) => ({
                kind: 'goal' as const,
                date: addDays(plan.goal.date as string, n),
              })),
            ];
            const next: [string, TrainingPlan | null][] = [
              ['re-plan', again(plan, lived.progress, opts)],
              ...edits.map((q): [string, TrainingPlan | null] => [
                JSON.stringify(q),
                editPlan(plan, lived.progress, q, opts).plan,
              ]),
            ];
            for (const [words, p] of next) {
              if (!p) continue;
              plans++;
              short.push(...tooShort(p, `${label} as of ${asOf}, ${words}`));
            }
          }
        }
      }
      expect(short).toEqual([]);
      expect(plans).toBeGreaterThan(100);
    });
  }

  it('rests a run of a few metres that is already saved', { timeout: 120_000 }, () => {
    let rested = 0;
    for (const goal of GOALS) {
      for (const runDays of [3, 5]) {
        const plan = built(goal, 10, 22, 48, runDays);
        const race = plan.goal.date as string;
        for (const left of [3, 5, 7, 9]) {
          const asOf = addDays(race, -left);
          const lived = live(plan, 22, asOf, 0);
          const vdot = { vdot: 48, source: 'race' as const };
          const opts = { asOf, profile: PROFILE, runs: lived.runs, currentVdot: vdot };
          for (let n = 0; n < left; n++) {
            const saved = withGoneRun(plan, addDays(asOf, n));
            if (tooShort(saved, '').length === 0) continue;
            const next = [
              again(saved, lived.progress, opts),
              editPlan(saved, lived.progress, { kind: 'goal', date: addDays(race, 1) }, opts).plan,
              editPlan(saved, lived.progress, { kind: 'days', runDaysPerWeek: 4 }, opts).plan,
            ];
            for (const p of next) {
              if (!p) continue;
              expect(
                tooShort(p, `${goal.distance} ${runDays} days, ${left} left, day ${n}`),
              ).toEqual([]);
              if (JSON.stringify(p).includes('too little running left')) rested++;
            }
          }
        }
      }
    }
    expect(rested).toBeGreaterThan(20);
  });
});
