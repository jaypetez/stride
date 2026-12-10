/**
 * Guardrail test for PLAN-024 (AGENTS.md rule 2): every marathon plan the
 * Daniels builder can produce passes `validatePlan` (the PLAN-012 caps and
 * PLAN-013 load rules), `validateDanielsPlan` and the taper guardrail with
 * zero errors, tapers for the marathon's length (21 days from a 12-week
 * block, else 14) and keeps every run within 35 km and 150 min. A property
 * grid over weeks 8–24 x run days 4–7 x VDOT 30–70 x peak 40–130 km/week:
 * every corner plus a seeded sample of the interior, so the run stays fast
 * and deterministic.
 */
import type { PlanWeek } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildDanielsPlan,
  type DanielsPlanParams,
  LONG_RUN_MAX_SEC,
  MARATHON_LONG_RUN_MAX_M,
  taperLengthDays,
  validateDanielsCaps,
  validateDanielsPlan,
  validateDanielsTaper,
  validatePlan,
} from '../src/coach/index';
import { eRangeViolations } from './e-range';

interface Case {
  weeks: number;
  runDays: number;
  vdot: number;
  peak: number;
  /** Current weekly km as a share of the peak. */
  start: number;
  trained: boolean;
  goalTimeSec?: number;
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
  // Every corner of the grid.
  for (const weeks of [8, 24]) {
    for (const runDays of [4, 7]) {
      for (const vdot of [30, 70]) {
        for (const peak of [40, 130]) {
          out.push({ weeks, runDays, vdot, peak, start: 0.8, trained: true });
        }
      }
    }
  }
  // A seeded sample of the interior: untrained starts, goal times, awkward availability.
  const rnd = prng(599);
  const pick = (lo: number, hi: number) => lo + Math.floor(rnd() * (hi - lo + 1));
  for (let i = 0; i < 100; i++) {
    const vdot = pick(30, 70);
    out.push({
      weeks: pick(8, 24),
      runDays: pick(4, 7),
      vdot,
      peak: pick(40, 130),
      start: 0.6 + rnd() * 0.4,
      trained: rnd() < 0.5,
      ...(rnd() < 0.4 ? { goalTimeSec: 7200 + pick(0, 14_400) } : {}),
      longRunDay: pick(1, 7),
      ...(rnd() < 0.3 ? { unavailable: [pick(1, 7)] } : {}),
    });
  }
  return out;
}

function params(c: Case): DanielsPlanParams {
  return {
    goal: { distance: 'marathon', ...(c.goalTimeSec ? { goalTimeSec: c.goalTimeSec } : {}) },
    preferences: {
      runDaysPerWeek: c.runDays,
      ...(c.longRunDay ? { longRunDay: c.longRunDay } : {}),
      ...(c.unavailable ? { unavailableDays: c.unavailable } : {}),
    },
    vdot: c.vdot,
    recentWeeklyKm: Math.round(c.peak * c.start),
    peakKm: c.peak,
    startDate: '2027-01-04',
    weeks: c.weeks,
    asOf: '2026-12-09T00:00:00Z',
    planId: 'grid',
    ...(c.trained ? { entry: { skipPhaseI: true } } : {}),
  };
}

const label = (c: Case) =>
  `${c.weeks}w ${c.runDays}d VDOT ${c.vdot} peak ${c.peak} start ${Math.round(c.start * 100)}%${c.trained ? ' trained' : ''}${c.goalTimeSec ? ` goal ${c.goalTimeSec}s` : ''}${c.longRunDay ? ` L${c.longRunDay}` : ''}${c.unavailable ? ` off${c.unavailable}` : ''}`;

describe('buildDanielsPlan marathon guardrail (property grid)', () => {
  const cases = grid();

  it('covers the whole grid', () => {
    expect(cases.length).toBeGreaterThan(100);
    expect(cases.some((c) => c.weeks < 12)).toBe(true);
    expect(cases.some((c) => c.weeks >= 18)).toBe(true);
    expect(cases.some((c) => !c.trained)).toBe(true);
  });

  it.each(cases.map((c) => [label(c), c] as const))('%s validates and tapers', (_n, c) => {
    const { plan, guardrailContext, marathon } = buildDanielsPlan(params(c));
    const errors = (vs: { severity: string; rule: string; message: string }[]) =>
      vs.filter((v) => v.severity === 'error').map((v) => `${v.rule}: ${v.message}`);

    expect(errors(validatePlan(plan, guardrailContext).violations)).toEqual([]);
    expect(errors(validateDanielsPlan(plan, guardrailContext).violations)).toEqual([]);
    expect(errors(validateDanielsCaps(plan))).toEqual([]);
    expect(errors(validateDanielsTaper(plan))).toEqual([]);

    // Tapers correctly: 21 days from a 12-week block, else 14; the race last.
    const taperWeeks = plan.weeks.filter((w: PlanWeek) => w.phase === 'taper').length;
    expect(taperWeeks).toBe(Math.ceil(taperLengthDays('marathon', plan.weeks.length) / 7));
    expect(plan.weeks.at(-1)?.days.at(-1)?.sessions[0]?.type).toBe('race');
    for (const w of plan.weeks.filter((x) => x.phase === 'taper')) {
      expect(
        w.days
          .flatMap((d) => d.sessions)
          .every((s) => (s.targetDistanceM ?? 0) < 30_000 || s.type === 'race'),
      ).toBe(true);
    }

    // PLAN-028: easy, recovery and long runs are paced inside E.
    expect(eRangeViolations(plan)).toEqual([]);

    // The long-run rules: never over 35 km or 150 min.
    for (const w of plan.weeks) {
      const runs = w.days.filter((d) => d.sessions.some((s) => s.type !== 'rest')).length;
      expect(runs).toBeLessThanOrEqual(6);
      for (const s of w.days.flatMap((d) => d.sessions)) {
        if (s.type === 'race') continue;
        expect(s.targetDistanceM ?? 0).toBeLessThanOrEqual(MARATHON_LONG_RUN_MAX_M);
        expect(s.targetDurationSec ?? 0).toBeLessThanOrEqual(LONG_RUN_MAX_SEC + 1);
      }
    }

    // Training VDOT never above the current VDOT.
    expect(marathon).toBeDefined();
    for (const v of marathon?.trainingVdot ?? []) expect(v).toBeLessThanOrEqual(c.vdot);
  });
});
