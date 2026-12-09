import { mkdtemp, readFile, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  TIME_TRIAL_MAX_DISTANCE_M,
  TIME_TRIAL_MAX_TIME_SEC,
  TIME_TRIAL_MIN_DISTANCE_M,
  TIME_TRIAL_MIN_TIME_SEC,
  type TimeTrial,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { addDays } from '../src/science/dates';
import { vdotFromEffort } from '../src/science/vdot';
import {
  longestTrainingGapDays,
  resolveCurrentVdot,
  VDOT_MAX_DISTANCE_M,
  VDOT_MAX_DURATION_SEC,
  VDOT_MIN_DISTANCE_M,
  VDOT_MIN_DURATION_SEC,
  type VdotRaceInput,
  vdotFreshness,
} from '../src/science/vdot-resolver';
import { LocalStore } from '../src/store/index';
import { buildTimeTrial, demoCurrentVdot, timeTrialId } from '../src/time-trials';

const AS_OF = '2026-07-09';
const ago = (days: number) => addDays(AS_OF, -days);

function race(
  id: string,
  daysAgo: number,
  distance: number,
  timeSec: number,
  over: Partial<VdotRaceInput> = {},
): VdotRaceInput {
  return {
    activityId: id,
    date: ago(daysAgo),
    distance,
    movingTime: timeSec,
    vdot: vdotFromEffort(distance, timeSec),
    isRace: true,
    ...over,
  };
}

function tt(
  daysAgo: number,
  distanceM: number,
  timeSec: number,
  over: Partial<TimeTrial> = {},
): TimeTrial {
  const date = ago(daysAgo);
  return { id: timeTrialId(date, distanceM, timeSec), date, distanceM, timeSec, ...over };
}

/** Daily loads with training on every day from `fromDaysAgo` to `toDaysAgo` (inclusive). */
function trainingDays(fromDaysAgo: number, toDaysAgo: number) {
  const out = [];
  for (let d = fromDaysAgo; d >= toDaysAgo; d--) out.push({ date: ago(d), durationSec: 2400 });
  return out;
}

const r1 = (x: number) => Number(x.toFixed(1));

describe('resolveCurrentVdot: selection table', () => {
  const cases: Array<{
    name: string;
    input: Parameters<typeof resolveCurrentVdot>[0];
    source: string | null;
    sourceRef?: string;
    freshness?: string | null;
    rejected?: Record<string, string>;
  }> = [
    {
      name: 'newest vs highest: the higher, older in-window race wins',
      input: {
        asOf: AS_OF,
        races: [race('new-slow', 10, 10_000, 2700), race('old-fast', 40, 10_000, 2520)],
      },
      source: 'race',
      sourceRef: 'old-fast',
      freshness: 'fresh',
      rejected: { 'new-slow': 'lower_vdot' },
    },
    {
      name: 'marathon goal: a 10k beats a faster 5k',
      input: {
        asOf: AS_OF,
        goalDistanceM: 42_195,
        races: [race('5k', 20, 5000, 1140), race('10k', 30, 10_000, 2520)],
      },
      source: 'race',
      sourceRef: '10k',
      rejected: { '5k': 'shorter_than_10k_for_marathon' },
    },
    {
      name: 'marathon goal with only short races: the 5k is used',
      input: { asOf: AS_OF, goalDistanceM: 42_195, races: [race('5k', 20, 5000, 1140)] },
      source: 'race',
      sourceRef: '5k',
    },
    {
      name: 'no marathon goal: the faster 5k wins',
      input: {
        asOf: AS_OF,
        goalDistanceM: 10_000,
        races: [race('5k', 20, 5000, 1140), race('10k', 30, 10_000, 2520)],
      },
      source: 'race',
      sourceRef: '5k',
      rejected: { '10k': 'lower_vdot' },
    },
    {
      name: 'stale: 80 days old',
      input: { asOf: AS_OF, races: [race('r', 80, 10_000, 2520)] },
      source: 'race',
      freshness: 'stale',
    },
    {
      name: 'a stale race beats a profile value',
      input: { asOf: AS_OF, races: [race('r', 100, 10_000, 2520)], profile: { vdot: 60 } },
      source: 'race',
      freshness: 'stale',
      rejected: { profile: 'superseded' },
    },
    {
      name: 'expired race only: used, flagged expired',
      input: { asOf: AS_OF, races: [race('r', 150, 10_000, 2520)], trainingVdot: 44 },
      source: 'race',
      freshness: 'expired',
      rejected: { training: 'superseded' },
    },
    {
      name: 'an in-window race beats a higher expired one',
      input: {
        asOf: AS_OF,
        races: [race('old', 150, 10_000, 2400), race('new', 30, 10_000, 2700)],
      },
      source: 'race',
      sourceRef: 'new',
      rejected: { old: 'expired' },
    },
    {
      name: 'a dated, unexpired profile beats an expired race',
      input: {
        asOf: AS_OF,
        races: [race('old', 150, 10_000, 2400)],
        profile: { vdot: 47, updatedAt: `${ago(20)}T08:00:00Z` },
      },
      source: 'profile',
      freshness: 'fresh',
      rejected: { old: 'expired' },
    },
    {
      name: 'time trial below an in-window race is ignored',
      input: { asOf: AS_OF, races: [race('r', 20, 10_000, 2520)], timeTrials: [tt(5, 5000, 1300)] },
      source: 'race',
      sourceRef: 'r',
      rejected: { [timeTrialId(ago(5), 5000, 1300)]: 'time_trial_below_race' },
    },
    {
      name: 'time trial above an in-window race wins',
      input: { asOf: AS_OF, races: [race('r', 20, 10_000, 2700)], timeTrials: [tt(5, 5000, 1170)] },
      source: 'time_trial',
      sourceRef: timeTrialId(ago(5), 5000, 1170),
      rejected: { r: 'lower_vdot' },
    },
    {
      name: '3.4-min effort is rejected (below 3.5 min)',
      input: { asOf: AS_OF, timeTrials: [tt(3, 1600, 204)], trainingVdot: 40 },
      source: 'training',
      rejected: { [timeTrialId(ago(3), 1600, 204)]: 'duration_out_of_range' },
    },
    {
      name: 'out-of-range distance, future date, untrusted pace and non-races are rejected',
      input: {
        asOf: AS_OF,
        races: [
          race('mile', 5, 1400, 300),
          race('future', -2, 10_000, 2400),
          race('treadmill', 5, 10_000, 2400, { vdot: 0 }),
          race('workout', 5, 10_000, 2400, { isRace: false }),
          race('ok', 6, 10_000, 2700),
        ],
      },
      source: 'race',
      sourceRef: 'ok',
      rejected: {
        mile: 'distance_out_of_range',
        future: 'future',
        treadmill: 'untrusted_pace',
        workout: 'not_a_race',
      },
    },
    {
      name: 'training estimate only as the last resort',
      input: { asOf: AS_OF, trainingVdot: 45.2 },
      source: 'training',
      freshness: 'fresh',
    },
    {
      name: 'a profile value beats the training estimate',
      input: { asOf: AS_OF, trainingVdot: 45.2, profile: { vdot: 47 } },
      source: 'profile',
      freshness: 'stale',
      rejected: { training: 'superseded' },
    },
    {
      name: 'nothing to go on',
      input: { asOf: AS_OF },
      source: null,
      freshness: null,
    },
  ];

  it.each(cases)('$name', (c) => {
    const out = resolveCurrentVdot(c.input);
    expect(out.source).toBe(c.source);
    if (c.sourceRef) expect(out.sourceRef).toBe(c.sourceRef);
    if (c.freshness !== undefined) expect(out.freshness).toBe(c.freshness);
    for (const [ref, rejection] of Object.entries(c.rejected ?? {})) {
      const cand = out.candidates.find((x) => x.sourceRef === ref);
      expect(cand?.rejection, ref).toBe(rejection);
      expect(cand?.used).toBe(false);
      expect(cand?.reason).not.toBe('');
    }
    // Exactly one candidate is used (or none), and every unused one says why.
    expect(out.candidates.filter((x) => x.used)).toHaveLength(out.source ? 1 : 0);
    for (const cand of out.candidates.filter((x) => !x.used)) expect(cand.rejection).not.toBeNull();
    if (out.source) expect(out.candidates[0].used).toBe(true);
  });
});

describe('resolveCurrentVdot: values and flags', () => {
  it('reports raw, age and provenance of the chosen race', () => {
    const r = race('r', 20, 10_000, 2520);
    const out = resolveCurrentVdot({ asOf: `${AS_OF}T06:00:00Z`, races: [r] });
    expect(out).toMatchObject({
      vdot: r1(r.vdot),
      raw: r1(r.vdot),
      source: 'race',
      sourceRef: 'r',
      ageDays: 20,
      freshness: 'fresh',
      underestimate: false,
      adjustments: [],
    });
  });

  it('flags the training estimate as an underestimate', () => {
    const out = resolveCurrentVdot({ asOf: AS_OF, trainingVdot: 45.2 });
    expect(out).toMatchObject({ vdot: 45.2, source: 'training', underestimate: true });
    expect(out.reasons.join(' ')).toMatch(/underestimates/);
  });

  it('an expired source asks for a conservative estimate', () => {
    const out = resolveCurrentVdot({ asOf: AS_OF, races: [race('r', 200, 10_000, 2520)] });
    expect(out.freshness).toBe('expired');
    expect(out.ageDays).toBe(200);
    expect(out.reasons.join(' ')).toMatch(/conservative estimate/);
  });

  it('a 21-day break applies 0.952 (0.976 with cross-training)', () => {
    const r = race('r', 40, 10_000, 2520, { vdot: 50 });
    // Training every day up to 22 days ago, then nothing: 21 days off through today.
    const dailyLoads = trainingDays(45, 22);
    expect(longestTrainingGapDays(dailyLoads, r.date, AS_OF)).toBe(21);
    const plain = resolveCurrentVdot({ asOf: AS_OF, races: [r], dailyLoads });
    expect(plain.vdot).toBe(47.6);
    expect(plain.raw).toBe(50);
    expect(plain.adjustments).toEqual([
      expect.objectContaining({ kind: 'detraining', applied: true, factor: 0.952, gapDays: 21 }),
    ]);
    const cross = resolveCurrentVdot({ asOf: AS_OF, races: [r], dailyLoads, crossTraining: true });
    expect(cross.vdot).toBe(48.8);
    expect(cross.adjustments[0]).toMatchObject({ factor: 0.976 });
  });

  it('a break that ended after the race still counts; one before it does not', () => {
    const r = race('r', 40, 10_000, 2520, { vdot: 50 });
    // 10 days off 30..21 days ago, then back running.
    const after = [...trainingDays(45, 31), ...trainingDays(20, 0)];
    expect(resolveCurrentVdot({ asOf: AS_OF, races: [r], dailyLoads: after }).vdot).toBe(
      r1(50 * 0.985),
    );
    // 10 days off before the race: the race proves fitness after it.
    const before = [...trainingDays(60, 51), ...trainingDays(40, 0)];
    expect(resolveCurrentVdot({ asOf: AS_OF, races: [r], dailyLoads: before }).vdot).toBe(50);
  });

  it('5 days off changes nothing; no series means no break factor', () => {
    const r = race('r', 40, 10_000, 2520, { vdot: 50 });
    const out = resolveCurrentVdot({ asOf: AS_OF, races: [r], dailyLoads: trainingDays(45, 6) });
    expect(out.vdot).toBe(50);
    expect(out.adjustments).toEqual([]);
    expect(resolveCurrentVdot({ asOf: AS_OF, races: [r], dailyLoads: [] }).vdot).toBe(50);
  });

  it('a source without a date uses the ongoing gap only', () => {
    const loads = trainingDays(60, 22);
    const out = resolveCurrentVdot({ asOf: AS_OF, trainingVdot: 50, dailyLoads: loads });
    expect(out.vdot).toBe(47.6);
    expect(longestTrainingGapDays(loads, null, AS_OF)).toBe(21);
    expect(longestTrainingGapDays([], null, AS_OF)).toBe(0);
  });

  it('normalises altitude before comparing (a time trial at altitude can win)', () => {
    const atAltitude = tt(5, 5000, 1260, { altitudeM: 2000 });
    const atSea = race('sea', 10, 5000, 1255);
    const out = resolveCurrentVdot({ asOf: AS_OF, races: [atSea], timeTrials: [atAltitude] });
    expect(out.source).toBe('time_trial');
    expect(out.vdot).toBeGreaterThan(out.raw as number);
    expect(out.adjustments[0]).toMatchObject({ kind: 'altitude', applied: true });
  });

  it('a time trial with an impossible dew point is rejected, not thrown', () => {
    const bad = tt(5, 5000, 1260, { tempC: 10, dewPointC: 20 });
    const out = resolveCurrentVdot({ asOf: AS_OF, timeTrials: [bad] });
    expect(out.source).toBeNull();
    expect(out.candidates[0].rejection).toBe('invalid_conditions');
  });

  it('freshness windows', () => {
    expect(vdotFreshness(56)).toBe('fresh');
    expect(vdotFreshness(57)).toBe('stale');
    expect(vdotFreshness(112)).toBe('stale');
    expect(vdotFreshness(113)).toBe('expired');
  });

  it('the TimeTrial schema bounds match the resolver window', () => {
    expect(TIME_TRIAL_MIN_DISTANCE_M).toBe(VDOT_MIN_DISTANCE_M);
    expect(TIME_TRIAL_MAX_DISTANCE_M).toBe(VDOT_MAX_DISTANCE_M);
    expect(TIME_TRIAL_MIN_TIME_SEC).toBe(VDOT_MIN_DURATION_SEC);
    expect(TIME_TRIAL_MAX_TIME_SEC).toBe(VDOT_MAX_DURATION_SEC);
  });
});

describe('time-trial helpers', () => {
  it('buildTimeTrial defaults the date and derives a stable id', () => {
    const out = buildTimeTrial({ distanceM: 5000, timeSec: 1200 }, AS_OF);
    expect(out).toEqual({
      trial: { id: 'tt-2026-07-09-5000m-1200s', date: AS_OF, distanceM: 5000, timeSec: 1200 },
    });
  });

  it('buildTimeTrial refuses bad entries', () => {
    expect(buildTimeTrial({ distanceM: 800, timeSec: 150 }, AS_OF)).toHaveProperty('error');
    expect(
      buildTimeTrial({ distanceM: 5000, timeSec: 1200, date: '2026-07-10' }, AS_OF),
    ).toHaveProperty('error');
    expect(buildTimeTrial({ distanceM: 5000, timeSec: 1200, dewPointC: 5 }, AS_OF)).toHaveProperty(
      'error',
    );
    expect(
      buildTimeTrial({ distanceM: 5000, timeSec: 1200, tempC: 10, dewPointC: 15 }, AS_OF),
    ).toHaveProperty('error');
  });

  it('demo: no time trial, so the demo VDOT comes from the demo races', () => {
    const out = demoCurrentVdot('2026-07-09T00:00:00Z');
    expect(out.source).not.toBe('time_trial');
    expect(out.vdot).toBeGreaterThan(30);
  });
});

describe('LocalStore time trials', () => {
  it('a store without time-trials.json loads; upsert replaces by id and keeps date order', async () => {
    const dir = await mkdtemp(path.join(os.tmpdir(), 'stride-tt-'));
    try {
      const store = new LocalStore(dir);
      expect(await store.loadTimeTrials()).toEqual([]);
      const late = tt(2, 5000, 1200);
      const early = tt(9, 3000, 700);
      await store.upsertTimeTrial(late);
      await store.upsertTimeTrial(early);
      await store.upsertTimeTrial({ ...late, note: 'again' });
      expect(await store.loadTimeTrials()).toEqual([early, { ...late, note: 'again' }]);
      const onDisk = JSON.parse(await readFile(path.join(dir, 'time-trials.json'), 'utf8'));
      expect(onDisk).toHaveLength(2);
    } finally {
      await rm(dir, { recursive: true, force: true });
    }
  });
});
