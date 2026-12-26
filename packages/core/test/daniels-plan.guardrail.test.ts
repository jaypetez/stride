/**
 * Guardrail test for PLAN-023 (AGENTS.md rule 2): every plan the Daniels
 * season builder can produce passes `validatePlan` (with the PLAN-012 caps and
 * PLAN-013 load rules) and, for race plans, the taper guardrail, with zero
 * errors. A property grid over distance x weeks 4–24 x run days 3–7 x VDOT
 * 30–70 x starting weekly km 20–100: every corner plus a seeded sample of the
 * interior, so the run stays fast and deterministic.
 */
import type { PlanKind, PlanWeek, RaceDistance } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildAthletePlan,
  buildDanielsPlan,
  type DanielsPlanParams,
  danielsPlanInputs,
  danielsWeekTotals,
  repairPlan,
  replan,
  taperLengthDays,
  validateDanielsCaps,
  validateDanielsPlan,
  validateDanielsTaper,
  validatePlan,
  weekDistanceM,
  weekVolumeKm,
} from '../src/coach/index';
import { addDays, isoWeekday } from '../src/science/dates';
import { history, START as LIVED_FROM, live, PROFILE } from './disruptions.fixtures';
import { eRangeViolations } from './e-range';

const DISTANCES: readonly RaceDistance[] = ['5k', '10k', 'half'];

interface Case {
  distance: RaceDistance;
  weeks: number;
  runDays: number;
  vdot: number;
  km: number;
  kind: PlanKind;
  longRunDay?: number;
  unavailable?: number[];
}

/** mulberry32: a seeded PRNG, so the sample is the same on every run. */
function prng(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function grid(): Case[] {
  const out: Case[] = [];
  // Every corner of the grid, for each distance.
  for (const distance of DISTANCES) {
    for (const weeks of [4, 24]) {
      for (const runDays of [3, 7]) {
        for (const vdot of [30, 70]) {
          for (const km of [20, 100])
            out.push({ distance, weeks, runDays, vdot, km, kind: 'race' });
        }
      }
    }
  }
  // A seeded sample of the interior, build blocks and awkward availability included.
  const rnd = prng(598);
  const pick = (lo: number, hi: number) => lo + Math.floor(rnd() * (hi - lo + 1));
  for (let i = 0; i < 120; i++) {
    out.push({
      distance: DISTANCES[pick(0, 2)] as RaceDistance,
      weeks: pick(4, 24),
      runDays: pick(3, 7),
      vdot: pick(30, 70),
      km: pick(20, 100),
      kind: rnd() < 0.2 ? 'build' : 'race',
      longRunDay: pick(1, 7),
      ...(rnd() < 0.3 ? { unavailable: [pick(1, 7)] } : {}),
    });
  }
  return out;
}

function params(c: Case): DanielsPlanParams {
  return {
    goal: { distance: c.distance },
    preferences: {
      runDaysPerWeek: c.runDays,
      ...(c.longRunDay ? { longRunDay: c.longRunDay } : {}),
      ...(c.unavailable ? { unavailableDays: c.unavailable } : {}),
    },
    vdot: c.vdot,
    recentWeeklyKm: c.km,
    startDate: '2027-01-04',
    weeks: c.weeks,
    asOf: '2026-12-09T00:00:00Z',
    planId: 'grid',
    kind: c.kind,
  };
}

const label = (c: Case) =>
  `${c.kind} ${c.distance} ${c.weeks}w ${c.runDays}d VDOT ${c.vdot} ${c.km} km${c.longRunDay ? ` L${c.longRunDay}` : ''}${c.unavailable ? ` off${c.unavailable}` : ''}`;

describe('buildDanielsPlan guardrail (property grid)', () => {
  const cases = grid();

  it('covers the whole grid', () => {
    expect(cases.length).toBeGreaterThan(150);
    for (const d of DISTANCES) expect(cases.some((c) => c.distance === d)).toBe(true);
    expect(cases.some((c) => c.kind === 'build')).toBe(true);
  });

  it.each(cases.map((c) => [label(c), c] as const))('%s validates with zero errors', (_n, c) => {
    const { plan, guardrailContext } = buildDanielsPlan(params(c));
    const errors = (vs: { severity: string; rule: string; message: string }[]) =>
      vs.filter((v) => v.severity === 'error').map((v) => `${v.rule}: ${v.message}`);

    expect(errors(validatePlan(plan, guardrailContext).violations)).toEqual([]);
    expect(errors(validateDanielsPlan(plan, guardrailContext).violations)).toEqual([]);
    // Daniels' caps hold on their own too.
    expect(errors(validateDanielsCaps(plan))).toEqual([]);

    const taperWeeks = plan.weeks.filter((w: PlanWeek) => w.phase === 'taper').length;
    if (c.kind === 'build') {
      expect(taperWeeks).toBe(0);
      expect(JSON.stringify(plan).toLowerCase()).not.toContain('taper');
    } else {
      // Tapers correctly: the distance's length, strictly stepping down, 30–70% cut.
      expect(taperWeeks).toBe(
        Math.min(plan.weeks.length, Math.ceil(taperLengthDays(c.distance, plan.weeks.length) / 7)),
      );
      expect(errors(validateDanielsTaper(plan))).toEqual([]);
      expect(plan.weeks.at(-1)?.days.at(-1)?.sessions[0]?.type).toBe('race');
    }
    // PLAN-028: easy, recovery and long runs are paced inside E.
    expect(eRangeViolations(plan)).toEqual([]);
    // Every week keeps a rest day and never more than 6 runs.
    for (const w of plan.weeks) {
      const runs = w.days.filter((d) => d.sessions.some((s) => s.type !== 'rest')).length;
      expect(runs).toBeLessThanOrEqual(6);
    }
  });
});

/**
 * PLAN-029: one rule for a week's distance, the race included. The same plan
 * reports the same race-week total whether or not `repairPlan` re-totalled it.
 */
describe('race-week distance (PLAN-029 property grid)', () => {
  const cases = grid().filter((c) => c.kind === 'race');
  const sessionsOf = (w: PlanWeek) => JSON.stringify(w.days);

  it.each(cases.map((c) => [label(c), c] as const))(
    '%s: race-week total is invariant under a no-op repairPlan',
    (_n, c) => {
      const { plan, guardrailContext } = buildDanielsPlan(params(c));
      const raceWeek = plan.weeks.at(-1) as PlanWeek;
      const race = raceWeek.days.flatMap((d) => d.sessions).find((s) => s.type === 'race');
      expect(race?.targetDistanceM).toBeGreaterThan(0);

      // The stored total is the one rule: every run, the race included.
      for (const w of plan.weeks) {
        expect(w.targetDistanceKm).toBe(Number((weekDistanceM(w.days) / 1000).toFixed(1)));
        expect(danielsWeekTotals(w).targetDistanceKm).toBe(w.targetDistanceKm);
      }
      const raceKm = (race?.targetDistanceM ?? 0) / 1000;
      // ...so the race week's total is its training volume plus the race (to the 1 dp rounding).
      expect(
        Math.abs((raceWeek.targetDistanceKm ?? 0) - (weekVolumeKm(raceWeek) + raceKm)),
      ).toBeLessThanOrEqual(0.0501);

      // repairPlan re-totals every week; where it changes no session, the total stays put.
      const repaired = repairPlan(plan, guardrailContext).plan;
      const after = repaired.weeks.at(-1) as PlanWeek;
      if (sessionsOf(after) === sessionsOf(raceWeek)) {
        expect(after.targetDistanceKm).toBe(raceWeek.targetDistanceKm);
        expect(after.targetTss).toBe(raceWeek.targetTss);
      }
      for (const w of repaired.weeks) {
        expect(w.targetDistanceKm).toBe(Number((weekDistanceM(w.days) / 1000).toFixed(1)));
      }
    },
  );
});

describe("guardrail: a race on any weekday, around the athlete's days (#1162, #1163)", () => {
  const START = '2026-12-14';
  const AVAILABILITY = [
    {},
    { longRunDay: 6, qualityDays: [2, 4] },
    { unavailableDays: [1, 5] },
    { runDaysPerWeek: 4, unavailableDays: [2, 3, 5] },
    { runDaysPerWeek: 3, unavailableDays: [1, 2, 3, 4] },
  ];

  it('is valid, and runs only on available weekdays', { timeout: 60_000 }, () => {
    for (const distance of ['5k', '10k', 'half', 'marathon'] as const) {
      for (const weeks of [2, 8, 16]) {
        for (let extra = 0; extra < 7; extra++) {
          for (const preferences of AVAILABILITY) {
            const date = addDays(START, weeks * 7 - 1 + extra);
            const name = JSON.stringify({ distance, weeks, date, preferences });
            // Throws when the plan does not validate.
            const { plan, validation } = buildDanielsPlan({
              goal: { distance, date },
              vdot: 45,
              recentWeeklyKm: 45,
              startDate: START,
              weeks,
              asOf: `${START}T00:00:00Z`,
              planId: 'any-weekday',
              preferences,
            });
            expect(validation.valid, name).toBe(true);
            const last = plan.weeks[plan.weeks.length - 1] as PlanWeek;
            const off = plan.weeks.flatMap((w) =>
              w.days.filter(
                (d) =>
                  d.sessions.some((s) => s.type !== 'rest' && s.type !== 'race') &&
                  preferences.unavailableDays?.includes(isoWeekday(d.date as string)),
              ),
            );
            // Race week needs three runs: at most one stays, and the plan says so.
            expect(off.length, name).toBeLessThanOrEqual(
              last.focus.includes('unavailable') ? 1 : 0,
            );
            const longDays = plan.weeks
              .filter((w) => w.phase !== 'taper')
              .flatMap((w) => w.days.filter((d) => d.sessions.some((s) => s.type === 'long')))
              .map((d) => isoWeekday(d.date as string));
            if (!preferences.unavailableDays) {
              expect(new Set(longDays), name).toEqual(
                new Set(longDays.length ? [preferences.longRunDay ?? 7] : []),
              );
            }
          }
        }
      }
    }
  });

  it('days off never make the runs before the race longer, or the week harder', {
    timeout: 60_000,
  }, () => {
    const OFF = [[2], [2, 5], [1, 2], [3, 4, 5], [1, 2, 3], [1, 2, 5], [3, 4, 6], [2, 4, 5, 6]];
    for (const distance of ['5k', '10k', 'half', 'marathon'] as const) {
      for (const km of [40, 90]) {
        for (let extra = 0; extra < 7; extra++) {
          for (const unavailableDays of OFF) {
            const date = addDays(START, 6 * 7 - 1 + extra);
            const { plan, validation } = buildDanielsPlan({
              goal: { distance, date },
              vdot: 50,
              recentWeeklyKm: km,
              startDate: START,
              weeks: 6,
              asOf: `${START}T00:00:00Z`,
              planId: 'eve',
              preferences: { runDaysPerWeek: 4, unavailableDays },
            });
            const name = JSON.stringify({ distance, km, date, unavailableDays });
            expect(validation.valid, name).toBe(true);
            const days = (plan.weeks.at(-1) as PlanWeek).days.map((d) => d.sessions[0]);
            expect(
              days.slice(0, 6).some((s) => s?.type === 'rest'),
              name,
            ).toBe(true);
            // The run on the day before the race stays a short one.
            expect((days[5]?.targetDurationSec ?? 0) / 60, name).toBeLessThanOrEqual(40);
            // The quality session never follows the long run.
            const long = days.findIndex((s) => s?.type === 'long');
            if (long >= 0) expect(days[long + 1]?.type, name).not.toBe('threshold');
          }
        }
      }
    }
  });

  it('a plan saved with its runs on the wrong weekdays is put right by a re-plan', () => {
    // As saved before the fix: plan days taken for weekdays, so nothing knew about Monday.
    const preferences = {
      runDaysPerWeek: 5,
      longRunDay: 7,
      unavailableDays: [1],
      units: 'km' as const,
    };
    for (let extra = 0; extra < 7; extra++) {
      const goal = { distance: '10k' as const, date: addDays(LIVED_FROM, 8 * 7 - 1 + extra) };
      const inputs = danielsPlanInputs({
        profile: PROFILE,
        runs: history(45),
        asOf: LIVED_FROM,
        currentVdot: { vdot: 45, source: 'race' },
      });
      const built = buildAthletePlan(inputs, {
        goal,
        startDate: LIVED_FROM,
        weeks: 8,
        asOf: LIVED_FROM,
        planId: 'saved',
      }).result.plan;
      const saved = { ...built, goal: { ...built.goal, preferences } };
      const asOf = addDays(saved.startDate, 17);
      const lived = live(saved, 45, asOf, 0);
      const { plan, regeneratedDays, validation } = replan(saved, lived.progress, {
        asOf,
        profile: PROFILE,
        runs: lived.runs,
        currentVdot: { vdot: 45, source: 'race' },
      });
      expect(validation.valid, goal.date).toBe(true);
      const ahead = plan.weeks
        .flatMap((w) => w.days)
        .filter((d) => regeneratedDays.includes(d.date as string));
      const on = (type: (t: string) => boolean) =>
        new Set(
          ahead
            .filter((d) => d.sessions.some((s) => type(s.type)))
            .map((d) => isoWeekday(d.date as string)),
        );
      expect(on((t) => t !== 'rest' && t !== 'race').has(1), goal.date).toBe(false);
      expect(
        on((t) => t === 'long'),
        goal.date,
      ).toEqual(new Set([7]));
    }
  });

  it('writes the race-week quality session in miles for a runner who uses them (#1166)', () => {
    const { plan } = buildDanielsPlan({
      goal: { distance: '10k', date: '2027-02-07' },
      vdot: 45,
      recentWeeklyKm: 45,
      startDate: START,
      weeks: 8,
      asOf: `${START}T00:00:00Z`,
      planId: 'miles',
      preferences: { units: 'mi' },
    });
    const texts = plan.weeks.flatMap((w) =>
      w.days.flatMap((d) => d.sessions.flatMap((s) => (s.steps ? [s.title, s.description] : []))),
    );
    expect(texts.length).toBeGreaterThan(0);
    expect(texts.filter((t) => /\d km|1609 m/.test(t ?? ''))).toEqual([]);
  });
});
