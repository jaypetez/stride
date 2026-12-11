import { Activity, type ActivityStreams, type SportType } from '@stride/schemas';

// Strava payloads are loosely typed; we validate on the way out via Activity.parse.
type Raw = Record<string, any>;

export function mapSportType(stravaType: string | undefined): SportType {
  switch (stravaType) {
    case 'Run':
    case 'VirtualRun':
      return stravaType === 'VirtualRun' ? 'treadmill_run' : 'run';
    case 'TrailRun':
      return 'trail_run';
    case 'Treadmill':
      return 'treadmill_run';
    case 'Walk':
      return 'walk';
    case 'Hike':
      return 'hike';
    default:
      return 'other';
  }
}

/** Strava's `workout_type` value that marks a run as a race. */
export const STRAVA_RUN_RACE_WORKOUT_TYPE = 1;

const RUN_SPORTS: ReadonlySet<SportType> = new Set(['run', 'trail_run', 'treadmill_run']);

const optInt = (v: unknown): number | undefined =>
  typeof v === 'number' && Number.isInteger(v) ? v : undefined;
const optCount = (v: unknown): number | undefined => {
  const n = optInt(v);
  return n !== undefined && n >= 0 ? n : undefined;
};
const optString = (v: unknown): string | undefined =>
  typeof v === 'string' && v.length > 0 ? v : undefined;

/**
 * Whether a Strava activity is flagged as a race. Strava's `workout_type`
 * numbering is per sport (1 = race only for runs; rides use 11), so the flag is
 * true only for run sports with `workout_type === 1`.
 */
export function isStravaRaceFlagged(
  sportType: SportType,
  stravaWorkoutType: number | undefined,
): boolean {
  return RUN_SPORTS.has(sportType) && stravaWorkoutType === STRAVA_RUN_RACE_WORKOUT_TYPE;
}

/** Map a Strava summary/detailed activity JSON object to a normalized Activity. */
export function mapActivity(raw: Raw, fetchedAt?: string): Activity {
  const sportType = mapSportType(raw.sport_type ?? raw.type);
  const stravaWorkoutType = optInt(raw.workout_type);
  return Activity.parse({
    id: String(raw.id),
    source: 'strava',
    sportType,
    name: raw.name ?? 'Untitled',
    startDate: raw.start_date,
    startDateLocal: raw.start_date_local,
    timezone: raw.timezone,
    distance: raw.distance ?? 0,
    movingTime: raw.moving_time ?? 0,
    elapsedTime: raw.elapsed_time ?? 0,
    totalElevationGain: raw.total_elevation_gain ?? 0,
    elevHigh: raw.elev_high,
    elevLow: raw.elev_low,
    averageSpeed: raw.average_speed,
    maxSpeed: raw.max_speed,
    averageHeartrate: raw.average_heartrate,
    maxHeartrate: raw.max_heartrate,
    hasHeartrate: raw.has_heartrate ?? false,
    averageCadence: raw.average_cadence,
    trainer: raw.trainer ?? false,
    manual: raw.manual ?? false,
    // All read from the summary payload already fetched: no extra calls or scopes.
    stravaWorkoutType,
    isRaceFlagged: isStravaRaceFlagged(sportType, stravaWorkoutType),
    prCount: optCount(raw.pr_count),
    achievementCount: optCount(raw.achievement_count),
    gearId: optString(raw.gear_id),
    summaryPolyline: optString(raw.map?.summary_polyline),
    fetchedAt,
  });
}

/** Map a key_by_type=true streams response to normalized ActivityStreams. */
export function mapStreams(raw: Raw): ActivityStreams {
  const pick = (key: string): number[] | undefined => {
    const data = raw?.[key]?.data;
    return Array.isArray(data) ? data : undefined;
  };
  const streams: ActivityStreams = {};
  const time = pick('time');
  if (time) streams.time = time;
  const distance = pick('distance');
  if (distance) streams.distance = distance;
  const altitude = pick('altitude');
  if (altitude) streams.altitude = altitude;
  const velocity = pick('velocity_smooth');
  if (velocity) streams.velocitySmooth = velocity;
  const heartrate = pick('heartrate');
  if (heartrate) streams.heartrate = heartrate;
  const cadence = pick('cadence');
  if (cadence) streams.cadence = cadence;
  const watts = pick('watts');
  if (watts) streams.watts = watts;
  const grade = pick('grade_smooth');
  if (grade) streams.gradeSmooth = grade;
  const moving = raw?.moving?.data;
  if (Array.isArray(moving)) streams.moving = moving;
  const latlng = raw?.latlng?.data;
  // All-or-nothing: dropping single fixes would misalign latlng with time/distance.
  const isFix = (p: unknown): p is [number, number] =>
    Array.isArray(p) && p.length === 2 && typeof p[0] === 'number' && typeof p[1] === 'number';
  if (Array.isArray(latlng) && latlng.every(isFix)) streams.latlng = latlng;
  return streams;
}
