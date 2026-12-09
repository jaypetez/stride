import { Activity, AthleteProfile, type RaceResult } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { DEMO_PROFILE, demoHistory } from '../src/fixtures';
import { resolveThresholdAnchor, resolveThresholdSpeed } from '../src/science/anchors';
import { detrainingFactor } from '../src/science/daniels-adjust';
import { addDays } from '../src/science/dates';
import {
  currentAnchorVdot,
  detectRace,
  detectRaceResults,
  RACE_CANDIDATE_SCORE,
  RACE_SCORE_THRESHOLD,
  RACE_SIGNAL_WEIGHTS,
  recalibrateAnchorsFromRaces,
  resolveRaceResults,
  toRaceResult,
} from '../src/science/race';
import { thresholdSpeedFromVdot, vdotFromThresholdSpeed } from '../src/science/vdot';

const P = AthleteProfile.parse(DEMO_PROFILE);

/** A summary run with a local start (UTC+2) at `local`. */
function run(id: string, local: string, over: Partial<Activity> = {}): Activity {
  const [d, t] = local.split('T');
  const utcHour = String(Number(t.slice(0, 2)) - 2).padStart(2, '0');
  return Activity.parse({
    id,
    source: 'strava',
    sportType: 'run',
    name: 'Run',
    startDate: `${d}T${utcHour}${t.slice(2)}Z`,
    startDateLocal: local,
    distance: 8000,
    movingTime: 2700,
    elapsedTime: 2700,
    ...over,
  });
}

// Thu 2026-07-02 tempo: VDOT ~42.7, the rolling-best reference.
const TEMPO = run('tempo', '2026-07-02T08:00:00', {
  name: 'Tempo Run',
  distance: 6000,
  movingTime: 1656,
  elapsedTime: 1656,
  averageHeartrate: 172,
});
const CTX = { profile: P, history: [TEMPO] };

describe('detectRace — positives and negatives', () => {
  const table: Array<[string, Activity, boolean]> = [
    [
      'parkrun 5k, Saturday morning',
      run('parkrun', '2026-07-04T09:00:00', {
        name: 'Saturday parkrun',
        distance: 5010,
        movingTime: 1230,
        elapsedTime: 1236,
        averageHeartrate: 176,
      }),
      true,
    ],
    [
      'half marathon, Sunday morning',
      run('half', '2026-07-05T07:30:00', {
        name: 'City Half Marathon',
        distance: 21150,
        movingTime: 5760,
        elapsedTime: 5765,
        averageHeartrate: 168,
      }),
      true,
    ],
    [
      'weekday tempo (hard, not a race)',
      run('tempo-2', '2026-07-09T08:00:00', {
        name: 'Tempo Run',
        distance: 6000,
        movingTime: 1656,
        elapsedTime: 1656,
        averageHeartrate: 172,
      }),
      false,
    ],
    [
      'easy run',
      run('easy', '2026-07-07T08:00:00', { name: 'Easy Run', averageHeartrate: 148 }),
      false,
    ],
    [
      'Sunday long run 16 km (≈10 mi) at easy HR',
      run('long', '2026-07-05T08:00:00', {
        name: 'Long Run',
        distance: 16000,
        movingTime: 5472,
        elapsedTime: 5472,
        averageHeartrate: 148,
      }),
      false,
    ],
    [
      'trail race far off any standard distance',
      run('trail', '2026-07-04T08:00:00', {
        sportType: 'trail_run',
        name: 'Mountain Trail Race',
        distance: 23400,
        movingTime: 9600,
        elapsedTime: 9700,
        averageHeartrate: 158,
      }),
      true,
    ],
    [
      'treadmill 5k (distance and pace untrusted)',
      run('treadmill', '2026-07-04T09:00:00', {
        sportType: 'treadmill_run',
        trainer: true,
        name: 'Treadmill 5k',
        distance: 5000,
        movingTime: 1500,
        elapsedTime: 1500,
        averageHeartrate: 160,
      }),
      false,
    ],
    [
      'flagged but slow, weekday evening',
      run('flagged', '2026-07-08T19:00:00', {
        name: 'Evening Run',
        distance: 7300,
        movingTime: 2900,
        elapsedTime: 3400,
        averageHeartrate: 140,
        isRaceFlagged: true,
      }),
      true,
    ],
  ];
  for (const [label, activity, expected] of table) {
    it(`${label} -> isRace ${expected}`, () => {
      const d = detectRace(activity, CTX);
      expect(d.isRace).toBe(expected);
      expect(d.score).toBeGreaterThanOrEqual(0);
      expect(d.score).toBeLessThanOrEqual(1);
      expect(d.isRace).toBe(d.score >= RACE_SCORE_THRESHOLD);
    });
  }
});

describe('detectRace — contract', () => {
  it('a source race flag alone yields isRace (flag weight clears the threshold)', () => {
    expect(RACE_SIGNAL_WEIGHTS.flag).toBeGreaterThanOrEqual(RACE_SCORE_THRESHOLD);
    // Nothing else fires: plain name, odd distance, weekday, long stops, no HR, no history.
    const bare = run('bare', '2026-07-08T19:00:00', {
      distance: 7300,
      movingTime: 3600,
      elapsedTime: 4200,
      isRaceFlagged: true,
    });
    const d = detectRace(bare, { profile: AthleteProfile.parse({}) });
    expect(d.signals.map((s) => s.signal)).toEqual(['flag']);
    expect(d.isRace).toBe(true);
    // Strava's raw workout_type 1 counts the same.
    const wt = { ...bare, isRaceFlagged: undefined, stravaWorkoutType: 1 };
    expect(detectRace(wt, { profile: AthleteProfile.parse({}) }).isRace).toBe(true);
  });

  it('orders reasons strongest first and is deterministic', () => {
    const a = run('pr', '2026-07-04T09:00:00', {
      name: 'Saturday parkrun',
      distance: 5000,
      movingTime: 1230,
      elapsedTime: 1230,
      averageHeartrate: 176,
    });
    const d1 = detectRace(a, CTX);
    const d2 = detectRace(structuredClone(a), structuredClone(CTX));
    expect(d2).toEqual(d1);
    const weights = d1.signals.map((s) => s.weight);
    expect(weights).toEqual([...weights].sort((x, y) => y - x));
    expect(d1.reasons).toEqual(d1.signals.map((s) => s.reason));
    expect(d1.reasons[0]).toMatch(/parkrun/);
    expect(d1.score).toBe(0.95);
  });

  it('non-run sports score 0 even when flagged', () => {
    const walk = run('walk', '2026-07-04T09:00:00', {
      sportType: 'walk',
      name: 'Race Walk',
      isRaceFlagged: true,
    });
    expect(detectRace(walk, CTX)).toEqual({
      score: 0,
      isRace: false,
      reasons: [],
      signals: [],
      vdot: 0,
    });
  });

  it('weak distance tokens score less than strong race words', () => {
    const easy10k = run('e10', '2026-07-05T08:00:00', {
      name: 'Easy 10k',
      distance: 10000,
      movingTime: 3300,
      elapsedTime: 3300,
      averageHeartrate: 145,
    });
    const d = detectRace(easy10k, CTX);
    expect(d.signals.find((s) => s.signal === 'name')?.weight).toBe(RACE_SIGNAL_WEIGHTS.nameWeak);
    expect(d.isRace).toBe(false);
  });

  it('durable race results stand in for pruned raw history in the rolling best', () => {
    const later = run('later', '2026-07-08T08:00:00', {
      name: 'Progression',
      distance: 6000,
      movingTime: 1710,
      elapsedTime: 1710,
    });
    const viaRaw = detectRace(later, CTX);
    const viaResults = detectRace(later, {
      profile: P,
      history: [],
      raceResults: [toRaceResult(TEMPO, detectRace(TEMPO, { profile: P }), 'now')],
    });
    expect(viaResults.signals.find((s) => s.signal === 'vdot')).toEqual(
      viaRaw.signals.find((s) => s.signal === 'vdot'),
    );
    expect(viaRaw.signals.find((s) => s.signal === 'vdot')?.weight).toBe(
      RACE_SIGNAL_WEIGHTS.vdotClose,
    );
  });

  it('only weekend mornings count, from the local start', () => {
    const sat = (time: string) =>
      detectRace(run(`t${time}`, `2026-07-04T${time}`), { profile: P }).signals.some(
        (s) => s.signal === 'weekend',
      );
    expect(sat('07:00:00')).toBe(true);
    expect(sat('13:00:00')).toBe(false);
    const wed = detectRace(run('wed', '2026-07-08T07:00:00'), { profile: P });
    expect(wed.signals.some((s) => s.signal === 'weekend')).toBe(false);
  });
});

describe('demo history', () => {
  const history = demoHistory();
  const results = detectRaceResults(history, { profile: P }, '2026-07-09T00:00:00Z');
  const races = results.filter((r) => r.isRace).map((r) => r.name);

  it('detects the parkrun 5k and the half marathon', () => {
    expect(races).toEqual(['Saturday parkrun', 'City Half Marathon']);
  });

  it('does not detect any Tempo, Easy or Long run', () => {
    for (const a of history) {
      if (/Tempo|Easy|Long/.test(a.name)) {
        expect(detectRace(a, { profile: P, history }).isRace, a.id).toBe(false);
      }
    }
  });

  it('persists races and near-misses only (score >= candidate floor)', () => {
    for (const r of results) expect(r.isRace || r.score >= RACE_CANDIDATE_SCORE).toBe(true);
    expect(results.some((r) => r.name === 'Easy Run' && r.score < RACE_CANDIDATE_SCORE)).toBe(
      false,
    );
  });
});

describe('resolveRaceResults — overrides always win', () => {
  const base = (id: string, isRace: boolean): RaceResult => ({
    activityId: id,
    date: '2026-07-04',
    startDate: '2026-07-04T07:00:00Z',
    name: id,
    source: 'strava',
    sportType: 'run',
    distance: 5000,
    movingTime: 1200,
    elapsedTime: 1200,
    vdot: 48,
    score: isRace ? 0.9 : 0.4,
    isRace,
    reasons: [],
    detectedAt: 'now',
  });

  it('confirmed promotes, rejected demotes, unknown ids are ignored', () => {
    const resolved = resolveRaceResults(
      [base('race', true), base('miss', false), base('plain', true)],
      [
        { activityId: 'race', verdict: 'rejected', setAt: 'now' },
        { activityId: 'miss', verdict: 'confirmed', setAt: 'now' },
        { activityId: 'ghost', verdict: 'confirmed', setAt: 'now' },
      ],
    );
    expect(resolved.map((r) => [r.activityId, r.isRace, r.decidedBy, r.override])).toEqual([
      ['race', false, 'user', 'rejected'],
      ['miss', true, 'user', 'confirmed'],
      ['plain', true, 'scorer', undefined],
    ]);
    expect(resolved[0].detectedIsRace).toBe(true);
  });
});

describe('recalibrateAnchorsFromRaces', () => {
  const profile = AthleteProfile.parse({ vdot: 45 });
  const race = (vdot: number, date = '2026-07-04', isRace = true) => ({
    activityId: 'r',
    date,
    vdot,
    isRace,
  });

  it('raises the anchor when a recent race VDOT beats it', () => {
    const r = recalibrateAnchorsFromRaces(profile, [race(47.3)], '2026-07-09T00:00:00Z');
    expect(r).toMatchObject({ activityId: 'r', fromVdot: 45, vdot: 47.3 });
    expect(r?.thresholdSpeedMps).toBeGreaterThan(3.5);
  });

  it('never lowers the anchor, and ignores old, future, rejected and untrusted races', () => {
    const asOf = '2026-07-09';
    expect(recalibrateAnchorsFromRaces(profile, [race(44)], asOf)).toBeNull();
    expect(recalibrateAnchorsFromRaces(profile, [race(45.04)], asOf)).toBeNull();
    expect(recalibrateAnchorsFromRaces(profile, [race(52, '2026-04-01')], asOf)).toBeNull();
    expect(recalibrateAnchorsFromRaces(profile, [race(52, '2026-07-20')], asOf)).toBeNull();
    expect(recalibrateAnchorsFromRaces(profile, [race(52, '2026-07-04', false)], asOf)).toBeNull();
    expect(recalibrateAnchorsFromRaces(profile, [race(0)], asOf)).toBeNull();
  });

  it('derives the current anchor from threshold speed when VDOT is unset', () => {
    const t = AthleteProfile.parse({ thresholdSpeedMps: 3.6 });
    expect(currentAnchorVdot(t)).toBeCloseTo(45.02, 2);
    expect(recalibrateAnchorsFromRaces(t, [race(45)], '2026-07-09')).toBeNull();
    expect(currentAnchorVdot(AthleteProfile.parse({}))).toBe(0);
  });
});

describe('PLAN-004: one anchor precedence rule and break-aware recalibration', () => {
  /** Daily loads with training every day from `from` to `to` (inclusive), except `skip`. */
  const loads = (from: string, to: string, skip: (d: string) => boolean = () => false) => {
    const out: Array<{ date: string; durationSec: number }> = [];
    for (let d = from; d <= to; d = addDays(d, 1)) {
      if (!skip(d)) out.push({ date: d, durationSec: 3600 });
    }
    return out;
  };
  const race = (vdot: number, date: string) => ({ activityId: 'r', date, vdot, isRace: true });
  const layoff = (d: string) => d >= '2026-05-11' && d <= '2026-06-21';

  it('a threshold pace wins over the VDOT, in both field orders', () => {
    const a = AthleteProfile.parse({ thresholdSpeedMps: 3.6, vdot: 55 });
    const b = AthleteProfile.parse({ vdot: 55, thresholdSpeedMps: 3.6 });
    for (const p of [a, b]) {
      expect(resolveThresholdAnchor(p)?.source).toBe('user');
      expect(resolveThresholdSpeed(p)).toBe(3.6);
      expect(currentAnchorVdot(p)).toBeCloseTo(vdotFromThresholdSpeed(3.6), 10);
      expect(thresholdSpeedFromVdot(currentAnchorVdot(p))).toBeCloseTo(3.6, 10);
    }
  });

  it('without a threshold pace, speed comes from the resolved VDOT and both agree', () => {
    const p = AthleteProfile.parse({ vdot: 50 });
    const anchor = resolveThresholdAnchor(p);
    expect(anchor?.source).toBe('profile');
    expect(anchor?.vdot).toBe(50);
    expect(resolveThresholdSpeed(p)).toBe(thresholdSpeedFromVdot(50));
    expect(currentAnchorVdot(p)).toBe(50);
    expect(resolveThresholdAnchor(AthleteProfile.parse({}))).toBeUndefined();
  });

  it('DEMO_PROFILE threshold equals thresholdSpeedFromVdot(vdot) within 0.01 m/s', () => {
    const vdot = DEMO_PROFILE.vdot ?? 0;
    expect(vdot).toBeGreaterThan(0);
    expect(
      Math.abs((DEMO_PROFILE.thresholdSpeedMps ?? 0) - thresholdSpeedFromVdot(vdot)),
    ).toBeLessThan(0.01);
  });

  const anchored = AthleteProfile.parse({ vdot: 50, anchorsUpdatedAt: '2026-05-01T00:00:00Z' });

  it('a finished 6-week layoff lowers the anchor by the Table 9.1 factor', () => {
    // Train to 2026-05-10, 42 days off (05-11..06-21), back on 06-22.
    const daily = loads('2026-04-01', '2026-07-08', layoff);
    const r = recalibrateAnchorsFromRaces(anchored, [], '2026-07-09', daily);
    const factor = detrainingFactor(42);
    expect(factor).toBeLessThan(1);
    expect(r).toMatchObject({ kind: 'break', activityId: null, fromVdot: 50, gapDays: 42 });
    expect(r?.breakFactor).toBe(factor);
    expect(r?.vdot).toBe(Number((50 * factor).toFixed(1)));
    expect(r?.thresholdSpeedMps).toBeCloseTo(thresholdSpeedFromVdot(r?.vdot ?? 0), 4);
    // Idempotent once persisted: the break is before the new anchor date, and
    // the pre-break race carries the same break factor.
    const after = AthleteProfile.parse({
      vdot: r?.vdot,
      thresholdSpeedMps: r?.thresholdSpeedMps,
      anchorsUpdatedAt: '2026-07-09T00:00:00Z',
    });
    expect(currentAnchorVdot(after)).toBeCloseTo(r?.vdot ?? 0, 1);
    expect(
      recalibrateAnchorsFromRaces(after, [race(50, '2026-05-05')], '2026-07-10', daily),
    ).toBeNull();
  });

  it('an ongoing break does not lower the anchor until training resumes', () => {
    const daily = loads('2026-04-01', '2026-05-10');
    expect(recalibrateAnchorsFromRaces(anchored, [], '2026-06-25', daily)).toBeNull();
  });

  it('one slow race in the window never lowers the anchor', () => {
    const daily = loads('2026-04-01', '2026-07-08');
    expect(
      recalibrateAnchorsFromRaces(anchored, [race(44, '2026-07-04')], '2026-07-09', daily),
    ).toBeNull();
  });

  it('a race after a layoff that beats the post-break anchor sets it', () => {
    const daily = loads('2026-04-01', '2026-07-08', layoff);
    const r = recalibrateAnchorsFromRaces(anchored, [race(46, '2026-07-04')], '2026-07-09', daily);
    expect(r).toMatchObject({
      kind: 'race',
      activityId: 'r',
      fromVdot: 50,
      vdot: 46,
      breakFactor: 1,
    });
  });
});
