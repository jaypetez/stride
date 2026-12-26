/**
 * Guardrail test for the strength scheduler (AGENTS.md rule 2): whatever the
 * plan, the preferences and the day, strength stays off the day before hard
 * running, off rest and long days, out of race week, and never changes the
 * running plan. The rules are re-derived from the plan here, not taken from the
 * scheduler.
 */
import type { PlanKind, RaceDistance, TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildDanielsPlan,
  isHardOrLong,
  type StrengthInput,
  type StrengthPreferences,
  strengthOutlook,
  strengthWeek,
  validateStrengthWeek,
} from '../src/coach/index';
import { addDays, daysBetween } from '../src/science/index';

const START = '2026-03-02'; // a Monday

function planOf(distance: RaceDistance, weeks: number, runDays: number, kind: PlanKind) {
  const end = addDays(START, weeks * 7 - 1);
  return buildDanielsPlan({
    goal: { distance, ...(kind === 'race' ? { date: end } : {}) },
    preferences: { runDaysPerWeek: runDays },
    vdot: 48,
    recentWeeklyKm: 50,
    startDate: START,
    weeks,
    asOf: `${START}T08:00:00Z`,
    planId: 'plan-strength',
    kind,
  }).plan;
}

const prefs = (over: Partial<StrengthPreferences> = {}): StrengthPreferences => ({
  sessionsPerWeek: 3,
  equipment: 'light',
  minutes: 20,
  avoidDays: [],
  startedOn: '2026-01-05',
  ...over,
});

const PLANS: Array<[string, TrainingPlan]> = (['5k', 'half', 'marathon'] as const).flatMap((d) =>
  [12, 18].flatMap((weeks) =>
    [3, 4, 5, 6, 7].flatMap(
      (days): Array<[string, TrainingPlan]> => [
        [`${d} ${weeks} weeks ${days} days`, planOf(d, weeks, days, 'race')],
      ],
    ),
  ),
);
PLANS.push(['build block', planOf('10k', 8, 5, 'build')]);

const typesOn = (plan: TrainingPlan, date: string) =>
  plan.weeks
    .flatMap((w) => w.days)
    .filter((d) => d.date === date)
    .flatMap((d) => d.sessions.map((s) => s.type));

describe('strength guardrail', () => {
  it('stays clear of hard running, rest days and races on every plan', () => {
    let scheduled = 0;
    for (const [name, plan] of PLANS) {
      const before = JSON.stringify(plan);
      const race = plan.goal.date;
      for (const sessionsPerWeek of [0, 1, 2, 3]) {
        const dates: string[] = [];
        for (let w = 0; w < plan.weeks.length + 2; w++) {
          const asOf = addDays(START, w * 7);
          const input: StrengthInput = { asOf, preferences: prefs({ sessionsPerWeek }), plan };
          const week = strengthWeek(input);
          expect(validateStrengthWeek(week, input), `${name} ${asOf}`).toEqual([]);
          // Two a week at most, also for a stored preference of three.
          expect(week.days.length).toBeLessThanOrEqual(Math.min(2, sessionsPerWeek));
          const phase = plan.weeks[w]?.phase;
          if (phase === 'taper') expect(week.days.length, `${name} taper`).toBeLessThanOrEqual(1);
          dates.push(...week.days.map((d) => d.date));
        }
        scheduled += dates.length;
        dates.forEach((date, i) => {
          const label = `${name} ${date}`;
          const today = typesOn(plan, date);
          if (date <= addDays(START, plan.weeks.length * 7 - 1)) {
            expect(
              today.some((t) => t !== 'rest'),
              label,
            ).toBe(true);
          }
          expect(today, label).not.toContain('long');
          expect(typesOn(plan, addDays(date, 1)).some(isHardOrLong), label).toBe(false);
          if (race) {
            const toRace = daysBetween(date, race);
            expect(toRace > 6 || toRace < -7, label).toBe(true);
          }
          // Holds across the end of a week too.
          if (i > 0) expect(daysBetween(dates[i - 1], date), label).toBeGreaterThanOrEqual(2);
        });
      }
      expect(JSON.stringify(plan), `${name} is unchanged`).toBe(before);
    }
    expect(scheduled).toBeGreaterThan(500);
  });

  it('only ever takes sessions away for readiness, illness, pain or a halt', () => {
    const plan = PLANS[5][1];
    for (let i = 0; i < 28; i++) {
      const asOf = addDays(START, i);
      const base: StrengthInput = { asOf, preferences: prefs(), plan };
      const normal = strengthOutlook(base).week.days;
      for (const signal of [
        { lowReadiness: true },
        { ill: true },
        { halted: true },
        { painOn: asOf },
      ]) {
        const input = { ...base, ...signal };
        const eased = strengthOutlook(input);
        expect(validateStrengthWeek(eased.week, input)).toEqual([]);
        expect(eased.week.days.map((d) => [d.date, d.sessionId])).toEqual(
          normal.map((d) => [d.date, d.sessionId]),
        );
        expect(eased.today?.status ?? 'dropped').toBe('dropped');
        if (!signal.lowReadiness) {
          expect(eased.week.days.some((d) => d.status === 'planned')).toBe(false);
        }
      }
    }
  });

  it('reports each broken rule', () => {
    const plan = PLANS[2][1];
    const input: StrengthInput = {
      asOf: START,
      preferences: prefs({ sessionsPerWeek: 1 }),
      plan,
      lowReadiness: true,
    };
    const race = plan.goal.date as string;
    const session = (date: string) => ({
      date,
      day: 1,
      sessionId: 'strength.peak.light.20.a',
      timing: 'easy_day' as const,
      status: 'planned' as const,
      dropReason: null,
      doneOn: null,
    });
    const bad = {
      weekStart: START,
      phase: 'peak' as const,
      notes: [],
      days: [session(START), session(addDays(race, -1)), session(race)],
    };
    const rules = new Set(validateStrengthWeek(bad, input).map((v) => v.rule));
    expect([...rules].sort()).toEqual([
      'strength-back-to-back',
      'strength-before-hard',
      'strength-count',
      'strength-day',
      'strength-not-dropped',
      'strength-phase',
      'strength-race',
    ]);
  });
});
