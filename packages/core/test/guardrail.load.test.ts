import * as fs from 'node:fs';
import * as path from 'node:path';
import type {
  PlanPhase,
  PlanWeek,
  TrainingPlan,
  WorkoutStep,
  WorkoutSuggestion,
  WorkoutType,
} from '@stride/schemas';
import { TrainingPlan as TrainingPlanSchema } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  LOAD_GUARDRAIL_POLICY,
  LOAD_RULES,
  makeSession,
  repairPlan,
  sessionHardZone,
  singleRunLimitM,
  singleRunSpikes,
  validateDanielsLoad,
  validatePlan,
  withSteps,
} from '../src/coach/index';

const T = 3.33;
const START = '2026-07-13'; // a Monday: week 1 day 1

type Entry = [number, WorkoutSuggestion];
const rest = (d: number): Entry => [d, makeSession('rest', 0, T)];
const easy = (d: number, min = 40): Entry => [d, makeSession('easy', min, T)];
const sess = (d: number, type: WorkoutType, min: number): Entry => [d, makeSession(type, min, T)];
/** A run of exactly `km` (distance pinned; duration from the easy pace). */
const runKm = (d: number, km: number, type: WorkoutType = 'long'): Entry => [
  d,
  { ...makeSession(type, (km * 1000) / (T * 0.72) / 60, T), targetDistanceM: km * 1000 },
];

function week(
  n: number,
  entries: Entry[],
  extra: Partial<PlanWeek> = {},
  phase: PlanPhase = 'build',
): PlanWeek {
  return {
    weekNumber: n,
    phase,
    focus: 'test',
    days: entries.map(([day, s]) => ({ day, sessions: [s] })),
    ...extra,
  };
}

function daniels(weeks: PlanWeek[]): TrainingPlan {
  return {
    id: 'daniels-test',
    createdAt: '2026-07-09T00:00:00Z',
    methodology: 'daniels',
    goal: { distance: '10k' },
    startDate: START,
    weeks,
  };
}

const errors = (p: TrainingPlan, ctx = {}) =>
  validatePlan(p, ctx).violations.filter((v) => v.severity === 'error');
const rules = (p: TrainingPlan, ctx = {}) => errors(p, ctx).map((v) => v.rule);
const SPACING: string[] = [
  LOAD_RULES.z3Spacing,
  LOAD_RULES.z2Spacing,
  LOAD_RULES.backToBackQ,
  LOAD_RULES.longAfterQuality,
];
/** Only the hard-day spacing errors (the fixtures are not tuned for the other rules). */
const spacing = (p: TrainingPlan) => rules(p).filter((r) => SPACING.includes(r));

describe('single-run spike (Frandsen 2025)', () => {
  const history = (km: number) => ({ recentRuns: [{ date: '2026-07-05', distanceM: km * 1000 }] });
  /**
   * A full week (5 x 85 min easy, ~12.7 km each) ending in a long run of `km`;
   * the easy volume keeps a 21 km long run within Daniels' 25% cap (PLAN-012).
   */
  const oneRun = (km: number) =>
    daniels([
      week(1, [
        rest(1),
        easy(2, 85),
        easy(3, 85),
        easy(4, 85),
        easy(5, 85),
        easy(6, 85),
        runKm(7, km),
      ]),
    ]);
  /** Just one run, so the only baseline is the history. */
  const lone = (km: number) => daniels([week(1, [rest(1), runKm(7, km, 'easy')])]);

  it('a 21 km long run after a 30-day max of 18 km fails (+16.7%)', () => {
    const v = validatePlan(oneRun(21), history(18)).violations.filter(
      (x) => x.rule === LOAD_RULES.singleRunSpike,
    );
    expect(v).toHaveLength(1);
    expect(v[0]).toMatchObject({ severity: 'error', evidence: 'moderate', weekNumber: 1 });
    expect(v[0].message).toContain('16.7%');
    expect(v[0].message).toContain('19.8 km');
  });

  it('19.8 km after 18 km passes (exactly +10%)', () => {
    expect(singleRunLimitM(18_000)).toBeCloseTo(19_800, 6);
    expect(singleRunSpikes(oneRun(19.8), history(18))).toEqual([]);
    expect(validatePlan(oneRun(19.8), history(18)).valid).toBe(true);
  });

  it('5 km after 4.2 km passes via the +1 km floor; 5.3 km fails', () => {
    expect(singleRunLimitM(4200)).toBe(5200);
    expect(singleRunSpikes(lone(5), history(4.2))).toEqual([]);
    expect(singleRunSpikes(lone(5.3), history(4.2))).toHaveLength(1);
  });

  it('repair caps the session at the limit', () => {
    const { plan: fixedPlan, fixed } = repairPlan(oneRun(21), history(18));
    expect(fixed.some((f) => f.rule === LOAD_RULES.singleRunSpike)).toBe(true);
    const long = fixedPlan.weeks[0].days.find((d) => d.day === 7)?.sessions[0];
    expect(long?.targetDistanceM).toBeLessThanOrEqual(19_801);
    expect(long?.targetDistanceM).toBeGreaterThan(19_700);
    expect(validatePlan(fixedPlan, history(18)).valid).toBe(true);
  });

  it("counts the plan's own earlier runs and only the previous 30 days", () => {
    // Week 1: 10 km; week 2: 12 km (> 11 km limit) fails.
    const p = daniels([
      week(1, [rest(1), easy(3, 30), runKm(7, 10)]),
      week(2, [rest(1), easy(3, 30), runKm(7, 12)]),
    ]);
    const before = { recentRuns: [{ date: '2026-07-12', distanceM: 10_000 }] };
    expect(singleRunSpikes(p, before).map((c) => [c.weekNumber, c.limitM])).toEqual([[2, 11_000]]);
    // History older than 30 days is ignored: no baseline, nothing to check.
    const old = { recentRuns: [{ date: '2026-06-01', distanceM: 30_000 }] };
    expect(singleRunSpikes(lone(21), old)).toEqual([]);
  });

  it('rebuilds the long run gradually after a layoff', () => {
    const weeks = Array.from({ length: 6 }, (_, i) =>
      // Four 55 min easy runs keep a 12 km long run within Daniels' 30% cap (PLAN-012).
      week(i + 1, [
        rest(1),
        easy(2, 55),
        easy(3, 55),
        easy(4, 55),
        rest(5),
        easy(6, 55),
        runKm(7, 12),
      ]),
    );
    const { plan: p } = repairPlan(daniels(weeks), {
      recentRuns: [{ date: '2026-07-10', distanceM: 8000 }],
    });
    const longs = p.weeks.map(
      (w) => w.days.find((d) => d.day === 7)?.sessions[0].targetDistanceM ?? 0,
    );
    for (let i = 1; i < longs.length; i++) {
      expect(longs[i]).toBeLessThanOrEqual(singleRunLimitM(longs[i - 1]) + 1);
    }
    // Week 1 is capped near +10% of the longest recent run (8 km history, ~8.2 km easy days).
    expect(longs[0]).toBeLessThanOrEqual(9300);
    expect(longs[5]).toBeGreaterThan(longs[0]);
  });

  it('a race is never capped', () => {
    const p = daniels([week(1, [rest(1), easy(3, 30), runKm(7, 42.2, 'race')])]);
    expect(singleRunSpikes(p, history(18))).toEqual([]);
  });
});

describe('hard-day spacing (Stanley 2013)', () => {
  // Mon=1 Tue=2 Wed=3 Thu=4.
  it('I on Tue + R on Wed fails', () => {
    const p = daniels([
      week(1, [rest(1), sess(2, 'interval', 50), sess(3, 'repetition', 45), easy(5), easy(6)]),
    ]);
    expect(rules(p)).toContain(LOAD_RULES.z3Spacing);
  });

  it('I Tue + long run Wed fails', () => {
    const p = daniels([week(1, [rest(1), sess(2, 'interval', 50), sess(3, 'long', 80), easy(5)])]);
    const v = errors(p).filter((x) => SPACING.includes(x.rule));
    expect(v.map((x) => x.rule)).toEqual([LOAD_RULES.longAfterQuality]);
    expect(v[0].evidence).toBe('moderate');
  });

  it('T Tue + I Thu passes', () => {
    const p = daniels([
      week(1, [
        rest(1),
        sess(2, 'threshold', 50),
        easy(3),
        sess(4, 'interval', 50),
        easy(6),
        sess(7, 'long', 80),
      ]),
    ]);
    expect(spacing(p)).toEqual([]);
  });

  it('T Tue + T Wed fails as back-to-back Q', () => {
    const p = daniels([
      week(1, [rest(1), sess(2, 'threshold', 50), sess(3, 'threshold', 50), easy(5)]),
    ]);
    expect(rules(p)).toEqual([LOAD_RULES.backToBackQ]);
  });

  it('an explicit race-week back-to-back Q pair (I then T) passes', () => {
    const raceWeek = (allow: boolean) =>
      daniels([
        week(
          1,
          [
            rest(1),
            sess(2, 'interval', 45),
            sess(3, 'threshold', 40),
            easy(4, 30),
            rest(5),
            easy(6, 20),
            runKm(7, 10, 'race'),
          ],
          allow ? { allowBackToBackQ: true } : {},
          'taper',
        ),
      ]);
    expect(rules(raceWeek(true))).toEqual([]);
    expect(rules(raceWeek(false))).toEqual([LOAD_RULES.backToBackQ]);
  });

  it('allowBackToBackQ outside a race week does not exempt the pair', () => {
    const p = daniels([
      week(1, [rest(1), sess(2, 'interval', 45), sess(3, 'threshold', 40), easy(5)], {
        allowBackToBackQ: true,
      }),
    ]);
    expect(rules(p)).toEqual([LOAD_RULES.backToBackQ]);
  });

  it('checks across the week boundary', () => {
    const p = daniels([
      week(1, [rest(1), easy(3), sess(7, 'interval', 45)]),
      week(2, [sess(1, 'repetition', 45), rest(2), easy(4)]),
    ]);
    expect(rules(p)).toContain(LOAD_RULES.z3Spacing);
  });

  it('a long run over 90 min, or with M/T steps, counts as hard', () => {
    expect(sessionHardZone(makeSession('long', 80, T))).toBeUndefined();
    expect(sessionHardZone(makeSession('long', 100, T))).toBe('z2');
    const mSteps: WorkoutStep[] = [
      { kind: 'warmup', intensity: 'E', durationSec: 3000 },
      { kind: 'steady', intensity: 'M', durationSec: 1200 },
    ];
    expect(sessionHardZone(withSteps(makeSession('long', 70, T), mSteps))).toBe('z2');
    // Steps win over the type: an "interval" of only E is not hard.
    const eOnly: WorkoutStep[] = [{ kind: 'steady', intensity: 'E', durationSec: 2400 }];
    expect(sessionHardZone(withSteps(makeSession('interval', 40, T), eOnly))).toBeUndefined();
  });

  it('two hard sessions on the same day fail', () => {
    const p = daniels([
      {
        weekNumber: 1,
        phase: 'build',
        focus: 'test',
        days: [
          { day: 1, sessions: [makeSession('rest', 0, T)] },
          { day: 3, sessions: [makeSession('threshold', 40, T), makeSession('tempo', 30, T)] },
        ],
      },
    ]);
    expect(rules(p)).toContain(LOAD_RULES.z2Spacing);
  });

  it('repair fixes spacing (keeping the long run) and the plan validates', () => {
    const p = daniels([
      week(1, [
        rest(1),
        sess(2, 'interval', 50),
        sess(3, 'repetition', 45),
        easy(4),
        sess(5, 'threshold', 45),
        sess(6, 'long', 80),
        easy(7),
      ]),
    ]);
    const { plan: r, fixed } = repairPlan(p);
    expect(fixed.map((f) => f.rule)).toEqual(
      expect.arrayContaining([LOAD_RULES.z3Spacing, LOAD_RULES.longAfterQuality]),
    );
    expect(validatePlan(r).valid).toBe(true);
    const types = r.weeks[0].days.map((d) => d.sessions[0].type);
    expect(types).toEqual(['rest', 'interval', 'easy', 'easy', 'easy', 'long', 'easy']);
  });
});

describe('weekly warnings (weak evidence)', () => {
  const vol = (n: number, km: number, phase: PlanPhase = 'build') =>
    week(
      n,
      [
        rest(1),
        runKm(2, km / 4, 'easy'),
        runKm(4, km / 4, 'easy'),
        rest(5),
        runKm(6, km / 4, 'easy'),
        runKm(7, km / 4),
      ],
      {},
      phase,
    );

  it('two-week volume > 1.30x the prior two weeks warns', () => {
    const p = daniels([vol(1, 30), vol(2, 30), vol(3, 30), vol(4, 50)]);
    const w = validatePlan(p).violations.filter((v) => v.rule === LOAD_RULES.twoWeekVolume);
    expect(w).toHaveLength(1);
    expect(w[0]).toMatchObject({ severity: 'warning', evidence: 'weak', weekNumber: 4 });
    expect(daniels([vol(1, 30), vol(2, 30), vol(3, 30), vol(4, 48)]).weeks).toHaveLength(4);
    expect(
      validatePlan(daniels([vol(1, 30), vol(2, 30), vol(3, 30), vol(4, 48)])).violations.some(
        (v) => v.rule === LOAD_RULES.twoWeekVolume,
      ),
    ).toBe(false);
  });

  it('a 4th loading week without a >= 15% lighter week warns; a deload resets it', () => {
    const steady = daniels([vol(1, 30), vol(2, 30), vol(3, 30), vol(4, 30)]);
    const w = validatePlan(steady).violations.filter((v) => v.rule === LOAD_RULES.deloadCadence);
    expect(w).toMatchObject([{ severity: 'warning', evidence: 'weak', weekNumber: 4 }]);
    const withDeload = daniels([
      vol(1, 30),
      vol(2, 30),
      vol(3, 30),
      vol(4, 25, 'recovery'),
      vol(5, 30),
    ]);
    expect(
      validatePlan(withDeload).violations.some((v) => v.rule === LOAD_RULES.deloadCadence),
    ).toBe(false);
  });

  it('Z1 share under 70% of running time warns', () => {
    const hardWeek = daniels([
      week(1, [
        rest(1),
        sess(2, 'threshold', 60),
        easy(3, 30),
        sess(4, 'interval', 60),
        easy(5, 30),
        sess(7, 'tempo', 40),
      ]),
    ]);
    const v = validatePlan(hardWeek).violations.filter((x) => x.rule === LOAD_RULES.z1Share);
    expect(v).toMatchObject([{ severity: 'warning', evidence: 'weak', weekNumber: 1 }]);
    // Warnings never invalidate a plan.
    expect(v.every((x) => x.severity === 'warning')).toBe(true);
  });

  it('warnings are never repaired', () => {
    const p = daniels([vol(1, 30), vol(2, 30), vol(3, 30), vol(4, 30)]);
    expect(repairPlan(p).fixed).toEqual([]);
  });
});

describe('policy and scope', () => {
  it('every rule carries its evidence rating; only weak rules are warnings', () => {
    for (const entry of Object.values(LOAD_GUARDRAIL_POLICY)) {
      expect(entry.severity).toBe(entry.evidence === 'weak' ? 'warning' : 'error');
      expect(entry.source.length).toBeGreaterThan(0);
    }
  });

  it('legacy plans (no methodology) get no load findings and keep the legacy back-to-back rule', () => {
    const legacy: TrainingPlan = {
      ...daniels([week(1, [rest(1), sess(2, 'interval', 50), sess(3, 'long', 80), easy(5)])]),
      methodology: undefined,
    };
    const v = validatePlan(legacy).violations;
    expect(v.some((x) => x.rule.startsWith('load.'))).toBe(false);
    expect(v.every((x) => x.evidence === undefined)).toBe(true);
  });

  it('ACWR is not used to fail or repair any plan', () => {
    const dir = path.join(__dirname, '..', 'src', 'coach');
    for (const f of ['guardrail.ts', 'guardrail-daniels.ts']) {
      const src = fs.readFileSync(path.join(dir, f), 'utf8');
      expect(src).not.toMatch(/import[^;]*acwr/i);
      expect(src).not.toMatch(/buildAcwrSeries|acwrFlag/);
    }
  });

  it('the schema accepts methodology, allowBackToBackQ and evidence additively', () => {
    const p = daniels([week(1, [rest(1), easy(3)], { allowBackToBackQ: true })]);
    expect(TrainingPlanSchema.parse(p).methodology).toBe('daniels');
    expect(validateDanielsLoad(p)).toEqual([]);
  });
});

// --- Guardrail property test (AGENTS.md rule 2) ---

/** mulberry32: tiny seeded PRNG in [0, 1). */
function rng(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const I_STEPS: WorkoutStep[] = [
  { kind: 'warmup', intensity: 'E', durationSec: 900 },
  {
    repeat: 5,
    steps: [
      { kind: 'work', intensity: 'I', durationSec: 180 },
      { kind: 'recovery', intensity: 'jog', durationSec: 150 },
    ],
  },
  { kind: 'cooldown', intensity: 'E', durationSec: 900 },
];

/**
 * A plausible builder output: day 1 rest, five or six runs (any type, a few
 * structured), a long run or easy run on day 7 and the race closing the last
 * week, random volumes week to week, random race-week Q pairs.
 */
function randomPlan(r: () => number): {
  plan: TrainingPlan;
  recentRuns: { date: string; distanceM: number }[];
} {
  const pick = <X>(xs: X[]): X => xs[Math.floor(r() * xs.length)];
  const nWeeks = 3 + Math.floor(r() * 10);
  const types: WorkoutType[] = [
    'easy',
    'easy',
    'recovery',
    'long',
    'tempo',
    'threshold',
    'interval',
    'repetition',
  ];
  const weeks: PlanWeek[] = [];
  for (let n = 1; n <= nWeeks; n++) {
    const scale = 0.7 + r() * 0.9;
    const entries: Entry[] = [rest(1)];
    for (let d = 2; d <= 7; d++) {
      const last = d === 7 && n === nWeeks;
      const type = last
        ? 'race'
        : d === 7
          ? pick<WorkoutType>(['long', 'long', 'easy'])
          : pick(types);
      const min = type === 'long' ? 60 + r() * 90 : 25 + r() * 40;
      let s = makeSession(type, min * scale, T);
      if (type === 'interval' && r() < 0.5) s = withSteps(s, I_STEPS);
      entries.push([d, s]);
    }
    weeks.push(
      week(
        n,
        entries,
        r() < 0.2 ? { allowBackToBackQ: true } : {},
        pick<PlanPhase>(['base', 'build', 'peak', 'recovery', 'taper']),
      ),
    );
  }
  const recentRuns = r() < 0.7 ? [{ date: '2026-07-01', distanceM: 4000 + r() * 20_000 }] : [];
  return { plan: daniels(weeks), recentRuns };
}

describe('guardrail property: every repaired Daniels plan passes validatePlan', () => {
  // Deterministic (seeded RNG) but CPU-bound: ~0.6 s alone, yet it hit Vitest's
  // 5 s default under `pnpm coverage` on a loaded CI runner (5.07 s). A slow
  // test is not a flaky one, so it gets an explicit budget, not a quarantine
  // (docs/testing/flaky-tests.md, "Slow is not flaky").
  it('300 random plans (half seeded with CTL/ATL): repairPlan output has no error-level violations', {
    timeout: 30_000,
  }, () => {
    const r = rng(595);
    for (let k = 0; k < 300; k++) {
      const { plan, recentRuns } = randomPlan(r);
      const ctx =
        k % 2 === 0
          ? { recentRuns }
          : {
              recentRuns,
              seedCtl: 20 + (k % 40),
              seedAtl: 25,
              experienceLevel: 'intermediate' as const,
            };
      const { plan: repaired } = repairPlan(plan, ctx);
      const v = validatePlan(repaired, ctx);
      expect({ k, errors: v.violations.filter((x) => x.severity === 'error') }).toEqual({
        k,
        errors: [],
      });
      // Repair never lengthens a run.
      const before = plan.weeks.flatMap((w) => w.days.flatMap((d) => d.sessions));
      const after = repaired.weeks.flatMap((w) => w.days.flatMap((d) => d.sessions));
      expect(after.length).toBe(before.length);
    }
  });
});
