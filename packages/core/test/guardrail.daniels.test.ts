/**
 * PLAN-012: Daniels' per-session intensity caps (DRF4 ch. 4 and 16) in the
 * plan guardrail, with repairs. Per-cap fixtures (exactly at the cap passes,
 * just over fails, in km and miles), then property tests: every library
 * workout trimmed to its week's caps, and every Daniels plan built from the
 * library repaired to a valid plan (AGENTS.md rule 2).
 */
import type {
  PlanWeek,
  SimpleStep,
  TrainingPlan,
  WorkoutStep,
  WorkoutSuggestion,
  WorkoutType,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  CAP_RULES,
  DANIELS_CAP_POLICY,
  DANIELS_WORKOUT_IDS,
  DANIELS_WORKOUTS,
  type DanielsWorkoutFamily,
  danielsVolumeCaps,
  danielsWorkout,
  danielsWorkoutOffered,
  flattenSteps,
  inBracket,
  makeSession,
  repairDanielsCaps,
  repairPlan,
  sessionCapFindings,
  sessionWorkVolume,
  trimSessionToCaps,
  validateDanielsCaps,
  validatePlan,
  withSteps,
  workoutsFor,
} from '../src/coach/index';
import { thresholdSpeedFromVdot } from '../src/science/index';

const MI = 1609.344;
const T = 3.33;
const START = '2026-07-13'; // a Monday

/** A leaf at a fixed pace (s/km). */
const at = (
  intensity: SimpleStep['intensity'],
  amount: { m?: number; sec?: number },
  pace: number,
  kind: SimpleStep['kind'] = 'work',
): SimpleStep => ({
  kind,
  intensity,
  ...(amount.m !== undefined ? { distanceM: amount.m } : {}),
  ...(amount.sec !== undefined ? { durationSec: amount.sec } : {}),
  paceRange: { fastSecPerKm: pace, slowSecPerKm: pace },
});
const jog = (amount: { m?: number; sec?: number }) => at('jog', amount, 330, 'recovery');
const rep = (repeat: number, ...steps: SimpleStep[]): WorkoutStep => ({ repeat, steps });
const wu: SimpleStep = at('E', { sec: 600 }, 330, 'warmup');

function session(type: WorkoutType, steps: WorkoutStep[]): WorkoutSuggestion {
  return withSteps(makeSession(type, 60, T), [wu, ...steps]);
}
const rules = (s: WorkoutSuggestion, weeklyM: number) =>
  sessionCapFindings(s, weeklyM).map((f) => f.rule);

describe('Daniels volume caps', () => {
  it('scale with the week and stop at the absolute ceilings', () => {
    expect(danielsVolumeCaps(60_000)).toMatchObject({
      longM: 18_000,
      mM: 18_000,
      tM: 6000,
      iM: 4800,
      rM: 3000,
    });
    const c80 = danielsVolumeCaps(80_000);
    expect(c80.longM).toBe(20_000);
    expect(c80.mM).toBe(16_000);
    const big = danielsVolumeCaps(300_000);
    expect(big).toMatchObject({ mM: 29_000, tM: 24_000, iM: 10_000, rM: 8000 });
    expect(DANIELS_CAP_POLICY.longRun.maxSec).toBe(150 * 60);
    expect(DANIELS_CAP_POLICY.m.maxSec).toBe(110 * 60);
  });
});

/** [name, session, weeklyM, rule]: the first passes at the cap, `over` fails with `rule`. */
type CapCase = {
  name: string;
  weeklyM: number;
  rule: string;
  at: WorkoutStep[];
  over: WorkoutStep[];
  type?: WorkoutType;
};

const CAP_CASES: CapCase[] = [
  // T: 10% of the week (pace slow enough that the 20 min floor does not bind).
  {
    name: 'T 10% of 60 km = 6 km',
    weeklyM: 60_000,
    rule: CAP_RULES.tCap,
    at: [at('T', { m: 6000 }, 240)],
    over: [at('T', { m: 6010 }, 240)],
  },
  {
    name: 'T 10% of 40 mi = 4 mi',
    weeklyM: 40 * MI,
    rule: CAP_RULES.tCap,
    at: [at('T', { m: 4 * MI }, 240)],
    over: [at('T', { m: 4 * MI + 10 }, 240)],
  },
  {
    name: 'T steady 20 min floor in a 30 km week',
    weeklyM: 30_000,
    rule: CAP_RULES.tCap,
    at: [at('T', { sec: 1200 }, 200)],
    over: [at('T', { sec: 1210 }, 200)],
  },
  {
    name: 'T 30 min as cruise intervals in a 20 mi week',
    weeklyM: 20 * MI,
    rule: CAP_RULES.tCap,
    at: [rep(3, at('T', { sec: 600 }, 200), jog({ sec: 60 }))],
    over: [rep(3, at('T', { sec: 610 }, 200), jog({ sec: 60 }))],
  },
  {
    name: 'T never over 24 km',
    weeklyM: 300_000,
    rule: CAP_RULES.tCap,
    at: [rep(4, at('T', { m: 6000 }, 200), jog({ sec: 60 }))],
    over: [rep(4, at('T', { m: 6005 }, 200), jog({ sec: 60 }))],
  },
  // M: min(29 km, 30% under 64 km / 20% from 64 km), and 110 min.
  {
    name: 'M 30% of 60 km = 18 km',
    weeklyM: 60_000,
    rule: CAP_RULES.mCap,
    at: [at('M', { m: 18_000 }, 240)],
    over: [at('M', { m: 18_010 }, 240)],
    type: 'tempo',
  },
  {
    name: 'M 20% of 50 mi = 10 mi',
    weeklyM: 50 * MI,
    rule: CAP_RULES.mCap,
    at: [at('M', { m: 10 * MI }, 240)],
    over: [at('M', { m: 10 * MI + 10 }, 240)],
    type: 'tempo',
  },
  {
    name: 'M never over 29 km',
    weeklyM: 200_000,
    rule: CAP_RULES.mCap,
    at: [at('M', { m: 29_000 }, 200)],
    over: [at('M', { m: 29_010 }, 200)],
    type: 'tempo',
  },
  {
    name: 'M never over 110 min',
    weeklyM: 200_000,
    rule: CAP_RULES.mTime,
    at: [at('M', { sec: 6600 }, 330)],
    over: [at('M', { sec: 6601 }, 330)],
    type: 'tempo',
  },
  // I: min(10 km, 8%); H counts 5 min as 1 mile.
  {
    name: 'I 8% of 100 km = 8 km',
    weeklyM: 100_000,
    rule: CAP_RULES.iCap,
    at: [rep(8, at('I', { m: 1000 }, 200), jog({ sec: 180 }))],
    over: [rep(8, at('I', { m: 1002 }, 200), jog({ sec: 180 }))],
    type: 'interval',
  },
  {
    name: 'H 8% of 50 mi = 4 mi = 20 min H',
    weeklyM: 50 * MI,
    rule: CAP_RULES.iCap,
    at: [rep(4, at('I', { sec: 300 }, 200), jog({ sec: 240 }))],
    over: [rep(4, at('I', { sec: 302 }, 200), jog({ sec: 240 }))],
    type: 'interval',
  },
  {
    name: 'I never over 10 km',
    weeklyM: 150_000,
    rule: CAP_RULES.iCap,
    at: [rep(10, at('I', { m: 1000 }, 200), jog({ sec: 180 }))],
    over: [rep(10, at('I', { m: 1002 }, 200), jog({ sec: 180 }))],
    type: 'interval',
  },
  {
    name: 'I bout <= 5 min + 10%',
    weeklyM: 150_000,
    rule: CAP_RULES.iBout,
    at: [rep(3, at('I', { sec: 330 }, 200), jog({ sec: 300 }))],
    over: [rep(3, at('I', { sec: 331 }, 200), jog({ sec: 300 }))],
    type: 'interval',
  },
  {
    name: 'I recovery never longer than the rep (+10%)',
    weeklyM: 150_000,
    rule: CAP_RULES.iRecovery,
    at: [rep(4, at('I', { sec: 180 }, 200), jog({ sec: 198 }))],
    over: [rep(4, at('I', { sec: 180 }, 200), jog({ sec: 199 }))],
    type: 'interval',
  },
  // R: min(8 km, 5%).
  {
    name: 'R 5% of 100 km = 5 km',
    weeklyM: 100_000,
    rule: CAP_RULES.rCap,
    at: [rep(10, at('R', { m: 500 }, 150), jog({ m: 500 }))],
    over: [rep(10, at('R', { m: 502 }, 150), jog({ m: 502 }))],
    type: 'repetition',
  },
  {
    name: 'R 5% of 40 mi = 2 mi',
    weeklyM: 40 * MI,
    rule: CAP_RULES.rCap,
    at: [rep(8, at('R', { m: 400 }, 150), jog({ m: 400 })), at('R', { m: 18 }, 150)],
    over: [rep(8, at('R', { m: 400 }, 150), jog({ m: 400 })), at('R', { m: 30 }, 150)],
    type: 'repetition',
  },
  {
    name: 'R never over 8 km',
    weeklyM: 200_000,
    rule: CAP_RULES.rCap,
    at: [rep(20, at('R', { m: 400 }, 150), jog({ m: 400 }))],
    over: [rep(20, at('R', { m: 401 }, 150), jog({ m: 401 }))],
    type: 'repetition',
  },
  {
    name: 'R bout <= 2 min + 10%',
    weeklyM: 200_000,
    rule: CAP_RULES.rBout,
    at: [rep(3, at('R', { sec: 132 }, 150), jog({ sec: 270 }))],
    over: [rep(3, at('R', { sec: 133 }, 150), jog({ sec: 270 }))],
    type: 'repetition',
  },
  {
    name: 'R recovery >= 2 x the rep (-10%)',
    weeklyM: 200_000,
    rule: CAP_RULES.rRecovery,
    at: [rep(4, at('R', { sec: 60 }, 150), jog({ sec: 110 }))],
    over: [rep(4, at('R', { sec: 60 }, 150), jog({ sec: 109 }))],
    type: 'repetition',
  },
  // I and R in one session: each at most half its cap.
  {
    name: 'I + R: I at most half of 8 km',
    weeklyM: 100_000,
    rule: CAP_RULES.irCombined,
    at: [
      rep(4, at('I', { m: 1000 }, 200), jog({ sec: 180 })),
      rep(4, at('R', { m: 400 }, 150), jog({ m: 400 })),
    ],
    over: [
      rep(4, at('I', { m: 1003 }, 200), jog({ sec: 180 })),
      rep(4, at('R', { m: 400 }, 150), jog({ m: 400 })),
    ],
    type: 'interval',
  },
];

describe('per-session caps: exactly at the cap passes, just over fails', () => {
  for (const c of CAP_CASES) {
    it(c.name, () => {
      const type = c.type ?? 'threshold';
      expect(rules(session(type, c.at), c.weeklyM)).toEqual([]);
      expect(rules(session(type, c.over), c.weeklyM)).toContain(c.rule);
      // The repair trims it back within every cap, at the same paces.
      const over = session(type, c.over);
      const t = trimSessionToCaps(over, c.weeklyM);
      expect(t.fixed).toContain(c.rule);
      const after =
        Math.max(0, c.weeklyM - (over.targetDistanceM ?? 0)) + (t.session.targetDistanceM ?? 0);
      expect(rules(t.session, after)).toEqual([]);
      const paces = new Set(flattenSteps(over.steps ?? []).map((s) => s.paceRange?.fastSecPerKm));
      for (const s of flattenSteps(t.session.steps ?? [])) {
        expect(paces.has(s.paceRange?.fastSecPerKm)).toBe(true);
      }
    });
  }

  it('strides (time R <= 30 s) never count as R work', () => {
    const s = withSteps(makeSession('easy', 35, T), [
      at('E', { sec: 1800 }, 330, 'steady'),
      rep(8, at('R', { sec: 20 }, 150), jog({ sec: 60 })),
    ]);
    expect(sessionWorkVolume(s.steps ?? []).R.volumeM).toBe(0);
    expect(sessionCapFindings(s, 10_000)).toEqual([]);
  });

  it('an E run under 30 min is a warning, not an error', () => {
    const short = withSteps(makeSession('easy', 29, T), [at('E', { sec: 1740 }, 330, 'steady')]);
    const ok = withSteps(makeSession('easy', 30, T), [at('E', { sec: 1800 }, 330, 'steady')]);
    expect(sessionCapFindings(short, 50_000)).toEqual([
      expect.objectContaining({ rule: CAP_RULES.eMin, severity: 'warning' }),
    ]);
    expect(sessionCapFindings(ok, 50_000)).toEqual([]);
  });

  it('a session without steps has no findings', () => {
    expect(sessionCapFindings(makeSession('interval', 90, T), 10_000)).toEqual([]);
  });
});

describe('repairs trim reps first, then rep length, never pace', () => {
  it('8 x 1000 m I in a 50 km week drops to 3 reps (the week shrinks with it)', () => {
    const s = session('interval', [rep(8, at('I', { m: 1000 }, 200), jog({ sec: 180 }))]);
    const { session: out, fixed } = trimSessionToCaps(s, 50_000);
    expect(fixed).toEqual([CAP_RULES.iCap]);
    const block = out.steps?.find((x) => 'repeat' in x) as { repeat: number; steps: SimpleStep[] };
    // 4 km cap -> 4 reps; the week is then ~44 km (cap 3.5 km) -> 3 reps.
    expect(block.repeat).toBe(3);
    expect(block.steps[0].distanceM).toBe(1000);
    expect(out.targetDistanceM).toBeLessThan(s.targetDistanceM ?? 0);
  });

  it('a continuous M block is shortened when there are no reps to drop', () => {
    const s = session('tempo', [at('M', { m: 30_000 }, 240)]);
    const { session: out, fixed } = trimSessionToCaps(s, 100_000);
    expect(fixed).toContain(CAP_RULES.mCap);
    const m = sessionWorkVolume(out.steps ?? []).M;
    expect(m.volumeM).toBeLessThanOrEqual(danielsVolumeCaps(100_000).mM + 1);
    expect(m.volumeM).toBeGreaterThan(15_000);
  });

  it('an over-long I rep becomes a 5 min-or-shorter rep, and its recovery follows', () => {
    const s = session('interval', [rep(3, at('I', { m: 2000 }, 200), jog({ sec: 400 }))]);
    const { session: out, fixed } = trimSessionToCaps(s, 150_000);
    expect(fixed).toEqual(expect.arrayContaining([CAP_RULES.iBout, CAP_RULES.iRecovery]));
    expect(sessionCapFindings(out, 150_000)).toEqual([]);
    const leaves = flattenSteps(out.steps ?? []);
    expect(leaves.find((l) => l.intensity === 'I')?.distanceM).toBe(1500);
  });

  it('returns the same session object when nothing is over a cap', () => {
    const s = session('interval', [rep(4, at('I', { m: 1000 }, 200), jog({ sec: 180 }))]);
    expect(trimSessionToCaps(s, 100_000).session).toBe(s);
  });
});

// --- Plan-level fixtures ---

type Entry = [number, WorkoutSuggestion];
/** A run of exactly `km` at `secPerKm` (default: the long-run pace at T). */
const runKm = (d: number, km: number, type: WorkoutType = 'easy', secPerKm?: number): Entry => {
  const base = makeSession(type, (km * 1000) / (T * 0.72) / 60, T);
  return [
    d,
    {
      ...base,
      targetDistanceM: km * 1000,
      ...(secPerKm ? { targetDurationSec: Math.round(km * secPerKm) } : {}),
    },
  ];
};
const off = (d: number): Entry => [d, makeSession('rest', 0, T)];

function week(n: number, entries: Entry[]): PlanWeek {
  return {
    weekNumber: n,
    phase: 'build',
    focus: 'test',
    days: entries.map(([day, s]) => ({ day, sessions: [s] })),
  };
}
function plan(weeks: PlanWeek[], methodology: 'daniels' | null = 'daniels'): TrainingPlan {
  return {
    id: 'plan-012',
    createdAt: '2026-07-09T00:00:00Z',
    ...(methodology ? { methodology } : {}),
    goal: { distance: 'marathon' },
    startDate: START,
    weeks,
  };
}
/** A week of `weeklyKm` with a long run of `longKm` and four equal easy runs. */
const longWeek = (weeklyKm: number, longKm: number, longSecPerKm?: number) => {
  const easy = (weeklyKm - longKm) / 4;
  return week(1, [
    off(1),
    runKm(2, easy),
    runKm(3, easy),
    runKm(4, easy),
    runKm(5, easy),
    off(6),
    runKm(7, longKm, 'long', longSecPerKm),
  ]);
};
const capRules = (p: TrainingPlan) =>
  validateDanielsCaps(p)
    .filter((v) => v.severity === 'error')
    .map((v) => v.rule);

describe('long-run cap (Daniels plans)', () => {
  it('60 km week -> 18 km (30%); 80 km week -> 20 km (25%)', () => {
    expect(capRules(plan([longWeek(60, 18)]))).toEqual([]);
    expect(capRules(plan([longWeek(60, 18.01)]))).toEqual([CAP_RULES.longCap]);
    expect(capRules(plan([longWeek(80, 20)]))).toEqual([]);
    expect(capRules(plan([longWeek(80, 20.01)]))).toEqual([CAP_RULES.longCap]);
  });

  it('in miles: 35 mi week -> 10.5 mi (30%); 50 mi week -> 12.5 mi (25%)', () => {
    const k = MI / 1000;
    expect(capRules(plan([longWeek(35 * k, 10.5 * k)]))).toEqual([]);
    expect(capRules(plan([longWeek(35 * k, 10.5 * k + 0.01)]))).toEqual([CAP_RULES.longCap]);
    expect(capRules(plan([longWeek(50 * k, 12.5 * k)]))).toEqual([]);
    expect(capRules(plan([longWeek(50 * k, 12.5 * k + 0.01)]))).toEqual([CAP_RULES.longCap]);
  });

  it('the 150 min ceiling binds for a slow runner', () => {
    // 100 km week: 25 km is within 25%, but at 6:30/km it takes 162.5 min.
    expect(capRules(plan([longWeek(100, 25, 360)]))).toEqual([]);
    expect(capRules(plan([longWeek(100, 25, 390)]))).toEqual([CAP_RULES.longTime]);
  });

  it('only applies to Daniels plans', () => {
    expect(capRules(plan([longWeek(60, 25)], null))).toEqual([]);
  });

  it('repair caps the long run and moves the excess to the easy runs (week within 5%)', () => {
    const p = plan([longWeek(60, 21)]);
    const { plan: out, fixed } = repairDanielsCaps(p);
    expect(fixed.map((f) => f.rule)).toEqual([CAP_RULES.longCap]);
    expect(capRules(out)).toEqual([]);
    const km = (w: PlanWeek) =>
      w.days.flatMap((d) => d.sessions).reduce((a, s) => a + (s.targetDistanceM ?? 0), 0);
    expect(Math.abs(km(out.weeks[0]) / km(p.weeks[0]) - 1)).toBeLessThan(0.05);
    const long = out.weeks[0].days.find((d) => d.day === 7)?.sessions[0];
    expect(long?.targetDistanceM).toBeLessThanOrEqual(18_000);
    expect(long?.targetDistanceM).toBeGreaterThan(17_500);
    expect(validatePlan(repairPlan(p).plan).valid).toBe(true);
  });

  it('repair caps a slow long run at 150 min', () => {
    const p = plan([longWeek(100, 25, 390)]);
    const ctx = { recentRuns: [{ date: '2026-07-10', distanceM: 25_000 }] };
    const { plan: out, fixed } = repairPlan(p, ctx);
    expect(fixed.map((f) => f.rule)).toContain(CAP_RULES.longTime);
    expect(out.weeks[0].days.find((d) => d.day === 7)?.sessions[0].targetDurationSec).toBe(9000);
    expect(validatePlan(out, ctx).valid).toBe(true);
  });
});

describe('weekly I sessions', () => {
  const iSession = () =>
    session('interval', [rep(4, at('I', { sec: 180 }, 200), jog({ sec: 150 }))]);
  const iWeek = (count: number) =>
    plan([
      week(1, [
        off(1),
        [2, iSession()],
        runKm(3, 10),
        [4, iSession()],
        runKm(5, 10),
        count > 2 ? [6, iSession()] : runKm(6, 10),
        runKm(7, 12, 'long'),
      ]),
    ]);

  it('at most two sessions with I work a week', () => {
    expect(capRules(iWeek(2))).toEqual([]);
    expect(capRules(iWeek(3))).toEqual([CAP_RULES.iSessions]);
  });

  it('repair downgrades the third to an easy run', () => {
    const { plan: out, fixed } = repairDanielsCaps(iWeek(3));
    expect(fixed.map((f) => f.rule)).toEqual([CAP_RULES.iSessions]);
    expect(out.weeks[0].days.find((d) => d.day === 6)?.sessions[0].type).toBe('easy');
    expect(capRules(out)).toEqual([]);
  });
});

describe('legacy plans are untouched', () => {
  it('no steps and no methodology: no cap findings, repair is the identity', () => {
    const p = plan([longWeek(60, 25)], null);
    expect(validateDanielsCaps(p)).toEqual([]);
    expect(repairDanielsCaps(p).plan).toBe(p);
  });

  it('a plan with structured sessions but no methodology gets the session caps only', () => {
    const p = plan(
      [
        week(1, [
          off(1),
          [2, session('interval', [rep(10, at('I', { m: 1000 }, 200), jog({ sec: 180 }))])],
          runKm(3, 8),
          runKm(4, 8),
          runKm(7, 25, 'long'),
        ]),
      ],
      null,
    );
    expect(capRules(p)).toEqual([CAP_RULES.iCap]);
    const { plan: out } = repairPlan(p);
    expect(capRules(out)).toEqual([]);
  });
});

// --- Property tests ---

const VDOTS = [30, 35, 40, 45, 50, 55, 60, 65, 70, 75, 80, 85];
const WEEKLY_KM = [30, 40, 50, 60, 70, 80, 90, 100, 110, 120, 130, 140];
const FAMILIES: DanielsWorkoutFamily[] = ['M', 'T', 'I', 'R', 'combo', 'strides'];

function workVolumes(s: WorkoutSuggestion) {
  return sessionWorkVolume(s.steps ?? []);
}

describe('guardrail property: every library workout fits the caps after trimming', {
  timeout: 60_000,
}, () => {
  it('every id x VDOT 30-85 x weekly 30-140 km in its bracket', () => {
    let checked = 0;
    let untouched = 0;
    for (const id of DANIELS_WORKOUT_IDS) {
      const def = DANIELS_WORKOUTS[id];
      for (const vdot of VDOTS) {
        if (!danielsWorkoutOffered(id, vdot)) continue;
        for (const weeklyKm of WEEKLY_KM) {
          if (!inBracket(def.bracket, weeklyKm)) continue;
          const w = danielsWorkout(id, { vdot, weeklyKm });
          const weeklyM = weeklyKm * 1000;
          const { session: out, fixed } = trimSessionToCaps(w, weeklyM);
          const ctx = JSON.stringify({ id, vdot, weeklyKm, fixed });
          const after =
            Math.max(0, weeklyM - (w.targetDistanceM ?? 0)) + (out.targetDistanceM ?? 0);
          expect(
            sessionCapFindings(out, after).filter((f) => f.severity === 'error'),
            ctx,
          ).toEqual([]);
          // Never more work, and never a new pace.
          const before = workVolumes(w);
          const now = workVolumes(out);
          for (const i of ['M', 'T', 'I', 'R'] as const) {
            expect(now[i].volumeM, ctx).toBeLessThanOrEqual(before[i].volumeM + 1e-6);
          }
          const paces = new Set(flattenSteps(w.steps ?? []).map((s) => s.paceRange?.fastSecPerKm));
          for (const s of flattenSteps(out.steps ?? [])) {
            expect(paces.has(s.paceRange?.fastSecPerKm), ctx).toBe(true);
          }
          if (fixed.length === 0) {
            expect(out, ctx).toBe(w);
            untouched++;
          }
          checked++;
        }
      }
    }
    expect(checked).toBeGreaterThan(1000);
    // Most of the library already fits its own bracket.
    expect(untouched / checked).toBeGreaterThan(0.5);
  });
});

/**
 * A Daniels week of `weeklyKm` around one library session: rest Monday, the
 * session Tuesday, four easy runs and a 25% long run on Sunday.
 */
function libraryPlan(id: string, vdot: number, weeklyKm: number) {
  const ts = thresholdSpeedFromVdot(vdot);
  const q = danielsWorkout(id, { vdot, weeklyKm });
  const qKm = (q.targetDistanceM ?? 0) / 1000;
  const longKm = q.type === 'long' ? 0 : weeklyKm * 0.25;
  const easyKm = Math.max(5, (weeklyKm - longKm - qKm) / 4);
  const run = (type: WorkoutType, km: number) => {
    const speed = ts * (type === 'long' ? 0.72 : 0.75);
    return makeSession(type, (km * 1000) / speed / 60, ts);
  };
  const days: Entry[] = [
    off(1),
    [2, q],
    [3, run('easy', easyKm)],
    [4, run('easy', easyKm)],
    [5, run('easy', easyKm)],
    [6, run('easy', easyKm)],
  ];
  if (longKm > 0) days.push([7, run('long', longKm)]);
  const p = plan([week(1, days)]);
  const longest = Math.max(
    ...p.weeks[0].days.flatMap((d) => d.sessions).map((s) => s.targetDistanceM ?? 0),
  );
  // A recent run as long as the plan's longest, so the spike rule stays out of the way.
  return { plan: p, ctx: { recentRuns: [{ date: '2026-07-10', distanceM: longest }] } };
}

describe('guardrail property: every Daniels plan built from the library repairs to a valid plan', {
  timeout: 120_000,
}, () => {
  it('library x weekly 30-140 km x VDOT 30-70: repairPlan fixes every cap it reports', () => {
    let plans = 0;
    for (const vdot of [30, 40, 50, 60, 70]) {
      for (const weeklyKm of WEEKLY_KM) {
        const ids = FAMILIES.flatMap((f) => workoutsFor(f, weeklyKm, { vdot }));
        for (const id of ids) {
          const { plan: p, ctx } = libraryPlan(id, vdot, weeklyKm);
          const before = validatePlan(p, ctx)
            .violations.filter((v) => v.severity === 'error' && v.rule.startsWith('daniels.'))
            .map((v) => v.rule);
          const { plan: out, fixed } = repairPlan(p, ctx);
          const v = validatePlan(out, ctx);
          const tag = JSON.stringify({ id, vdot, weeklyKm });
          expect(
            v.violations.filter((x) => x.severity === 'error'),
            tag,
          ).toEqual([]);
          const fixedRules = new Set(fixed.map((f) => f.rule));
          for (const r of before) expect(fixedRules.has(r), `${tag} ${r}`).toBe(true);
          plans++;
        }
      }
    }
    expect(plans).toBeGreaterThan(500);
  });
});
