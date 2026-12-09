/**
 * Guardrail test for PLAN-021 (AGENTS.md rule 2): every week template, filled
 * with the hardest session each slot can hold (Q = interval / repetition, the
 * Z3 sessions PLAN-013 spaces 48 h apart), repeated across a four-phase season
 * so the Sunday -> Monday boundary is crossed, passes `validatePlan`.
 */
import type {
  DanielsPhase,
  PlanPreferencesInput,
  PlanWeek,
  TrainingPlan,
  WorkoutType,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  danielsToPlanPhase,
  makeSession,
  validatePlan,
  type WeekSlotKind,
  weekTemplate,
} from '../src/coach/index';

const THRESHOLD = 3.6;
const PHASES: DanielsPhase[] = ['I', 'II', 'III', 'IV'];

/**
 * Slot -> session. Minutes keep the long run within the 45% cap for any week
 * of >= 3 runs; sizing the long run is the planner's job (PLAN-023), not the
 * template's, so weeks with fewer runs are checked on every other rule.
 */
const FILL: Record<WeekSlotKind, [WorkoutType, number]> = {
  L: ['long', 60],
  Q1: ['interval', 50],
  Q2: ['repetition', 50],
  Q3: ['interval', 50],
  E: ['easy', 40],
  'E+strides': ['easy', 40],
  rest: ['rest', 0],
};

function seasonPlan(prefs: PlanPreferencesInput, distance: '10k' | 'marathon'): TrainingPlan {
  const weeks: PlanWeek[] = [];
  for (const danielsPhase of PHASES) {
    for (const phaseWeek of [1, 4]) {
      const t = weekTemplate(prefs, danielsPhase, distance, { phaseWeek });
      weeks.push({
        weekNumber: weeks.length + 1,
        phase: danielsToPlanPhase(danielsPhase),
        danielsPhase,
        focus: 'template',
        days: t.days.map((d) => {
          const [type, min] = FILL[d.slot];
          return { day: d.day, sessions: [makeSession(type, min, THRESHOLD)] };
        }),
      });
    }
  }
  return {
    id: 'week-template',
    createdAt: '2026-12-09T00:00:00Z',
    goal: { distance },
    startDate: '2026-12-14',
    weeks,
  };
}

// Exhaustive grids (840 + 384 seasons); coverage instrumentation makes them slow.
describe('guardrail: every plan built from week templates passes validatePlan', {
  timeout: 60_000,
}, () => {
  it('runDays 3–7 × longRunDay 1–7 × quality-day preferences × distance', () => {
    for (const runDaysPerWeek of [3, 4, 5, 6, 7]) {
      for (const longRunDay of [1, 2, 3, 4, 5, 6, 7]) {
        for (const qualityDays of [undefined, [1, 2], [3, 5], [7]]) {
          for (const distance of ['10k', 'marathon'] as const) {
            const plan = seasonPlan({ runDaysPerWeek, longRunDay, qualityDays }, distance);
            const v = validatePlan(plan);
            expect(
              v.violations,
              JSON.stringify({ runDaysPerWeek, longRunDay, qualityDays }),
            ).toEqual([]);
            expect(v.valid).toBe(true);
          }
        }
      }
    }
  });

  it('every availability mask: no hard-day, rest or ramp violation; fully valid with >= 3 runs', () => {
    for (let mask = 0; mask < 128; mask++) {
      const unavailableDays = [1, 2, 3, 4, 5, 6, 7].filter((d) => mask & (1 << (d - 1)));
      for (const runDaysPerWeek of [3, 5, 7]) {
        const prefs = { runDaysPerWeek, unavailableDays };
        const plan = seasonPlan(prefs, '10k');
        const v = validatePlan(plan);
        const runs = Math.min(runDaysPerWeek, 7 - unavailableDays.length, 6);
        const others = v.violations.filter((x) => x.rule !== 'long_run_cap');
        expect(others, JSON.stringify(prefs)).toEqual([]);
        if (runs >= 3) expect(v.valid, JSON.stringify(prefs)).toBe(true);
      }
    }
  });
});
