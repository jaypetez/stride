// Readiness v2 may only keep or ease training, and one odd signal alone never
// cancels a session (docs/science/daniels.md#readiness).
import type { WorkoutType } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { makeSession } from '../src/coach/planner';
import { easeWorkout } from '../src/coach/readiness-workout';
import { addDays } from '../src/science/dates';
import {
  type LoadDay,
  type ReadinessV2Input,
  type RecoveryDay,
  readinessV2,
  type SelfReport,
} from '../src/science/readiness-v2';

const ASOF = '2026-12-10';

function history(over: Partial<RecoveryDay> = {}): RecoveryDay[] {
  return Array.from({ length: 37 }, (_, n) => ({
    date: addDays(ASOF, -n),
    restingHr: n % 2 ? 49 : 51,
    hrvMs: n % 2 ? 58 : 64,
    sleepHours: n % 2 ? 7.25 : 7.75,
    ...(n < 7 ? over : {}),
  }));
}
const loads = (recent = 1): LoadDay[] =>
  Array.from({ length: 49 }, (_, i) => ({
    date: addDays(ASOF, -(i + 1)),
    load: 40 * (i < 7 ? recent : 1),
  }));
const report = (energy: number, soreness: number, stress: number): SelfReport => ({
  date: ASOF,
  energy,
  soreness,
  stress,
});
const judge = (over: Partial<ReadinessV2Input> = {}) =>
  readinessV2({ asOf: ASOF, days: history(), loads: loads(), ...over });

/** Every way one measured signal can be far outside its band. */
const ONE_SIGNAL: Array<[string, Partial<ReadinessV2Input>]> = [
  ['resting HR', { days: history({ restingHr: 75 }) }],
  ['HRV', { days: history({ hrvMs: 20 }) }],
  ['sleep', { days: history({ sleepHours: 3 }) }],
  ['load', { loads: loads(4) }],
];

describe('readiness v2 rules', () => {
  it('is ready when everything is in its band', () => {
    expect(judge()).toMatchObject({ verdict: 'ready', level: 'high', strained: 0, judged: 4 });
  });

  it.each(ONE_SIGNAL)('%s alone, however far out, keeps the session', (_, over) => {
    const r = judge(over);
    expect(r).toMatchObject({ verdict: 'watch', level: 'moderate', strained: 1 });
    const hard = makeSession('interval', 50, 3.3);
    expect(easeWorkout(hard, r)).toBe(hard);
  });

  it('any two measured signals ease', () => {
    for (const [a, x] of ONE_SIGNAL) {
      for (const [b, y] of ONE_SIGNAL) {
        if (a >= b) continue;
        const days = [x.days, y.days].filter((d) => d !== undefined);
        const merged = history().map((d, i) =>
          Object.assign(
            { ...d },
            ...days.map((over) =>
              Object.fromEntries(
                Object.entries(over[i] as RecoveryDay).filter(
                  ([k, v]) => v !== (d as unknown as Record<string, unknown>)[k],
                ),
              ),
            ),
          ),
        );
        const r = judge({ days: merged, loads: x.loads ?? y.loads ?? loads() });
        expect(r, `${a} + ${b}`).toMatchObject({ verdict: 'ease', rule: 'several_signals' });
      }
    }
  });

  it('a clearly bad self-report or an illness eases alone; a stressed day does not', () => {
    expect(judge({ selfReports: [report(1, 1, 1)] }).rule).toBe('self_report');
    expect(judge({ selfReports: [report(5, 5, 1)] }).rule).toBe('self_report');
    expect(judge({ selfReports: [report(2, 4, 4)] }).rule).toBe('self_report');
    expect(judge({ selfReports: [report(4, 2, 5)] }).verdict).not.toBe('ease');
    expect(judge({ illness: 'above_neck' }).rule).toBe('illness');
  });

  it('good readings never raise anything above "ready"', () => {
    const great = judge({
      days: history({ restingHr: 40, hrvMs: 110, sleepHours: 10 }),
      loads: loads(0.1),
      selfReports: [report(5, 1, 1)],
    });
    expect(great).toMatchObject({ verdict: 'ready', strained: 0 });
  });

  it('missing data is never a strain, and load alone is not enough for "ready"', () => {
    const none = readinessV2({ asOf: ASOF, days: [], loads: [] });
    expect(none).toMatchObject({ verdict: 'unknown', strained: 0, judged: 0 });
    expect(none.signals).toHaveLength(5);
    expect(readinessV2({ asOf: ASOF, days: [], loads: loads() }).verdict).toBe('unknown');
  });

  it('counts load once: a high week alone is one signal', () => {
    expect(judge({ loads: loads(5) }).strained).toBe(1);
  });

  it('puts every value in its band as a 0-1 fraction', () => {
    for (const [, over] of ONE_SIGNAL) {
      for (const s of judge(over).signals) {
        if (s.position === null) continue;
        expect(s.position).toBeGreaterThanOrEqual(0);
        expect(s.position).toBeLessThanOrEqual(1);
      }
    }
  });
});

describe('easeWorkout guardrail', () => {
  const types: WorkoutType[] = [
    'rest',
    'recovery',
    'easy',
    'long',
    'race',
    'tempo',
    'threshold',
    'interval',
    'repetition',
    'cross_training',
  ];

  it('never adds time, distance or load, for any session, verdict and illness', () => {
    const verdicts = [
      judge(),
      judge(ONE_SIGNAL[0]?.[1]),
      judge({ days: history({ restingHr: 75, hrvMs: 20 }) }),
      judge({ illness: 'systemic' }),
      readinessV2({ asOf: ASOF, days: [], loads: [] }),
    ];
    for (const type of types) {
      for (const minutes of [10, 30, 40, 55, 150]) {
        const before = makeSession(type, type === 'rest' ? 0 : minutes, 3.3, { vdot: 50 });
        for (const r of verdicts) {
          for (const illness of ['none', 'above_neck', 'systemic', 'cardiac'] as const) {
            const after = easeWorkout(before, r, illness);
            const at = `${type} ${minutes} ${r.rule} ${illness}`;
            expect(after.targetDurationSec ?? 0, at).toBeLessThanOrEqual(
              before.targetDurationSec ?? 0,
            );
            expect(after.targetDistanceM ?? 0, at).toBeLessThanOrEqual(before.targetDistanceM ?? 0);
            expect(after.targetTss ?? 0, at).toBeLessThanOrEqual(before.targetTss ?? 0);
            if (r.verdict !== 'ease') expect(after, at).toBe(before);
          }
        }
      }
    }
  });
});
