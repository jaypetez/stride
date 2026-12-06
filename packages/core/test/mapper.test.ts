import { Activity } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { isStravaRaceFlagged, mapActivity } from '../src/strava/index';

/** A Strava summary-activity payload as returned by GET /athlete/activities (trimmed). */
const raceRun = {
  id: 9001,
  name: 'City 10K',
  sport_type: 'Run',
  type: 'Run',
  start_date: '2026-10-04T08:00:00Z',
  distance: 10012,
  moving_time: 2580,
  elapsed_time: 2601,
  workout_type: 1,
  pr_count: 2,
  achievement_count: 5,
  gear_id: 'g12345',
  map: { id: 'a9001', summary_polyline: '_p~iF~ps|U_ulLnnqC_mqNvxq`@', resource_state: 2 },
};

/** A plain (non-race) Strava run with no PRs. */
const easyRun = {
  ...raceRun,
  id: 9002,
  name: 'Easy shakeout',
  workout_type: 0,
  pr_count: 0,
  achievement_count: 0,
};

describe('Strava mapper: race, PR, gear and route signals', () => {
  it('maps a race-flagged run with PR counts, gear and polyline', () => {
    const a = mapActivity(raceRun);
    expect(a.stravaWorkoutType).toBe(1);
    expect(a.isRaceFlagged).toBe(true);
    expect(a.prCount).toBe(2);
    expect(a.achievementCount).toBe(5);
    expect(a.gearId).toBe('g12345');
    expect(a.summaryPolyline).toBe(raceRun.map.summary_polyline);
    // The mapped record round-trips through the schema unchanged.
    expect(Activity.parse(a)).toEqual(a);
  });

  it('flags trail and virtual runs marked as races', () => {
    expect(mapActivity({ ...raceRun, sport_type: 'TrailRun' }).isRaceFlagged).toBe(true);
    expect(mapActivity({ ...raceRun, sport_type: 'VirtualRun' }).isRaceFlagged).toBe(true);
  });

  it('does not flag a non-race run', () => {
    const a = mapActivity(easyRun);
    expect(a.stravaWorkoutType).toBe(0);
    expect(a.isRaceFlagged).toBe(false);
    expect(a.prCount).toBe(0);
    expect(a.achievementCount).toBe(0);
    for (const workout_type of [2, 3]) {
      expect(mapActivity({ ...easyRun, workout_type }).isRaceFlagged).toBe(false);
    }
  });

  it('does not flag a race on a non-run sport (workout_type numbering is per sport)', () => {
    // Rides use 11 = race; a 1 on a non-run sport must not be read as a race.
    expect(mapActivity({ ...raceRun, sport_type: 'Ride', type: 'Ride' }).isRaceFlagged).toBe(false);
    expect(mapActivity({ ...raceRun, sport_type: 'Walk', type: 'Walk' }).isRaceFlagged).toBe(false);
  });

  it('leaves the new fields unset when Strava omits them, and isRaceFlagged false', () => {
    const a = mapActivity({ id: 1, type: 'Run', start_date: '2026-01-01T07:00:00Z' });
    expect(a.isRaceFlagged).toBe(false);
    expect(a.stravaWorkoutType).toBeUndefined();
    expect(a.prCount).toBeUndefined();
    expect(a.achievementCount).toBeUndefined();
    expect(a.gearId).toBeUndefined();
    expect(a.summaryPolyline).toBeUndefined();
  });

  it('treats null and empty values from Strava as absent', () => {
    const a = mapActivity({
      ...raceRun,
      workout_type: null,
      pr_count: null,
      achievement_count: null,
      gear_id: null,
      map: { id: 'a1', summary_polyline: '' },
    });
    expect(a.stravaWorkoutType).toBeUndefined();
    expect(a.isRaceFlagged).toBe(false);
    expect(a.prCount).toBeUndefined();
    expect(a.achievementCount).toBeUndefined();
    expect(a.gearId).toBeUndefined();
    expect(a.summaryPolyline).toBeUndefined();
  });

  it('isStravaRaceFlagged only accepts run sports with workout_type 1', () => {
    expect(isStravaRaceFlagged('run', 1)).toBe(true);
    expect(isStravaRaceFlagged('treadmill_run', 1)).toBe(true);
    expect(isStravaRaceFlagged('run', undefined)).toBe(false);
    expect(isStravaRaceFlagged('hike', 1)).toBe(false);
    expect(isStravaRaceFlagged('other', 11)).toBe(false);
  });
});
