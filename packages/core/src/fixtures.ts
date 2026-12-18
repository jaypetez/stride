import {
  type Activity,
  type ActivityStreams,
  type AthleteProfile,
  type PersonalRecords,
  RaceGoal,
  type WellnessDay,
} from '@stride/schemas';
import { personalRecordsFrom } from './science/best-efforts';
import { addDays, toDateKey } from './science/dates';
import { detectRaceResults, resolveRaceResults } from './science/race';

/**
 * Deterministic synthetic data so `stride analyze --demo` and the test suite can
 * run with no network and no credentials. NOT real Strava data.
 */

export const DEMO_PROFILE: AthleteProfile = {
  id: 'demo',
  name: 'Demo Runner',
  sex: 'unspecified',
  age: 35,
  weightKg: 70,
  units: 'metric',
  experienceLevel: 'intermediate',
  thresholdSpeedMps: 3.33, // ~5:00/km threshold pace
  lthr: 165,
  maxHr: 188,
  restingHr: 50,
  // PLAN-004: the VDOT this threshold implies (thresholdSpeedFromVdot(40.9) =
  // 3.332 m/s, within 0.01 of 3.33). The demo used to say VDOT 50, which means
  // 3.92 m/s and contradicted its own threshold; matching the threshold is the
  // conservative fix and keeps every load/zone/plan number unchanged.
  vdot: 40.9,
  goals: 'Run a strong 10k',
  injuryHistory: [],
  medicalClearance: true,
  healthFlags: [],
};

/**
 * The demo's "today": the morning after the last bundled demo run (2026-07-08).
 * Demo surfaces anchor their clock HERE (unless STRIDE_NOW pins another one)
 * rather than to the wall clock, so the demo race is always in the future, the
 * phase is defined and CTL has not decayed — whenever the demo is run.
 */
export const DEMO_NOW_ISO = '2026-07-09T00:00:00Z';

/** Days from the demo "today" to the demo race (2026-07-09 → 2026-09-06: build phase). */
export const DEMO_RACE_LEAD_DAYS = 59;

/** The demo reference clock: an explicit pin (STRIDE_NOW / --now) wins, else {@link DEMO_NOW_ISO}. */
export function demoNowIso(pinned?: string): string {
  return pinned ?? DEMO_NOW_ISO;
}

/** Deterministic day-to-day wobble (bpm) around the demo resting HR. */
const DEMO_RHR_WOBBLE = [0, 1, -1, 0, 2, -1, 1, 0, -2, 1, 0, -1];

/** Demo HRV centre, ms: `core:shared`'s demo season starts at 58 ms and ends near 64. */
const DEMO_HRV_BASE_MS = 62;
/** Demo HRV dip at the peak of each 4-week load cycle, ms (`core:shared`: 4 x the fatigue wave). */
const DEMO_HRV_FATIGUE_MS = 4;
/** Deterministic night-to-night HRV wobble, ms (`core:shared` draws +/- 5 ms at random). */
const DEMO_HRV_WOBBLE = [0, 2.5, -1.5, 3, -3.5, 1, -2, 4, -0.5, 1.5, -4, 2];
/** Demo sleep centre, hours (`core:shared`: 7.3 h). */
const DEMO_SLEEP_HOURS = 7.3;
/** Deterministic night-to-night sleep wobble, hours (`core:shared` draws +/- 0.75 h at random). */
const DEMO_SLEEP_WOBBLE = [0, 0.4, -0.3, 0.6, -0.5, 0.2, -0.7, 0.5, 0.1, -0.2, 0.7, -0.4];

/**
 * Demo morning check-ins (RACE-023): a resting HR around the demo profile's 50
 * bpm for the 37 days ending on the demo "today" (`nowIso`), with every 5th
 * day skipped like real manual logging. The trend is `normal`, so demo
 * readiness is driven by form/workload alone.
 *
 * NAV-001: each check-in also carries HRV (ms) and sleep (hours), shaped like
 * `core:shared`'s demo season (`DemoDataGenerator`): HRV dips with a 4-week
 * fatigue wave around a slowly rising centre, sleep wobbles around 7.3 h. The
 * Kotlin demo draws its noise from a seeded RNG; this one uses fixed tables, so
 * the two have the same shape, not the same numbers.
 */
export function demoWellness(nowIso: string = DEMO_NOW_ISO): WellnessDay[] {
  const today = toDateKey(nowIso);
  const out: WellnessDay[] = [];
  for (let i = 36; i >= 0; i--) {
    if (i % 5 === 4) continue;
    const offset = 36 - i;
    const fatigue = Math.sin(((offset / 7) * Math.PI) / 2);
    const wobble = (table: readonly number[]) => table[i % table.length] ?? 0;
    out.push({
      date: addDays(today, -i),
      restingHr: 50 + (DEMO_RHR_WOBBLE[i % DEMO_RHR_WOBBLE.length] ?? 0),
      hrv: Number(
        (DEMO_HRV_BASE_MS - DEMO_HRV_FATIGUE_MS * fatigue + wobble(DEMO_HRV_WOBBLE)).toFixed(1),
      ),
      sleepHours: Number((DEMO_SLEEP_HOURS + wobble(DEMO_SLEEP_WOBBLE)).toFixed(1)),
    });
  }
  return out;
}

/**
 * The single demo goal race, {@link DEMO_RACE_LEAD_DAYS} after the demo
 * "today" (`nowIso`, default {@link DEMO_NOW_ISO}). Every app's demo mode uses
 * this; no app hard-codes a demo date.
 */
export function demoGoal(nowIso: string = DEMO_NOW_ISO): RaceGoal {
  return RaceGoal.parse({
    distance: '10k',
    name: '10k',
    date: addDays(toDateKey(nowIso), DEMO_RACE_LEAD_DAYS),
  });
}

/**
 * Build a steady run with mild rolling hills. `intensityMps` sets the average
 * flat speed; a gentle sinusoidal grade and HR drift make the streams realistic.
 */
function buildStreams(durationSec: number, intensityMps: number, baseHr: number): ActivityStreams {
  const time: number[] = [];
  const distance: number[] = [];
  const altitude: number[] = [];
  const velocitySmooth: number[] = [];
  const heartrate: number[] = [];
  let dist = 0;
  let alt = 100;
  for (let t = 0; t <= durationSec; t++) {
    // Rolling grade: +/-4% on a slow sine wave.
    const grade = 0.04 * Math.sin(t / 120);
    // Runner holds effort, so speed dips slightly uphill.
    const speed = intensityMps * (1 - grade * 1.5);
    dist += speed;
    alt += speed * grade;
    // HR rises with effort and drifts up over time (cardiac drift).
    const drift = (t / durationSec) * 4;
    const hr = baseHr + grade * 120 + drift;
    time.push(t);
    distance.push(Number(dist.toFixed(1)));
    altitude.push(Number(alt.toFixed(1)));
    velocitySmooth.push(Number(speed.toFixed(3)));
    heartrate.push(Math.round(hr));
  }
  return { time, distance, altitude, velocitySmooth, heartrate };
}

export function demoActivity(): Activity {
  const durationSec = 2700; // 45 min
  const streams = buildStreams(durationSec, 2.75, 138); // easy aerobic effort
  const dist = streams.distance![streams.distance!.length - 1];
  const hrArr = streams.heartrate!;
  return {
    id: 'demo-activity',
    source: 'manual',
    sportType: 'run',
    name: 'Demo Rolling-Hills Run',
    startDate: '2026-07-08T06:00:00Z',
    startDateLocal: '2026-07-08T08:00:00',
    timezone: 'Europe/Nairobi',
    distance: dist,
    movingTime: durationSec,
    elapsedTime: durationSec,
    totalElevationGain: 120,
    averageSpeed: dist / durationSec,
    averageHeartrate: Math.round(hrArr.reduce((a, b) => a + b, 0) / hrArr.length),
    maxHeartrate: Math.max(...hrArr),
    hasHeartrate: true,
    trainer: false,
    manual: false,
    streams,
  };
}

/** Day offsets (from 2026-05-25) of the demo races: Sat 2026-06-13 and Sun 2026-06-28. */
const DEMO_PARKRUN_DAY = 19;
const DEMO_HALF_DAY = 34;

/** A ~6-week history of runs for PMC/ACWR/plan demos (summaries, no streams). */
export function demoHistory(): Activity[] {
  const activities: Activity[] = [];
  const start = Date.UTC(2026, 4, 25); // 2026-05-25
  const pattern = [
    { km: 8, minPerKm: 5.5, hard: false },
    { km: 0, minPerKm: 0, hard: false }, // rest
    { km: 10, minPerKm: 5.3, hard: false },
    { km: 6, minPerKm: 4.6, hard: true },
    { km: 8, minPerKm: 5.5, hard: false },
    { km: 0, minPerKm: 0, hard: false }, // rest
    { km: 16, minPerKm: 5.7, hard: false },
  ];
  for (let day = 0; day < 42; day++) {
    const spec = pattern[day % 7];
    if (spec.km === 0) continue;
    const ms = start + day * 86_400_000;
    const dt = new Date(ms);
    const iso = dt.toISOString();
    const dateKey = iso.slice(0, 10);
    const distance = spec.km * 1000;
    const movingTime = Math.round(spec.km * spec.minPerKm * 60);
    const avgSpeed = distance / movingTime;
    const avgHr = spec.hard ? 172 : 148;
    // Day 34 (Sun 2026-06-28) is the half marathon below, not a long run.
    if (day === DEMO_HALF_DAY) continue;
    activities.push({
      id: `demo-hist-${day}`,
      source: 'manual',
      sportType: 'run',
      name: spec.hard ? 'Tempo Run' : spec.km >= 14 ? 'Long Run' : 'Easy Run',
      startDate: iso,
      startDateLocal: `${dateKey}T08:00:00`,
      distance,
      movingTime,
      elapsedTime: movingTime,
      totalElevationGain: 30,
      averageSpeed: avgSpeed,
      averageHeartrate: avgHr,
      maxHeartrate: avgHr + 12,
      hasHeartrate: true,
      trainer: false,
      manual: false,
    });
  }
  // Two races (RACE-011 positives for race detection). They carry no source
  // race flag, so the scorer must find them from name, distance, effort and
  // timing alone; the weekly Tempo Run is the hard-but-not-a-race negative.
  activities.push(
    demoRace({
      day: DEMO_PARKRUN_DAY,
      id: 'demo-race-parkrun',
      name: 'Saturday parkrun',
      localTime: '09:00:00',
      distance: 5000,
      movingTime: 1230, // 20:30
      averageHeartrate: 176,
    }),
    demoRace({
      day: DEMO_HALF_DAY,
      id: 'demo-race-half',
      name: 'City Half Marathon',
      localTime: '07:30:00',
      distance: 21097.5,
      movingTime: 5760, // 1:36:00
      averageHeartrate: 168,
    }),
  );
  return activities.sort((a, b) => a.startDate.localeCompare(b.startDate));
}

function demoRace(spec: {
  day: number;
  id: string;
  name: string;
  localTime: string;
  distance: number;
  movingTime: number;
  averageHeartrate: number;
}): Activity {
  const dateKey = new Date(Date.UTC(2026, 4, 25) + spec.day * 86_400_000)
    .toISOString()
    .slice(0, 10);
  return {
    id: spec.id,
    source: 'manual',
    sportType: 'run',
    name: spec.name,
    startDate: `${dateKey}T00:00:00.000Z`,
    startDateLocal: `${dateKey}T${spec.localTime}`,
    distance: spec.distance,
    movingTime: spec.movingTime,
    elapsedTime: spec.movingTime + 5,
    totalElevationGain: 30,
    averageSpeed: spec.distance / spec.movingTime,
    averageHeartrate: spec.averageHeartrate,
    maxHeartrate: spec.averageHeartrate + 10,
    hasHeartrate: true,
    trainer: false,
    manual: false,
  };
}

/**
 * The demo personal-records table (RACE-013) as of `nowIso` (default
 * {@link DEMO_NOW_ISO}). The bundled history is summaries only (no streams), so
 * its PRs come from the two demo races (the parkrun 5k and the half marathon,
 * found by the race scorer); the streamed demo activity (2026-07-08) supplies
 * the short-distance segment PRs (400 m, 1 km, 1 mile), which are "new" on the
 * demo "today". Deterministic for a given `nowIso`.
 */
export function demoPersonalRecords(nowIso: string = DEMO_NOW_ISO): PersonalRecords {
  const history = demoHistory();
  const races = resolveRaceResults(
    detectRaceResults(history, { profile: DEMO_PROFILE }, DEMO_NOW_ISO),
    [],
  );
  return personalRecordsFrom([...history, demoActivity()], races, nowIso);
}
