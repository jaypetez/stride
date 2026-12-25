/**
 * What a saved plan may keep of a broken limit (`acceptedFindings`): running
 * already done, or what the edited plan already had on the same days and no
 * heavier. Never a new breach on a day still ahead.
 */
import type { PlanDay, PlanProgress, TrainingPlan, WorkoutType } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { acceptedFindings, validatePlan } from '../src/coach/index';
import { addDays } from '../src/science/index';

const START = '2026-11-02';
type Run = [type: WorkoutType, min: number];

/** One week from Monday; a day without a run rests. */
function plan(...days: (Run | null)[]): TrainingPlan {
  return {
    id: 'plan-1',
    createdAt: `${START}T00:00:00Z`,
    startDate: START,
    goal: { distance: '10k', date: '2026-11-29' },
    weeks: [
      {
        weekNumber: 1,
        phase: 'base',
        days: Array.from({ length: 7 }, (_, i): PlanDay => {
          const [type, min] = days[i] ?? ['rest', 0];
          return {
            day: i + 1,
            sessions: [
              {
                date: addDays(START, i),
                type,
                title: '',
                description: '',
                rationale: '',
                targetDurationSec: min * 60,
                targetDistanceM: min * 200,
                targetTss: min,
              },
            ],
          };
        }),
      },
    ],
  } as TrainingPlan;
}

const NONE: PlanProgress | null = null;
/** Wednesday: days 1 and 2 are over. */
const TODAY = addDays(START, 2);
const rules = (p: TrainingPlan) =>
  validatePlan(p)
    .violations.filter((v) => v.severity === 'error')
    .map((v) => v.rule);
const E: Run = ['easy', 40];
const T: Run = ['threshold', 40];

describe('what a saved plan may keep of a broken limit', () => {
  it('keeps a finding the plan already had on the same days', () => {
    const before = plan(T, T, null, E, E, E, null);
    const after = plan(T, T, null, E, null, E, null);
    expect(rules(before)).toEqual(['back_to_back_hard']);
    const accepted = acceptedFindings(after, NONE, TODAY, {}, before);
    expect(accepted).toEqual([{ rule: 'back_to_back_hard', weekNumber: 1 }]);
    expect(validatePlan(after, { accepted: accepted ?? [] }).valid).toBe(true);
  });

  it('refuses the same rule broken anew on days still ahead', () => {
    const before = plan(T, T, null, E, E, E, null);
    const after = plan(T, T, null, E, T, T, null);
    expect(rules(after)).toEqual(['back_to_back_hard', 'back_to_back_hard']);
    expect(acceptedFindings(after, NONE, TODAY, {}, before)).toBeNull();
  });

  it('refuses a known finding whose day got heavier', () => {
    const before = plan(E, E, null, T, T, E, null);
    const longer = plan(E, E, null, T, ['threshold', 50], E, null);
    expect(rules(before)).toEqual(['back_to_back_hard']);
    expect(acceptedFindings(before, NONE, TODAY, {}, before)).toHaveLength(1);
    expect(acceptedFindings(longer, NONE, TODAY, {}, before)).toBeNull();
  });

  it('refuses a longer long run in a week that was over the share already', () => {
    const before = plan(E, null, null, ['long', 80], null, E, null);
    const longer = plan(E, null, null, ['long', 90], null, ['easy', 30], null);
    expect(rules(before)).toEqual(['long_run_cap']);
    expect(acceptedFindings(longer, NONE, TODAY, {}, before)).toBeNull();
  });

  it('never lets a long run already done hide one still ahead', () => {
    const before = plan(['long', 70], null, null, E, null, E, E);
    const eased = plan(['long', 70], null, null, E, null, null, E);
    expect(rules(before)).toEqual([]);
    expect(acceptedFindings(eased, NONE, TODAY, {}, before)).toEqual([
      { rule: 'long_run_cap', weekNumber: 1 },
    ]);
    const moved = plan(['long', 70], null, null, ['long', 68], null, null, null);
    expect(acceptedFindings(moved, NONE, TODAY, {}, before)).toBeNull();
    expect(acceptedFindings(moved, NONE, TODAY, {})).toBeNull();
    // The same run left alone while the rest of the week went is still an eased plan.
    const left = plan(['long', 42], null, null, E, null, null, null);
    const full = plan(['long', 42], null, null, E, null, E, E);
    expect(acceptedFindings(left, NONE, TODAY, {}, full)).toHaveLength(1);
  });

  it('ignores what an earlier edit had accepted', () => {
    const p = plan(E, E, null, T, T, E, null);
    const accepted = [{ rule: 'back_to_back_hard', weekNumber: 1 }];
    expect(validatePlan(p, { accepted }).valid).toBe(true);
    expect(acceptedFindings(p, NONE, TODAY, { accepted })).toBeNull();
  });
});
