import { Activity, AthleteProfile } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { longestRunCheck, recentRunSpike, runSpike } from '../src/coach/run-spike';
import { addDays } from '../src/science/dates';
import { buildLoadSeries, loadOverview, splitLoads } from '../src/science/load-series';
import { toDailyLoads } from '../src/science/pmc';

const profile = AthleteProfile.parse({
  restingHr: 50,
  maxHr: 190,
  lthr: 170,
  thresholdSpeedMps: 3.5,
});
const activity = (id: string, day: string, sportType: Activity['sportType']): Activity =>
  Activity.parse({
    id,
    source: 'manual',
    name: id,
    sportType,
    startDate: `${day}T07:00:00Z`,
    startDateLocal: `${day}T07:00:00`,
    distance: 10000,
    movingTime: 3600,
    elapsedTime: 3600,
    averageHeartrate: 150,
  });

describe('load series', () => {
  const activities = [
    activity('run', '2026-06-01', 'run'),
    activity('ride', '2026-06-01', 'other'),
    activity('trail', '2026-06-03', 'trail_run'),
    activity('walk', '2026-06-04', 'walk'),
  ];
  const series = buildLoadSeries(activities, profile);

  it('total equals toDailyLoads; running holds only the runs', () => {
    expect(series.total).toEqual(toDailyLoads(activities, profile));
    expect(series.running.flatMap((d) => d.activityIds)).toEqual(['run', 'trail']);
  });

  it('a ride changes total and never running', () => {
    const more = buildLoadSeries([...activities, activity('r2', '2026-06-05', 'other')], profile);
    expect(more.running).toEqual(series.running);
    expect(more.total.length).toBe(series.total.length + 1);
  });

  it('the overview takes fatigue from total and limits from running', () => {
    const o = loadOverview(series, '2026-06-05');
    expect(o.other7).toBeGreaterThan(0);
    expect(o.fatigue as number).toBeGreaterThan(o.runningFatigue as number);
    expect(loadOverview(splitLoads([]), '2026-06-05')).toMatchObject({
      total7: 0,
      fatigue: null,
      runningRatio: null,
    });
  });
});

describe('single-run spike', () => {
  const history = [10, 12, 16].map((km, i) => ({
    date: addDays('2026-06-01', i * 3),
    distanceM: km * 1000,
  }));
  const status = (km: number) =>
    runSpike({ date: '2026-06-20', distanceM: km * 1000 }, history).status;

  it('steps at 10%, 30% and double the longest run', () => {
    expect([17.6, 17.7, 20.8, 20.9, 32, 32.1].map(status)).toEqual([
      'usual',
      'longer',
      'longer',
      'much_longer',
      'much_longer',
      'double',
    ]);
  });

  it('needs 3 runs in the 30 days before, and never reads the run itself or later ones', () => {
    const run = { date: '2026-06-20', distanceM: 40000 };
    expect(runSpike(run, history.slice(0, 2)).status).toBe('no_data');
    expect(runSpike(run, [...history, run, { ...run, date: '2026-06-21' }]).longestM).toBe(16000);
  });

  it('finds the biggest spike of the last 7 days', () => {
    const runs = [...history, { date: '2026-06-18', distanceM: 24000 }];
    expect(recentRunSpike(runs, '2026-06-20')?.distanceM).toBe(24000);
    expect(recentRunSpike(runs, '2026-06-30')).toBeNull();
  });

  it('never takes a run with nothing to compare it with for a usual one', () => {
    const few = [
      { date: '2026-06-01', distanceM: 5000 },
      { date: '2026-06-08', distanceM: 5000 },
      { date: '2026-06-18', distanceM: 18000 },
    ];
    expect(recentRunSpike(few, '2026-06-20')).toBeNull();
    const check = longestRunCheck(few, '2026-06-20');
    expect(check).toMatchObject({ status: 'no_data', word: 'Not enough data yet', runs: 2 });
    // With enough runs before it, the same check finds the jump, or nothing.
    expect(longestRunCheck([...history, ...few], '2026-06-20')?.status).toBe('longer');
    const usual = [...history, { date: '2026-06-18', distanceM: 5000 }];
    expect(longestRunCheck(usual, '2026-06-20')).toBeNull();
  });

  it('says nothing about the next days while a check-in rests today', () => {
    const runs = [...history, { date: '2026-06-18', distanceM: 24000 }];
    const usual = recentRunSpike(runs, '2026-06-20');
    const resting = recentRunSpike(runs, '2026-06-20', 'metric', 7, true);
    expect(usual?.sentence).toMatch(/in a large study, so keep the next days easy\.$/);
    expect(resting?.sentence).toMatch(/in a large study\.$/);
    expect({ ...resting, sentence: '' }).toEqual({ ...usual, sentence: '' });
  });
});
