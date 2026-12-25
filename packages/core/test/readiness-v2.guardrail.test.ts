// Readiness v2 may only keep or ease training. One odd signal alone does not
// cancel a session, except a raised resting HR: v2 is never less careful about
// it than v1 (docs/science/daniels.md#readiness).
import {
  type AcwrFlag,
  AthleteProfile,
  type CoachContext,
  type WorkoutType,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { enforceNextWorkoutReadiness } from '../src/coach/guardrail';
import { makeSession, proposeNextWorkout } from '../src/coach/planner';
import { easeWorkout } from '../src/coach/readiness-workout';
import { addDays } from '../src/science/dates';
import { isLowReadiness, readiness, restingHrTrend } from '../src/science/readiness';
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

  it('a raised resting HR eases alone', () => {
    const r = judge({ days: history({ restingHr: 65 }) });
    expect(r).toMatchObject({ verdict: 'ease', level: 'low', rule: 'resting_hr', strained: 1 });
    expect(easeWorkout(makeSession('threshold', 50, 3.3), r)).toMatchObject({
      type: 'recovery',
      targetDurationSec: 30 * 60,
    });
  });

  it.each(ONE_SIGNAL.slice(1))('%s alone, however far out, keeps the session', (_, over) => {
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
      judge(ONE_SIGNAL[1]?.[1]),
      judge({ days: history({ hrvMs: 20, sleepHours: 3 }) }),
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

describe('never less careful than readiness v1', () => {
  const profile = AthleteProfile.parse({ thresholdSpeedMps: 3.33 });
  /** 37 days of resting HR: a baseline around 50 with a spread, then the last week. */
  const heart = (spread: number, latest: number, week: number, gap: number): RecoveryDay[] =>
    Array.from({ length: 37 }, (_, n) => ({
      date: addDays(ASOF, -n),
      restingHr: n < 7 ? 50 + (n === gap ? latest : week) : 50 + (n % 2 ? spread : -spread),
    }))
      // The newest readings can be missing, and so can most of the baseline.
      .filter((_, n) => n >= gap && (gap < 2 || n % 3 === 0 || n < 7));

  const context = (tsb: number | undefined, flag: AcwrFlag, recent: number): CoachContext =>
    ({
      generatedAt: `${ASOF}T08:00:00Z`,
      today: ASOF,
      profile,
      ...(tsb === undefined ? {} : { fitness: { date: ASOF, ctl: 50, atl: 50 - tsb, tsb } }),
      acwr: { date: ASOF, acute: 1, chronic: 1, acwr: 1, flag },
      // Nothing, a hard run yesterday, a long run four days ago.
      recentActivities: [
        { date: addDays(ASOF, -1), distanceKm: 8, hardSec: 1200 },
        { date: addDays(ASOF, -4), distanceKm: 18, hardSec: 0 },
      ]
        .slice(recent, recent + 1)
        .map((a) => ({
          ...a,
          name: 'Run',
          sportType: 'run',
          durationSec: 3000,
          tss: 50,
          loadMethod: 'rtss',
        })),
    }) as unknown as CoachContext;

  /** The other v2 signals can say anything: good, bad or nothing. */
  const others: Array<[Partial<RecoveryDay>, Partial<ReadinessV2Input>]> = [
    [{}, {}],
    [
      { hrvMs: 60, sleepHours: 8 },
      { loads: loads(), selfReports: [report(5, 1, 1)] },
    ],
    [
      { hrvMs: 60, sleepHours: 8 },
      { loads: loads(4), selfReports: [report(1, 5, 5)] },
    ],
    [{}, { loads: loads(0.2), illness: 'above_neck' }],
  ];

  const HARD = new Set<WorkoutType>([
    'race',
    'tempo',
    'threshold',
    'interval',
    'repetition',
    'long',
  ]);

  it('eases at least as much wherever v1 eases for a raised resting HR', () => {
    let eased = 0;
    let byLoadAlone = 0;
    for (const spread of [0, 1, 2, 4]) {
      for (const latest of [-6, 0, 2, 3, 3.1, 4, 5, 5.1, 8, 15, 30]) {
        for (const week of [-3, 0, 3, 3.5, 6]) {
          for (const gap of [0, 1, 3, 6, 7]) {
            const base = heart(spread, latest, week, gap);
            const trend = restingHrTrend(
              base.map((d) => ({ date: d.date, restingHr: d.restingHr as number })),
              ASOF,
            );
            const v2s = others.map(([body, rest]) =>
              readinessV2({
                asOf: ASOF,
                days: base.map((d) => ({ ...d, ...body })),
                loads: [],
                ...rest,
              }),
            );
            for (const tsb of [undefined, 15, -9.9, -10.1, -20.1, -24, -25.1, -30.1, -45]) {
              for (const flag of ['low', 'ok', 'high', 'very_high'] as const) {
                const v1 = readiness({ rhr: trend, tsb, acwrFlag: flag });
                if (!isLowReadiness(v1)) continue;
                if (trend.flag !== 'elevated') byLoadAlone++;
                for (const v2 of v2s) {
                  const at = `${[spread, latest, week, gap, tsb, flag].join(' ')} ${v2.rule}`;
                  if (trend.flag === 'elevated') {
                    eased++;
                    // `level` low is what the plan rules read to move or ease a session.
                    if (v2.verdict !== 'ease' || v2.level !== 'low') expect.fail(at);
                  }
                  // The suggested workout: v1's own path against v2's, load alone included.
                  for (const recent of [0, 1, 2]) {
                    const plain = context(tsb, flag, recent);
                    const old = enforceNextWorkoutReadiness(
                      proposeNextWorkout({ ...plain, readiness: v1 }, profile),
                      v1,
                    );
                    const now = easeWorkout(proposeNextWorkout(plain, profile), v2);
                    const more =
                      HARD.has(now.type) ||
                      (old.type === 'recovery' && now.type !== 'recovery') ||
                      (now.targetDurationSec ?? 0) > (old.targetDurationSec ?? 0) ||
                      // v2 reads the threshold back from a pace in whole seconds: 1% for rounding.
                      (now.targetDistanceM ?? 0) > (old.targetDistanceM ?? 0) * 1.01 ||
                      (now.targetTss ?? 0) > (old.targetTss ?? 0);
                    if (more) expect.fail(`${at} v1 ${old.type} v2 ${now.type}`);
                  }
                }
              }
            }
          }
        }
      }
    }
    // The grid reaches both kinds of low v1 day.
    expect(eased).toBeGreaterThan(1000);
    expect(byLoadAlone).toBeGreaterThan(100);
  });
});
