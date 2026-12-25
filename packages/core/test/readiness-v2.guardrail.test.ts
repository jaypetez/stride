// Readiness v2 may only keep or ease training. One odd signal alone does not
// cancel a session, except a raised resting HR. v2 is never less careful than
// v1, for a suggested or a planned session (docs/science/daniels.md#readiness).
import {
  type AcwrFlag,
  AthleteProfile,
  type CoachContext,
  type WorkoutType,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { enforceNextWorkoutReadiness } from '../src/coach/guardrail';
import { applyReadinessToPlan } from '../src/coach/index';
import { makeSession, proposeNextWorkout } from '../src/coach/planner';
import { easeWorkout } from '../src/coach/readiness-workout';
import { readinessByDate } from '../src/plan-disruption-view';
import { addDays } from '../src/science/dates';
import { isLowReadiness, readiness, restingHrTrend } from '../src/science/readiness';
import {
  type LoadDay,
  type ReadinessV2Input,
  type RecoveryDay,
  readinessV2,
  type SelfReport,
} from '../src/science/readiness-v2';
import { handPlan } from './disruptions.fixtures';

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

  it("poor form with a high load ratio eases by v1's limits; either one alone does not", () => {
    const at = (tsb: number, acwrFlag: AcwrFlag) => judge({ form: { tsb, acwrFlag } });
    expect(at(-30.1, 'high')).toMatchObject({
      verdict: 'ease',
      rule: 'form_and_load',
      strained: 0,
    });
    expect(at(-20.1, 'very_high').rule).toBe('form_and_load');
    for (const r of [at(-60, 'ok'), at(20, 'very_high'), at(-30, 'high'), at(-20, 'very_high')]) {
      expect(r).toMatchObject({ verdict: 'ready', backOff: false });
    }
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

  it('gives the all-clear only with a reading from today', () => {
    const fine = [report(5, 1, 1)];
    for (const gap of [1, 2, 6]) {
      for (const selfReports of [[], fine]) {
        const r = judge({ days: history().slice(gap), selfReports });
        expect(r).toMatchObject({ verdict: 'unknown', rule: 'no_reading_today', strained: 0 });
      }
    }
    // Any one of the three is enough, a night by the day it ended.
    for (const today of [{ restingHr: 50 }, { hrvMs: 60 }, { sleepHours: 7.5 }]) {
      const days = [{ date: ASOF, ...today }, ...history().slice(1)];
      expect(judge({ days }).verdict).toBe('ready');
    }
    // Without a wearable, how the runner feels is enough, as before.
    expect(judge({ days: [], selfReports: fine }).verdict).toBe('ready');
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
      judge({ form: { tsb: -40, acwrFlag: 'very_high' } }),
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

  /** v1's input range: every resting-HR state, form band and workload flag. */
  const HEARTS = [0, 1, 4].flatMap((spread) =>
    [-6, 0, 3, 3.1, 5, 5.1, 15].flatMap((latest) =>
      [0, 3.5, 6].flatMap((week) =>
        [0, 1, 6, 7].map((gap) => ({
          at: `spread ${spread} latest ${latest} week ${week} gap ${gap}`,
          base: heart(spread, latest, week, gap),
        })),
      ),
    ),
  );
  const TSB = [undefined, 15, -9.9, -10.1, -20, -20.1, -24, -25.1, -30, -30.1, -45];
  const FLAGS = ['low', 'ok', 'high', 'very_high'] as const;
  const FORMS = TSB.flatMap((tsb) => FLAGS.map((acwrFlag) => ({ tsb, acwrFlag })));
  const wellnessOf = (base: RecoveryDay[]) =>
    base.map((d) => ({ date: d.date, restingHr: d.restingHr as number }));

  it('a suggested session is eased at least as much, over the whole v1 grid', () => {
    let raised = 0;
    let byLoadAlone = 0;
    for (const { at, base } of HEARTS) {
      const trend = restingHrTrend(wellnessOf(base), ASOF);
      for (const form of FORMS) {
        const v1 = readiness({ rhr: trend, ...form });
        if (!isLowReadiness(v1)) continue;
        if (trend.flag === 'elevated') raised++;
        else byLoadAlone++;
        for (const [body, rest] of others) {
          const days = base.map((d) => ({ ...d, ...body }));
          const v2 = readinessV2({ asOf: ASOF, days, loads: [], ...rest, form });
          const where = `${at} ${form.tsb} ${form.acwrFlag} ${v2.rule}`;
          // `level` low is what the plan rules read to move or ease a session.
          if (v2.verdict !== 'ease' || v2.level !== 'low') expect.fail(where);
          for (const recent of [0, 1, 2]) {
            const plain = context(form.tsb, form.acwrFlag, recent);
            const old = enforceNextWorkoutReadiness(
              proposeNextWorkout({ ...plain, readiness: v1 }, profile),
              v1,
            );
            // The app's v2 suggestion takes its load ratio from runs alone: worst case, that one is low.
            for (const flag of [form.acwrFlag, 'low'] as const) {
              const suggested = proposeNextWorkout(context(form.tsb, flag, recent), profile);
              const now = easeWorkout(suggested, v2);
              const more =
                HARD.has(now.type) ||
                (old.type === 'recovery' && now.type !== 'recovery') ||
                (now.targetDurationSec ?? 0) > (old.targetDurationSec ?? 0) ||
                // v2 reads the threshold back from a pace in whole seconds: 1% for rounding.
                (now.targetDistanceM ?? 0) > (old.targetDistanceM ?? 0) * 1.01 ||
                (now.targetTss ?? 0) > (old.targetTss ?? 0);
              if (more) expect.fail(`${where} v1 ${old.type} v2 ${now.type}`);
            }
          }
        }
      }
    }
    // The grid reaches both kinds of low v1 day.
    expect(raised).toBeGreaterThan(1000);
    expect(byLoadAlone).toBeGreaterThan(100);
  }, 30_000);

  /** Weeks of every shape, with and without room to defer. */
  const WEEKS = [
    'RQEEERL',
    'REEQEEL',
    'REQEEEL',
    'EQEQEEL',
    'EEEQRQE',
    'QEEQEEL',
    'REEEQEL',
    'RQRQRQL',
  ];

  it('a missing reading from today only ever takes the all-clear away, over the whole v1 grid', () => {
    const rules = new Set<string>();
    for (const { at, base } of HEARTS) {
      const today = base.some((d) => d.date === ASOF);
      for (const form of FORMS) {
        for (const [body, rest] of others) {
          const days = base.map((d) => ({ ...d, ...body }));
          const v2 = readinessV2({ asOf: ASOF, days, loads: loads(), ...rest, form });
          const where = `${at} ${form.tsb} ${form.acwrFlag} ${v2.rule}`;
          rules.add(v2.rule);
          const care = v2.strained > 0 || v2.backOff || rest.illness !== undefined;
          // Anything that asks for care wins over the missing reading.
          if (care !== (v2.verdict === 'ease' || v2.verdict === 'watch')) expect.fail(where);
          const body3 = v2.signals.slice(0, 3).some((s) => s.status !== 'no_data');
          if (v2.verdict === 'ready' && body3 && !today) expect.fail(where);
          if (v2.rule === 'no_reading_today' && (today || !body3)) expect.fail(where);
        }
      }
    }
    expect(rules).toContain('no_reading_today');
    expect(rules).toContain('all_normal');
  }, 30_000);

  it('every day v1 calls low for the plan is low in v2, over the whole v1 grid', () => {
    let low = 0;
    for (const { at, base } of HEARTS) {
      const wellness = wellnessOf(base);
      const trend = restingHrTrend(wellness, ASOF);
      for (const [n, form] of FORMS.entries()) {
        const v1 = readinessByDate(wellness, ASOF, readiness({ rhr: trend, ...form }));
        const [body, rest] = others[n % others.length] ?? [{}, {}];
        const days = base.map((d) => ({ ...d, ...body }));
        for (const [date, day] of Object.entries(v1)) {
          if (day?.level !== 'low') continue;
          low++;
          // As the app: each past day as it was known, form and load ratio for today only.
          const own = date === ASOF ? { form } : {};
          const v2 = readinessV2({ asOf: date, days, loads: [], ...rest, ...own });
          if (v2.level !== 'low') expect.fail(`${at} ${form.tsb} ${form.acwrFlag} ${date}`);
        }
      }
    }
    expect(low).toBeGreaterThan(1000);
  }, 30_000);

  it('more low days never ease a planned session less: every pattern of a week, every superset', () => {
    // With the test above: v2's low days hold v1's, so where v1 defers, eases or deloads, v2 does at least as much.
    const moves = new Set<string>();
    for (const shape of WEEKS) {
      const plan = handPlan([shape, shape, 'REEEERX']);
      for (const dow of [1, 3, 4, 5]) {
        const asOf = addDays(plan.startDate, 7 + dow);
        // Bit k: the day k days before asOf is low.
        const results = Array.from({ length: 128 }, (_, bits) => {
          const readiness = Object.fromEntries(
            Array.from({ length: 7 }, (_, k) => [
              addDays(asOf, -k),
              { level: (bits >> k) & 1 ? ('low' as const) : ('high' as const), score: 0 },
            ]),
          );
          const r = applyReadinessToPlan(plan, null, { asOf, readiness });
          const sessions = r.plan?.weeks[1]?.days[dow]?.sessions ?? [];
          return {
            ...r,
            hard: sessions.filter((w) => HARD.has(w.type)).length,
            seconds: sessions.reduce((sum, w) => sum + (w.targetDurationSec ?? 0), 0),
          };
        });
        for (const [v1, old] of results.entries()) {
          if (!old.deferred && !old.deload) continue;
          moves.add(old.deload ? 'deload' : old.deferred?.to ? 'moved' : 'eased');
          for (const [v2, now] of results.entries()) {
            if ((v1 & v2) !== v1) continue;
            const at = `${shape} day ${dow} v1 ${v1.toString(2)} v2 ${v2.toString(2)}`;
            if (old.deload && !now.deload) expect.fail(`${at}: v1 deloads the week`);
            if (!now.deferred && !now.deload) expect.fail(`${at}: v1 defers`);
            if (now.hard > old.hard) expect.fail(`${at}: harder today`);
            // The deload rescales a different session, so whole-second rounding can differ.
            if (now.seconds > old.seconds + 5) expect.fail(`${at}: longer today`);
          }
        }
      }
    }
    expect([...moves].sort()).toEqual(['deload', 'eased', 'moved']);
  });
});
