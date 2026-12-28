import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  type Activity,
  AthleteProfile,
  PlanProgress,
  type PlanProgressOverride,
  TrainingPlan,
  type WorkoutStep,
  type WorkoutSuggestion,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { validatePlan } from '../src/coach/guardrail';
import {
  COMPLETED_MIN_RATIO,
  coverageRatio,
  intensityLevelOf,
  MATCH_WINDOW_DAYS,
  matchActivityToSession,
  matchPlan,
  mondayOnOrBefore,
  PARTIAL_MIN_RATIO,
  plannedIntensityLevel,
  planSessions,
  QUALITY_SHARE_MIN,
  sessionKey,
  summarizeProgress,
} from '../src/coach/matching';
import { makeSession } from '../src/coach/planner';
import { withSteps } from '../src/coach/steps';
import { demoPlanProgressView, demoProgressPlan } from '../src/plan-progress-view';

// PLAN-030 (and ENGINE-006's matcher spec): match activities to planned sessions.

const PROFILE = AthleteProfile.parse({ thresholdSpeedMps: 3.33, lthr: 165, maxHr: 188 });
const TS = 3.33;
const ASOF = '2026-07-20T06:00:00Z';

/** A one-week plan Mon 2026-07-06..Sun 07-12 with the given sessions per weekday (1..7). */
function plan(byDay: Record<number, WorkoutSuggestion[]>, id = 'plan-test'): TrainingPlan {
  const days = Array.from({ length: 7 }, (_, i) => {
    const date = `2026-07-${String(6 + i).padStart(2, '0')}`;
    const sessions = (byDay[i + 1] ?? [makeSession('rest', 0, TS)]).map((s) => ({ ...s, date }));
    return { day: i + 1, date, sessions };
  });
  return TrainingPlan.parse({
    id,
    createdAt: '2026-07-01T00:00:00Z',
    goal: { distance: '10k' },
    startDate: '2026-07-06',
    weeks: [{ weekNumber: 1, phase: 'base', focus: 'test', days }],
  });
}

/** An easy run: `km` at 5:30/km and HR 140 (easy vs LTHR 165), unless overridden. */
function run(
  id: string,
  date: string,
  km: number,
  o: { secPerKm?: number; hr?: number; time?: string; sport?: Activity['sportType'] } = {},
): Activity {
  const movingTime = Math.round(km * (o.secPerKm ?? 330));
  return {
    id,
    source: 'strava',
    sportType: o.sport ?? 'run',
    name: 'Run',
    startDate: `${date}T${o.time ?? '07:00:00'}Z`,
    startDateLocal: `${date}T${o.time ?? '07:00:00'}`,
    distance: km * 1000,
    movingTime,
    elapsedTime: movingTime,
    totalElevationGain: 0,
    averageSpeed: (km * 1000) / movingTime,
    averageHeartrate: o.hr ?? 140,
    hasHeartrate: true,
    trainer: false,
    manual: false,
  };
}

/** An easy session with an explicit 8 km / 44 min target. */
function easy8(): WorkoutSuggestion {
  return { ...makeSession('easy', 44, TS), targetDistanceM: 8000, targetDurationSec: 2640 };
}

const INTERVAL_STEPS: WorkoutStep[] = [
  { kind: 'warmup', intensity: 'E', durationSec: 900 },
  {
    repeat: 5,
    steps: [
      { kind: 'work', intensity: 'I', durationSec: 180 },
      { kind: 'recovery', intensity: 'jog', durationSec: 120 },
    ],
  },
  { kind: 'cooldown', intensity: 'E', durationSec: 600 },
];

function statusOf(p: PlanProgress, key: string) {
  return p.entries.find((e) => e.key === key);
}

describe('intensity ladder', () => {
  it('splits by the quality share', () => {
    expect(intensityLevelOf({ easy: 0, moderate: 0, hard: 0 })).toBe(0);
    expect(intensityLevelOf({ easy: 95, moderate: 3, hard: 2 })).toBe(0);
    expect(intensityLevelOf({ easy: 80, moderate: 20, hard: 0 })).toBe(1);
    expect(intensityLevelOf({ easy: 80, moderate: 10, hard: 10 })).toBe(2);
    expect(QUALITY_SHARE_MIN).toBe(0.1);
  });

  it('plans from steps, else the label, else the type', () => {
    expect(plannedIntensityLevel(withSteps(makeSession('interval', 50, TS), INTERVAL_STEPS))).toBe(
      2,
    );
    const strides = withSteps(makeSession('easy', 40, TS), [
      { kind: 'steady', intensity: 'E', durationSec: 2300 },
      { repeat: 4, steps: [{ kind: 'work', intensity: 'R', durationSec: 20 }] },
    ]);
    expect(plannedIntensityLevel(strides)).toBe(0);
    expect(plannedIntensityLevel(makeSession('tempo', 40, TS))).toBe(1); // label M
    expect(plannedIntensityLevel(makeSession('interval', 40, TS))).toBe(2); // label I
    const { label: _l, ...noLabel } = makeSession('repetition', 40, TS);
    expect(plannedIntensityLevel(noLabel)).toBe(2); // type
  });

  it('coverage is the higher of distance and duration, 1 with no targets', () => {
    expect(coverageRatio(easy8(), 4000, 2640)).toBe(1);
    expect(coverageRatio(easy8(), 6000, 1000)).toBe(0.75);
    expect(coverageRatio({ ...easy8(), targetDistanceM: 0, targetDurationSec: 0 }, 1, 1)).toBe(1);
  });
});

describe('matchPlan: the table', () => {
  const cases: Array<{
    name: string;
    plan: TrainingPlan;
    activities: Activity[];
    overrides?: PlanProgressOverride[];
    expected: Record<string, { status: string; activityId?: string } | undefined>;
  }> = [
    {
      name: 'same day: a full easy run completes the session',
      plan: plan({ 2: [easy8()] }),
      activities: [run('a', '2026-07-07', 8)],
      expected: { '2026-07-07.0': { status: 'completed', activityId: 'a' } },
    },
    {
      name: '+1 day: a run the next day still matches',
      plan: plan({ 2: [easy8()] }),
      activities: [run('a', '2026-07-08', 8)],
      expected: { '2026-07-07.0': { status: 'completed', activityId: 'a' } },
    },
    {
      name: '-1 day: a run the day before still matches',
      plan: plan({ 2: [easy8()] }),
      activities: [run('a', '2026-07-06', 8)],
      expected: { '2026-07-07.0': { status: 'completed', activityId: 'a' } },
    },
    {
      name: '±2 days: out of the window, so missed',
      plan: plan({ 2: [easy8()] }),
      activities: [run('a', '2026-07-09', 8)],
      expected: { '2026-07-07.0': { status: 'missed' } },
    },
    {
      name: 'same day beats the next day',
      plan: plan({ 2: [easy8()] }),
      activities: [run('next', '2026-07-08', 8), run('same', '2026-07-07', 7)],
      expected: { '2026-07-07.0': { status: 'completed', activityId: 'same' } },
    },
    {
      name: 'two runs one day, one session: the closer one matches, the other is unused',
      plan: plan({ 2: [easy8()] }),
      activities: [
        run('am', '2026-07-07', 4, { time: '06:00:00' }),
        run('pm', '2026-07-07', 7.5, { time: '18:00:00' }),
      ],
      expected: { '2026-07-07.0': { status: 'completed', activityId: 'pm' } },
    },
    {
      name: 'two runs one day, two sessions (a double): each takes one',
      plan: plan({
        2: [easy8(), { ...makeSession('recovery', 22, TS), targetDistanceM: 4000 }],
      }),
      activities: [
        run('am', '2026-07-07', 8, { time: '06:00:00' }),
        run('pm', '2026-07-07', 4, { time: '18:00:00' }),
      ],
      expected: {
        '2026-07-07.0': { status: 'completed', activityId: 'am' },
        '2026-07-07.1': { status: 'completed', activityId: 'pm' },
      },
    },
    {
      name: 'partial: 40-80% of the planned distance and duration',
      plan: plan({ 2: [easy8()] }),
      activities: [run('a', '2026-07-07', 5)],
      expected: { '2026-07-07.0': { status: 'partial', activityId: 'a' } },
    },
    {
      name: 'below 40%: no match, so missed',
      plan: plan({ 2: [easy8()] }),
      activities: [run('a', '2026-07-07', 2)],
      expected: { '2026-07-07.0': { status: 'missed' } },
    },
    {
      name: 'partial: full length but one zone lower than planned',
      plan: plan({ 4: [withSteps(makeSession('interval', 50, TS), INTERVAL_STEPS)] }),
      activities: [run('a', '2026-07-09', 9.2, { hr: 155 })], // moderate (0.94 LTHR)
      expected: { '2026-07-09.0': { status: 'partial', activityId: 'a' } },
    },
    {
      name: 'a hard interval run completes the interval session',
      plan: plan({ 4: [withSteps(makeSession('interval', 50, TS), INTERVAL_STEPS)] }),
      activities: [run('a', '2026-07-09', 10, { hr: 172, secPerKm: 300 })],
      expected: { '2026-07-09.0': { status: 'completed', activityId: 'a' } },
    },
    {
      name: 'harder than planned still completes an easy session',
      plan: plan({ 2: [easy8()] }),
      activities: [run('a', '2026-07-07', 8, { hr: 172 })],
      expected: { '2026-07-07.0': { status: 'completed', activityId: 'a' } },
    },
    {
      name: 'missed: the day ended with no run; rest days get no entry',
      plan: plan({ 2: [easy8()], 4: [easy8()] }),
      activities: [run('a', '2026-07-07', 8)],
      expected: {
        '2026-07-07.0': { status: 'completed', activityId: 'a' },
        '2026-07-09.0': { status: 'missed' },
        '2026-07-06.0': undefined,
      },
    },
    {
      name: 'a ride never fulfils a running session',
      plan: plan({ 2: [easy8()] }),
      activities: [{ ...run('a', '2026-07-07', 30), sportType: 'other' }],
      expected: { '2026-07-07.0': { status: 'missed' } },
    },
    {
      name: 'one activity fulfils at most one session (ties go to the earliest session)',
      plan: plan({ 2: [easy8()], 4: [easy8()] }),
      activities: [run('a', '2026-07-08', 8)],
      expected: {
        '2026-07-07.0': { status: 'completed', activityId: 'a' },
        '2026-07-09.0': { status: 'missed' },
      },
    },
    {
      name: 'override: skipped wins and frees the run for the neighbouring session',
      plan: plan({ 2: [easy8()], 3: [easy8()] }),
      activities: [run('a', '2026-07-07', 8)],
      overrides: [{ key: '2026-07-07.0', action: 'skipped', setAt: ASOF }],
      expected: {
        '2026-07-07.0': { status: 'skipped' },
        '2026-07-08.0': { status: 'completed', activityId: 'a' },
      },
    },
    {
      name: 'override: done wins over a partial and over a miss',
      plan: plan({ 2: [easy8()], 4: [easy8()] }),
      activities: [run('a', '2026-07-07', 5)],
      overrides: [
        { key: '2026-07-07.0', action: 'done', setAt: ASOF },
        { key: '2026-07-09.0', action: 'done', setAt: ASOF },
      ],
      expected: {
        '2026-07-07.0': { status: 'completed', activityId: 'a' },
        '2026-07-09.0': { status: 'completed' },
      },
    },
    {
      name: 'override: unlink stops the run matching; the session is missed',
      plan: plan({ 2: [easy8()] }),
      activities: [run('a', '2026-07-07', 8)],
      overrides: [{ key: '2026-07-07.0', action: 'unlink', setAt: ASOF }],
      expected: { '2026-07-07.0': { status: 'missed' } },
    },
    {
      name: 'override: the latest one for a key wins; unknown keys are ignored',
      plan: plan({ 2: [easy8()] }),
      activities: [run('a', '2026-07-07', 8)],
      overrides: [
        { key: '2026-07-07.0', action: 'done', setAt: '2026-07-21T00:00:00Z' },
        { key: '2026-07-07.0', action: 'skipped', setAt: '2026-07-20T00:00:00Z' },
        { key: '2026-07-01.0', action: 'skipped', setAt: ASOF },
      ],
      expected: { '2026-07-07.0': { status: 'completed', activityId: 'a' } },
    },
  ];

  for (const c of cases) {
    it(c.name, () => {
      const out = matchPlan(c.plan, c.activities, c.overrides ?? [], ASOF, { profile: PROFILE });
      expect(PlanProgress.safeParse(out).success).toBe(true);
      for (const [key, want] of Object.entries(c.expected)) {
        const got = statusOf(out, key);
        if (want === undefined) expect(got).toBeUndefined();
        else expect(got).toMatchObject(want);
      }
    });
  }

  it('the constants are the documented defaults', () => {
    expect([MATCH_WINDOW_DAYS, COMPLETED_MIN_RATIO, PARTIAL_MIN_RATIO]).toEqual([1, 0.8, 0.4]);
  });
});

describe('matchPlan: a race (#1164)', () => {
  const race = (km: number, sec: number) => ({
    ...makeSession('race', sec / 60, TS),
    targetDistanceM: km * 1000,
    targetDurationSec: sec,
  });
  const status = (p: TrainingPlan, a: Activity) =>
    matchPlan(p, [a], [], '2026-07-20T00:00:00Z', { profile: PROFILE }).entries.find((e) =>
      e.key.startsWith('2026-07-12'),
    )?.status;
  const marathon = plan({ 7: [race(42.195, 16_200)] });

  it('is completed when run to the end, however easy it was', () => {
    expect(status(marathon, run('a', '2026-07-12', 42.3, { secPerKm: 384 }))).toBe('completed');
  });

  it('is partial when the runner stops at 30 km, even after most of the planned time', () => {
    expect(status(marathon, run('a', '2026-07-12', 30, { secPerKm: 450 }))).toBe('partial');
  });

  const p = plan({ 7: [race(5, 1500)] });
  const key = '2026-07-12.0';
  const at = (asOf: string, o: Partial<Parameters<typeof matchPlan>[4]> = {}) => ({
    asOf,
    options: { profile: PROFILE, ...o },
  });
  const entry = (
    activities: Activity[],
    overrides: PlanProgressOverride[],
    { asOf, options }: ReturnType<typeof at>,
  ) => matchPlan(p, activities, overrides, asOf, options).entries.find((e) => e.key === key);
  const jog = run('jog', '2026-07-11', 4);

  it('takes no run of the day before or after (#1280)', () => {
    expect(status(p, jog)).toBe('missed');
    expect(status(p, run('a', '2026-07-13', 5))).toBe('missed');
    expect(entry([jog], [], at('2026-07-12T07:00:00Z'))).toBeUndefined();
    expect(matchActivityToSession(jog, planSessions(p), PROFILE)).toBeNull();
    // The jog can still be the session of its own day.
    const both = plan({ 6: [makeSession('easy', 22, TS)], 7: [race(5, 1500)] });
    const out = matchPlan(both, [jog], [], ASOF, { profile: PROFILE });
    expect(out.entries.map((e) => [e.key, e.activityId])).toEqual([
      ['2026-07-11.0', 'jog'],
      [key, undefined],
    ]);
  });

  it('is matched by its local start date, near midnight and in another zone', () => {
    const late = { ...run('a', '2026-07-12', 5), startDateLocal: '2026-07-12T23:50:00Z' };
    expect(status(p, { ...late, startDate: '2026-07-13T06:50:00Z' })).toBe('completed');
    const early = { ...late, startDateLocal: '2026-07-12T00:10:00Z' };
    expect(status(p, { ...early, startDate: '2026-07-11T10:10:00Z' })).toBe('completed');
    // Saturday evening at the race's place, Sunday in UTC.
    const eve = { ...late, startDateLocal: '2026-07-11T19:00:00Z' };
    expect(status(p, { ...eve, startDate: '2026-07-12T02:00:00Z' })).toBe('missed');
  });

  it('a saved match with a run of the day before is gone at the next matching', () => {
    const wrong = PlanProgress.parse({
      planId: p.id,
      updatedAt: '2026-07-11T10:00:00Z',
      entries: [
        {
          key,
          date: '2026-07-12',
          index: 0,
          status: 'partial',
          activityId: 'jog',
          matchedAt: '2026-07-11T10:00:00Z',
          source: 'matcher',
        },
      ],
      overrides: [],
    });
    expect(entry([jog], [], at('2026-07-12T07:00:00Z', { prior: wrong }))).toBeUndefined();
    // The jog is out of the cache: the date of the match tells.
    expect(entry([], [], at(ASOF, { prior: wrong }))?.status).toBe('missed');
  });

  it('a match made on the day is kept once its run is pruned', () => {
    const r = run('a', '2026-07-12', 5);
    const first = matchPlan(p, [r], [], '2026-07-12T12:00:00Z', { profile: PROFILE });
    const pruned = matchPlan(p, [], [], ASOF, { profile: PROFILE, prior: first });
    expect(pruned.entries).toEqual(first.entries);
    // Matched by a clock that was still on the day before: the next sync dates it again, so it is kept too.
    const behind = matchPlan(p, [r], [], '2026-07-11T20:00:00Z', { profile: PROFILE });
    const again = matchPlan(p, [r], [], ASOF, { profile: PROFILE, prior: behind });
    expect(statusOf(again, key)?.matchedAt).toBe(ASOF);
  });

  it('is not marked done before its day, nor by that mark on its day', () => {
    const early: PlanProgressOverride = { key, action: 'done', setAt: '2026-07-09T08:00:00Z' };
    const out = matchPlan(p, [], [early], '2026-07-09T08:00:00Z', { profile: PROFILE });
    expect(out.entries).toEqual([]);
    expect(out.overrides).toEqual([]);
    // Saved by an earlier version, and seen again only on race morning.
    expect(entry([], [early], at('2026-07-12T07:00:00Z'))).toBeUndefined();
    const eve = { ...early, setAt: '2026-07-11T09:59:00Z' };
    expect(entry([], [eve], at('2026-07-12T07:00:00Z'))).toBeUndefined();
    // A race morning in Asia, stored in UTC.
    const own = { ...early, setAt: '2026-07-11T23:30:00Z' };
    expect(entry([], [own], at('2026-07-12T08:30:00Z'))?.status).toBe('completed');
    // Left out can be said at any time, and any other session can be marked early.
    expect(entry([], [{ ...early, action: 'skipped' }], at('2026-07-09T08:00:00Z'))?.status).toBe(
      'skipped',
    );
    const easy = plan({ 7: [easy8()] });
    const marked = matchPlan(easy, [], [early], '2026-07-09T08:00:00Z', { profile: PROFILE });
    expect(marked.entries.map((e) => e.status)).toEqual(['completed']);
  });
});

describe('matchPlan: actuals, time and durability', () => {
  const p = plan({ 2: [easy8()], 6: [easy8()] });

  it('records the actuals and when the match was made', () => {
    const out = matchPlan(p, [run('a', '2026-07-07', 8)], [], ASOF, { profile: PROFILE });
    expect(statusOf(out, '2026-07-07.0')).toEqual({
      key: '2026-07-07.0',
      date: '2026-07-07',
      index: 0,
      status: 'completed',
      activityId: 'a',
      actualDistanceM: 8000,
      actualDurationSec: 2640,
      actualPaceSecPerKm: 330,
      matchedAt: ASOF,
      source: 'matcher',
    });
  });

  it('a session today or later with no run is pending (no entry)', () => {
    const out = matchPlan(p, [], [], '2026-07-11T08:00:00Z', { profile: PROFILE });
    expect(statusOf(out, '2026-07-07.0')?.status).toBe('missed');
    expect(statusOf(out, '2026-07-11.0')).toBeUndefined();
  });

  it('re-sync is idempotent: same inputs, and the output fed back as prior, give the same result', () => {
    const acts = [run('a', '2026-07-07', 8), run('b', '2026-07-11', 6)];
    const first = matchPlan(p, acts, [], ASOF, { profile: PROFILE });
    expect(matchPlan(p, acts, [], ASOF, { profile: PROFILE })).toEqual(first);
    const later = '2026-07-21T06:00:00Z';
    const second = matchPlan(p, acts, [], later, { profile: PROFILE, prior: first });
    expect(second.entries).toEqual(first.entries); // matchedAt kept from the first match
  });

  it('re-ingesting the same activity never double-counts', () => {
    const a = run('a', '2026-07-07', 8);
    const out = matchPlan(p, [a, { ...a }, { ...a }], [], ASOF, { profile: PROFILE });
    expect(out.entries.filter((e) => e.activityId === 'a')).toHaveLength(1);
    expect(statusOf(out, '2026-07-11.0')?.status).toBe('missed');
  });

  it('keeps a match after its activity is pruned, unless it was deleted upstream', () => {
    const first = matchPlan(p, [run('a', '2026-07-07', 8)], [], ASOF, { profile: PROFILE });
    const pruned = matchPlan(p, [], [], '2026-07-30T00:00:00Z', { profile: PROFILE, prior: first });
    expect(statusOf(pruned, '2026-07-07.0')).toEqual(statusOf(first, '2026-07-07.0'));
    const deleted = matchPlan(p, [], [], '2026-07-30T00:00:00Z', {
      profile: PROFILE,
      prior: first,
      removedActivityIds: ['a'],
    });
    expect(statusOf(deleted, '2026-07-07.0')?.status).toBe('missed');
  });

  it("ignores another plan's prior progress", () => {
    const first = matchPlan(p, [run('a', '2026-07-07', 8)], [], ASOF, { profile: PROFILE });
    const other = plan({ 2: [easy8()] }, 'plan-other');
    const out = matchPlan(other, [], [], ASOF, { profile: PROFILE, prior: first });
    expect(statusOf(out, '2026-07-07.0')?.status).toBe('missed');
  });

  it('overrides win over a kept match too', () => {
    const first = matchPlan(p, [run('a', '2026-07-07', 8)], [], ASOF, { profile: PROFILE });
    const out = matchPlan(
      p,
      [],
      [{ key: '2026-07-07.0', action: 'skipped', setAt: ASOF }],
      '2026-07-30T00:00:00Z',
      { profile: PROFILE, prior: first },
    );
    expect(statusOf(out, '2026-07-07.0')).toMatchObject({ status: 'skipped', source: 'user' });
    expect(out.overrides).toHaveLength(1);
  });
});

describe('matchActivityToSession', () => {
  const sessions = planSessions(plan({ 2: [easy8()], 3: [easy8()] }));

  it('picks the same-day session, the same rule as matchPlan', () => {
    expect(matchActivityToSession(run('a', '2026-07-08', 8), sessions, PROFILE)).toMatchObject({
      key: '2026-07-08.0',
      status: 'completed',
      dayGap: 0,
    });
  });

  it('returns null out of the window, too short, or not a run', () => {
    expect(matchActivityToSession(run('a', '2026-07-12', 8), sessions, PROFILE)).toBeNull();
    expect(matchActivityToSession(run('a', '2026-07-07', 1), sessions, PROFILE)).toBeNull();
    expect(
      matchActivityToSession(run('a', '2026-07-07', 8, { sport: 'walk' }), sessions, PROFILE),
    ).toBeNull();
  });
});

describe('summary and helpers', () => {
  it('counts statuses, pending and adherence (partial counts half)', () => {
    const p = plan({ 1: [easy8()], 2: [easy8()], 3: [easy8()], 4: [easy8()], 7: [easy8()] });
    const out = matchPlan(
      p,
      [run('a', '2026-07-06', 8), run('b', '2026-07-07', 4)],
      [{ key: '2026-07-09.0', action: 'skipped', setAt: ASOF }],
      '2026-07-10T00:00:00Z',
      { profile: PROFILE },
    );
    expect(summarizeProgress(p, out, '2026-07-10T00:00:00Z')).toEqual({
      planId: 'plan-test',
      asOf: '2026-07-10',
      total: 5,
      completed: 1,
      partial: 1,
      missed: 1,
      skipped: 1,
      pending: 1,
      adherencePct: 38,
    });
    expect(summarizeProgress(p, null, ASOF).adherencePct).toBeNull();
  });

  it('keys and Mondays', () => {
    expect(sessionKey('2026-07-06', 1)).toBe('2026-07-06.1');
    expect(mondayOnOrBefore('2026-06-18')).toBe('2026-06-15');
    expect(mondayOnOrBefore('2026-06-15')).toBe('2026-06-15');
    expect(mondayOnOrBefore('2026-06-21')).toBe('2026-06-15');
  });
});

describe('compatibility and demo', () => {
  it('a plan.json written by main still parses and matches (no enum changes)', () => {
    const here = path.dirname(fileURLToPath(import.meta.url));
    const raw = JSON.parse(readFileSync(path.join(here, 'fixtures', 'plan-main.json'), 'utf8'));
    const p = TrainingPlan.parse(raw);
    const out = matchPlan(p, [], [], '2026-07-12T00:00:00Z', { profile: PROFILE });
    expect(out.planId).toBe(raw.id);
    expect(out.entries.every((e) => e.status === 'missed' && e.date < '2026-07-12')).toBe(true);
    expect(summarizeProgress(p, out, '2026-07-12T00:00:00Z').total).toBe(planSessions(p).length);
  });

  it('guardrail: matching never changes the plan, and the demo progress plan is valid', () => {
    const now = '2026-07-09T00:00:00Z';
    const p = demoProgressPlan(now);
    const before = JSON.stringify(p);
    matchPlan(
      p,
      [run('a', '2026-06-16', 8)],
      [{ key: '2026-06-17.0', action: 'done', setAt: now }],
      now,
      {
        profile: PROFILE,
      },
    );
    expect(JSON.stringify(p)).toBe(before);
    expect(validatePlan(p).valid).toBe(true);
  });

  it('demo progress is deterministic with a pinned clock and has every kind of outcome', () => {
    const now = '2026-07-09T00:00:00Z';
    expect(demoProgressPlan(now).startDate).toBe('2026-06-15');
    const a = demoPlanProgressView(now);
    expect(JSON.stringify(demoPlanProgressView(now))).toBe(JSON.stringify(a));
    expect(a.summary.completed).toBeGreaterThan(0);
    expect(a.summary.missed).toBeGreaterThan(0);
    expect(a.summary.pending).toBeGreaterThan(0);
  });
});
