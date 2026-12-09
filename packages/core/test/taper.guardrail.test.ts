/**
 * Guardrail test for PLAN-022 (AGENTS.md rule 2): every plan `applyTaper` can
 * produce passes `validatePlan` with no violation, and its taper passes the
 * new taper guardrail (`validateTaper` / `validateDanielsTaper`). Plus the
 * guardrail's own failing cases: mean cut < 30% or > 70%, longer than 21
 * days, and weeks that do not strictly decrease.
 */
import type { PlanWeek, RaceDistance, TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  applyTaper,
  type RaceImportance,
  TAPER_GUARDRAIL_MAX_MEAN_CUT,
  TAPER_GUARDRAIL_MIN_MEAN_CUT,
  type TaperSummary,
  taperSummaryOf,
  validateDanielsCaps,
  validateDanielsTaper,
  validatePlan,
  validateTaper,
} from '../src/coach/index';
import { trainingBlock } from './taper-block';

function plan(distance: RaceDistance, weeks: PlanWeek[], customDistanceM?: number): TrainingPlan {
  return {
    id: 'taper',
    createdAt: '2026-12-09T00:00:00Z',
    goal: { distance, ...(customDistanceM ? { customDistanceM } : {}) },
    startDate: '2027-01-04',
    weeks,
  };
}

const DISTANCES: Array<[RaceDistance, number | undefined]> = [
  ['5k', undefined],
  ['10k', undefined],
  ['half', undefined],
  ['marathon', undefined],
  ['custom', 15_000],
  ['custom', 30_000],
];
const VOLUMES = [
  { easyMin: 30, longMin: 50 },
  { easyMin: 45, longMin: 75 },
  { easyMin: 65, longMin: 110 },
];

// A few thousand blocks; coverage instrumentation makes them slow.
describe('guardrail: every tapered plan passes validatePlan and the taper guardrail', {
  timeout: 120_000,
}, () => {
  it('distance × block weeks × run days × VDOT × volume × importance × session kind', () => {
    let checked = 0;
    let skipped = 0;
    for (const [distance, distanceM] of DISTANCES) {
      for (const weeks of [1, 2, 3, 5, 8, 12, 16, 24]) {
        for (const runDaysPerWeek of [3, 4, 5, 6, 7]) {
          for (const vdot of [30, 45, 60, 70]) {
            for (const volume of VOLUMES) {
              for (const importance of ['goal', 'ordinary'] as RaceImportance[]) {
                for (const library of vdot >= 40 ? [false, true] : [false]) {
                  const block = trainingBlock({
                    weeks,
                    distance,
                    vdot,
                    prefs: { runDaysPerWeek },
                    library,
                    ...volume,
                  });
                  // The taper's input is a block that already passes the guardrail.
                  if (!validatePlan(plan(distance, block, distanceM)).valid) {
                    skipped++;
                    continue;
                  }
                  const r = applyTaper(block, {
                    distance,
                    distanceM,
                    blockWeeks: weeks,
                    importance,
                    vdot,
                  });
                  const label = JSON.stringify({
                    distance,
                    distanceM,
                    weeks,
                    runDaysPerWeek,
                    vdot,
                    volume,
                    importance,
                    library,
                  });
                  const p = plan(distance, r.weeks, distanceM);
                  expect(validatePlan(p).violations, label).toEqual([]);
                  expect(validateTaper(r.summary), label).toEqual([]);
                  expect(validateDanielsTaper(p), label).toEqual([]);
                  // Taper weeks also pass Daniels' session and long-run caps (PLAN-012).
                  const taperWeeks = new Set(
                    r.weeks.filter((w) => w.phase === 'taper').map((w) => w.weekNumber),
                  );
                  const capErrors = validateDanielsCaps({ ...p, methodology: 'daniels' }).filter(
                    (v) => v.severity === 'error' && taperWeeks.has(v.weekNumber ?? -1),
                  );
                  expect(capErrors, label).toEqual([]);
                  checked++;
                }
              }
            }
          }
        }
      }
    }
    expect(checked).toBeGreaterThan(2000);
    expect(skipped).toBeLessThan(checked / 10);
  });
});

describe('validateTaper: failing cases', () => {
  const base = (): TaperSummary => {
    const block = trainingBlock({ weeks: 12, distance: 'half', vdot: 50 });
    return applyTaper(block, { distance: 'half', blockWeeks: 12 }).summary;
  };

  it('passes a Daniels half taper', () => {
    expect(validateTaper(base())).toEqual([]);
  });

  it('fails a mean cut below 30% or above 70%', () => {
    for (const meanCut of [0.29, 0.71]) {
      const v = validateTaper({ ...base(), meanCut });
      expect(v.map((x) => x.rule)).toEqual(['daniels.taper_cut']);
      expect(v[0]?.severity).toBe('error');
    }
    expect(validateTaper({ ...base(), meanCut: TAPER_GUARDRAIL_MIN_MEAN_CUT })).toEqual([]);
    expect(validateTaper({ ...base(), meanCut: TAPER_GUARDRAIL_MAX_MEAN_CUT })).toEqual([]);
  });

  it('fails a taper longer than 21 days', () => {
    expect(validateTaper({ ...base(), lengthDays: 22 }).map((x) => x.rule)).toEqual([
      'daniels.taper_length',
    ]);
    expect(validateTaper({ ...base(), lengthDays: 21 })).toEqual([]);
  });

  it('fails weeks that do not strictly decrease, the first against the pre-taper week', () => {
    const t = base();
    const [a, b] = t.weeks as [TaperSummary['weeks'][0], TaperSummary['weeks'][0]];
    const flat = { ...t, weeks: [a, { ...b, volumeKm: a.volumeKm }] };
    const v = validateTaper(flat);
    expect(v.map((x) => [x.rule, x.weekNumber])).toEqual([['daniels.taper_shape', b.weekNumber]]);
    const rebound = { ...t, preTaperKm: a.volumeKm - 1 };
    expect(validateTaper(rebound).map((x) => [x.rule, x.weekNumber])).toEqual([
      ['daniels.taper_shape', a.weekNumber],
    ]);
  });

  it('validateDanielsTaper fails the legacy fixed taper (no progression, wrong cut)', () => {
    // A block whose last 3 weeks are marked taper but keep full volume.
    const block = trainingBlock({ weeks: 16, distance: 'marathon', vdot: 50 });
    const weeks = block.map((w, i) => (i >= 13 ? { ...w, phase: 'taper' as const } : w));
    const rules = validateDanielsTaper(plan('marathon', weeks)).map((v) => v.rule);
    expect(rules).toContain('daniels.taper_cut');
    expect(rules).toContain('daniels.taper_shape');
  });

  it('a 4-week taper is longer than 21 days', () => {
    const block = trainingBlock({ weeks: 16, distance: 'marathon', vdot: 50 });
    const tapered = applyTaper(block, { distance: 'marathon', blockWeeks: 16 }).weeks;
    const weeks = tapered.map((w, i) => (i === 12 ? { ...w, phase: 'taper' as const } : w));
    const summary = taperSummaryOf(weeks, { distance: 'marathon', blockWeeks: 16 });
    expect(summary.lengthDays).toBe(28);
    expect(validateTaper(summary).map((v) => v.rule)).toContain('daniels.taper_length');
  });

  it('a plan without taper weeks has nothing to check', () => {
    const block = trainingBlock({ weeks: 8, distance: '10k', vdot: 50 });
    expect(validateDanielsTaper(plan('10k', block))).toEqual([]);
    expect(validateDanielsTaper(plan('10k', []))).toEqual([]);
  });
});
