/**
 * #1223: a long run that was cut under the easy runs of its week is only called an easy run. The plan, and every number a
 * screen shows of it, stays what the rules made.
 */
import type { TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  adaptPlanForToday,
  editPlan,
  isShortLongRun,
  planAsShown,
  planView,
  SHORT_LONG_RUN_WHY,
} from '../src/coach/index';
import { addDays } from '../src/science/index';
import { buildPlan, GOALS, live, PROFILE, prng, START } from './disruptions.fixtures';

const WORDS = ['type', 'title', 'description', 'rationale'];

/** `plan` without the words of its runs. */
const numbers = (plan: TrainingPlan) =>
  plan.weeks.map((w) => ({
    ...w,
    days: w.days.map((d) => ({
      ...d,
      sessions: d.sessions.map((s) =>
        Object.fromEntries(Object.entries(s).filter(([k]) => !WORDS.includes(k))),
      ),
    })),
  }));

const shorts = (plan: TrainingPlan) =>
  plan.weeks.flatMap((w) => w.days.flatMap((d) => d.sessions.filter((s) => isShortLongRun(w, s))));

/** Plans after a break or an illness: where the cuts are made. */
function* cutPlans() {
  const rnd = prng(1223);
  const pick = <T>(xs: readonly T[]) => xs[Math.floor(rnd() * xs.length)] as T;
  for (let i = 0; i < 160; i++) {
    const [km, vdot, weeks] = [pick([20, 30, 40, 50, 65, 80]), pick([35, 42, 50, 58]), 12];
    const plan = buildPlan(pick(GOALS), weeks, km, vdot);
    if (!plan) continue;
    const missed = pick([4, 6, 9, 13, 18, 27]);
    const asOf = addDays(START, missed + Math.floor(rnd() * 30));
    const l = live(plan, km, asOf, missed);
    const r = adaptPlanForToday({
      asOf,
      plan,
      progress: l.progress,
      dailyLoads: l.dailyLoads,
      runs: l.runs,
      profile: PROFILE,
      currentVdot: { vdot, source: 'race' },
      kind: pick(['none', 'above_neck', 'systemic'] as const),
      readiness: {},
    });
    yield { plan: r.plan ?? plan, l, asOf, vdot, changes: r.changes };
  }
}

describe('a short long run is shown as an easy run', () => {
  const all = [...cutPlans()];

  it('finds some, and changes nothing but their words', () => {
    let seen = 0;
    for (const { plan, l } of all) {
      const before = JSON.stringify(plan);
      const shown = planAsShown(plan, l.progress);
      expect(JSON.stringify(plan)).toBe(before);
      expect(numbers(shown)).toEqual(numbers(plan));
      if (shorts(plan).length === 0) expect(shown).toBe(plan);
      seen += shorts(plan).length;
      // Shown once or twice, it is the same.
      expect(planAsShown(shown, l.progress)).toEqual(shown);
      expect(shorts(planAsShown(plan))).toEqual([]);
    }
    expect(seen).toBeGreaterThan(5);
  });

  it('never puts the shown words into a plan that is saved or edited', () => {
    for (const { plan, l, asOf, vdot } of all) {
      expect(JSON.stringify(plan)).not.toContain(SHORT_LONG_RUN_WHY);
      const run = plan.weeks
        .flatMap((w) => w.days)
        .find((d) => (d.date ?? '') > asOf && d.sessions.some((s) => s.type === 'long'));
      if (!run?.date) continue;
      const edited = editPlan(
        plan,
        l.progress,
        { kind: 'skip', date: run.date },
        {
          asOf,
          profile: PROFILE,
          runs: l.runs,
          currentVdot: { vdot, source: 'race' },
        },
      );
      expect(JSON.stringify(edited.plan)).not.toContain(SHORT_LONG_RUN_WHY);
    }
  });

  it('draws the same distances and shares of the week', () => {
    for (const { plan, l, asOf } of all.filter((x) => shorts(x.plan).length > 0)) {
      const view = planView(plan, l.progress, asOf);
      const total = view.weeks.map((w) => w.plannedKm);
      expect(total).toEqual(view.strip.weeks.map((w) => w.plannedKm));
      const long = view.weeks.flatMap((w) => w.days.flatMap((d) => d.sessions));
      expect(long.some((s) => s.title.startsWith('Easy run'))).toBe(true);
    }
  });
});
