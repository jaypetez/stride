/**
 * Guardrail test for the post-race block (AGENTS.md rule 2). Over distance x
 * usual week x random check-ins: only rest and easy running, at least two
 * weeks, Daniels' easy days covered, capped runs and weeks, and check-ins only
 * ever ease or lengthen it.
 */
import { RaceGoal } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildDanielsPlan,
  type RecoveryBlock,
  type RecoverySignal,
  recoveryBlock,
  recoveryBlockDays,
  recoveryConflicts,
  usualWeeklyMinutes,
  validateRecoveryBlock,
} from '../src/coach/index';
import { addDays, easyDaysAfterRace } from '../src/science/index';

const RACE = '2026-07-19';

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

const minutes = (b: RecoveryBlock) => b.days.reduce((a, d) => a + d.maxMinutes, 0);

describe('recovery guardrail', () => {
  it('two to four weeks by distance, never shorter than the easy days', () => {
    expect([5000, 10_000, 21_097, 30_000, 42_195].map(recoveryBlockDays)).toEqual([
      14, 14, 14, 21, 28,
    ]);
    expect(recoveryBlockDays(100_000)).toBeGreaterThanOrEqual(easyDaysAfterRace(100_000));
  });

  it('every block passes, whatever the check-ins', () => {
    const rand = prng(20260719);
    const kinds = ['none', 'above_neck', 'systemic', 'cardiac'] as const;
    for (const raceDistanceM of [5000, 10_000, 21_097, 42_195, 80_000]) {
      for (const usualWeeklyMin of [0, 60, 150, 300, 700]) {
        const base = { raceDate: RACE, raceDistanceM, usualWeeklyMin };
        for (let n = 0; n < 12; n++) {
          const day = Math.floor(rand() * 45);
          const signals: RecoverySignal[] = [];
          for (let i = 1; i <= day; i++) {
            const x = rand();
            const date = addDays(RACE, i);
            if (x < 0.06) signals.push({ date, pain: true });
            else if (x < 0.12) signals.push({ date, lowReadiness: true });
            else if (x < 0.18)
              signals.push({ date, illness: kinds[Math.floor(rand() * 4)] ?? 'none' });
          }
          const asOf = addDays(RACE, day);
          const clean = recoveryBlock({ ...base, asOf, signals: [] });
          const b = recoveryBlock({ ...base, asOf, signals });
          expect(validateRecoveryBlock(b, usualWeeklyMin)).toEqual([]);
          expect(b.endDate >= clean.endDate).toBe(true);
          expect(b.days.length).toBe(b.baseDays + b.extendedByDays);
          expect(minutes(b)).toBeLessThanOrEqual(minutes(clean));
          for (const d of b.days) {
            const cardiac = signals.find((s) => s.illness === 'cardiac' && s.date <= b.endDate);
            if (cardiac && d.date >= cardiac.date) expect(d.maxMinutes).toBe(0);
          }
          if (b.status !== 'done') expect(b.offerNextGoal).toBe(false);
        }
      }
    }
  });

  it('pain, illness and low readiness each add a day', () => {
    const at = (signal: Omit<RecoverySignal, 'date'>, date = '2026-07-28') =>
      recoveryBlock({
        raceDate: RACE,
        raceDistanceM: 42_195,
        asOf: '2026-07-28',
        signals: [{ date, ...signal }],
      });
    expect(at({ pain: true }).extendedByDays).toBe(1);
    expect(at({ lowReadiness: true }).extendedByDays).toBe(1);
    // The 27th was a rest day anyway: feeling flat after a race does not lengthen the block.
    expect(at({ lowReadiness: true }, '2026-07-27').extendedByDays).toBe(0);
    expect(at({ illness: 'above_neck' }).extendedByDays).toBe(1);
    expect(at({ illness: 'none' }).extendedByDays).toBe(0);
    expect(at({ illness: 'cardiac' })).toMatchObject({ status: 'halted', seeProfessional: true });
  });

  it('the usual week is measured before the taper', () => {
    const runs = Array.from({ length: 60 }, (_, i) => ({ date: addDays(RACE, -i), minutes: 40 }));
    expect(usualWeeklyMinutes({ runs, raceDate: RACE })).toBe(280);
    expect(usualWeeklyMinutes({ runs: runs.slice(0, 20), raceDate: RACE })).toBeUndefined();
  });

  it('the validator catches a quality session, extra volume and a short block', () => {
    const b = recoveryBlock({
      raceDate: RACE,
      raceDistanceM: 42_195,
      asOf: '2026-07-20',
      signals: [],
    });
    const quality = structuredClone(b) as unknown as { days: { type: string }[] };
    (quality.days[20] as { type: string }).type = 'threshold';
    expect(validateRecoveryBlock(quality as unknown as RecoveryBlock)).toEqual([
      { rule: 'quality', date: '2026-08-09' },
    ]);
    const short = { ...b, days: b.days.slice(0, 7) };
    expect(validateRecoveryBlock(short).map((v) => v.rule)).toContain('length');
    const more = { ...b, days: b.days.map((d) => ({ ...d, maxMinutes: 60 })) };
    const rules = validateRecoveryBlock(more).map((v) => v.rule);
    expect(rules).toContain('run_length');
    expect(rules).toContain('weekly_volume');
  });

  it('flags a next plan whose hard sessions fall inside the block', () => {
    const b = recoveryBlock({
      raceDate: RACE,
      raceDistanceM: 42_195,
      asOf: '2026-07-20',
      signals: [],
    });
    const plan = (startDate: string, date: string) =>
      buildDanielsPlan({
        goal: RaceGoal.parse({ distance: '10k', date }),
        weeks: 8,
        startDate,
        asOf: '2026-07-20T00:00:00Z',
        planId: 'n',
        vdot: 45,
        recentWeeklyKm: 50,
      }).plan;
    expect(recoveryConflicts(b, plan('2026-07-20', '2026-09-13')).length).toBeGreaterThan(0);
    expect(recoveryConflicts(b, plan('2026-08-17', '2026-10-11'))).toEqual([]);
  });
});
