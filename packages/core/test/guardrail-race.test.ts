/** No repair changes a race (AGENTS.md rule 2): the training next to it gives way. */
import type { PlanDay, TrainingPlan, WorkoutType } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { repairPlan, validatePlan } from '../src/coach/index';
import { makeSession } from '../src/coach/planner';
import { addDays } from '../src/science/index';

const START = '2026-03-02';
const KINDS: Record<string, [WorkoutType, number]> = {
  R: ['rest', 0],
  E: ['easy', 45],
  I: ['interval', 60],
  T: ['threshold', 60],
  L: ['long', 100],
  X: ['race', 100],
};

function plan(weeks: string[], methodology?: 'daniels'): TrainingPlan {
  return {
    id: 'p',
    createdAt: `${START}T00:00:00Z`,
    ...(methodology ? { methodology } : {}),
    goal: { distance: 'half', name: 'half' },
    startDate: START,
    weeks: weeks.map((w, i) => ({
      weekNumber: i + 1,
      phase: 'build' as const,
      focus: '',
      days: [...w].map((c, d): PlanDay => {
        const [type, min] = KINDS[c] as [WorkoutType, number];
        const date = addDays(START, i * 7 + d);
        return { day: d + 1, date, sessions: [{ ...makeSession(type, min, 3.8), date }] };
      }),
    })),
  };
}

const races = (p: TrainingPlan) =>
  p.weeks.flatMap((w) =>
    w.days.flatMap((d) => d.sessions.filter((s) => s.type === 'race').map((s) => [d.date, s])),
  );

describe('repair leaves races alone', () => {
  const shapes: [string, string[]][] = [
    ['a race in a week that ramps too fast', ['RERERER', 'RTEEREX']],
    ['a tune-up race in a heavy week', ['REREREL', 'RIEEXEL', 'RTEEREX']],
    ['a hard day before the race', ['RETEREL', 'REEERIX']],
    ['a race on Monday after a hard Sunday', ['REERERT', 'XEREREL']],
    ['a long run the day after the race', ['REEEREL', 'REEEEXL']],
    ['a hard day after the race', ['REEEREL', 'REEEXTR']],
    ['two races in a row', ['REEEREL', 'REEERXX']],
    ['a race that is the longest run', ['RERERER', 'RERERRX']],
  ];
  for (const methodology of [undefined, 'daniels'] as const) {
    for (const [name, weeks] of shapes) {
      it(`${methodology ?? 'legacy'}: ${name}`, () => {
        for (const ctx of [{}, { seedCtl: 12, seedAtl: 12 }]) {
          const p = plan(weeks, methodology);
          const out = repairPlan(p, ctx).plan;
          expect(races(out)).toEqual(races(p));
        }
      });
    }
  }

  it('eases the day before the race instead', () => {
    const out = repairPlan(plan(['RETEREL', 'REEERIX'])).plan;
    expect(out.weeks[1]?.days[5]?.sessions[0]?.type).toBe('easy');
    const spacing = validatePlan(out).violations.filter((v) => v.rule === 'back_to_back_hard');
    expect(spacing).toEqual([]);
  });
});
