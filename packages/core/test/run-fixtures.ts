import type {
  Activity,
  PlanDay,
  PlanProgress,
  PlanSessionStatus,
  TrainingPlan,
  WorkoutStep,
  WorkoutSuggestion,
} from '@stride/schemas';
import type { ReviewActivity, ReviewWellness } from '../src/coach/week-review';
import { addDays } from '../src/science/dates';

/** mulberry32: seeded noise, so every fixture run is the same each time. */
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

/** A stretch at one pace (s/km); pace 0 stands still. `grade` is a fraction, `hr` a target. */
export interface Stretch {
  sec: number;
  pace: number;
  grade?: number;
  hr?: number;
}

export interface FixtureOptions {
  seed?: number;
  /** Seconds between samples. */
  dt?: number;
  /** Random share added to or taken from each sample's speed. */
  noise?: number;
  /** Heart-rate rise over the whole run, bpm. */
  drift?: number;
  over?: Partial<Activity>;
}

const r1 = (x: number) => Number(x.toFixed(1));

/** A run with streams, one stretch after another. */
export function runOf(stretches: Stretch[], o: FixtureOptions = {}): Activity {
  const rand = rng(o.seed ?? 1);
  const dt = o.dt ?? 2;
  const total = stretches.reduce((m, s) => m + s.sec, 0);
  const time = [0];
  const distance = [0];
  const altitude = [100];
  const heartrate = [stretches[0].hr ?? 140];
  let d = 0;
  let alt = 100;
  let moving = 0;
  for (const s of stretches) {
    for (let t = 0; t < s.sec; t += dt) {
      const speed = s.pace > 0 ? (1000 / s.pace) * (1 + (rand() - 0.5) * 2 * (o.noise ?? 0.08)) : 0;
      d += speed * dt;
      alt += speed * dt * (s.grade ?? 0);
      if (speed > 0) moving += dt;
      const at = time[time.length - 1] + dt;
      time.push(at);
      distance.push(r1(d));
      altitude.push(r1(alt));
      heartrate.push(
        Math.round((s.hr ?? 140) + ((o.drift ?? 0) * at) / total + (rand() - 0.5) * 4),
      );
    }
  }
  const elapsed = time[time.length - 1];
  return {
    id: 'run',
    source: 'upload',
    sportType: 'run',
    name: 'Run',
    startDate: '2026-07-01T06:00:00Z',
    startDateLocal: '2026-07-01T08:00:00',
    distance: r1(d),
    movingTime: moving,
    elapsedTime: elapsed,
    totalElevationGain: 0,
    averageSpeed: d / Math.max(1, moving),
    averageHeartrate: r1(heartrate.reduce((a, b) => a + b, 0) / heartrate.length),
    hasHeartrate: true,
    trainer: false,
    manual: false,
    streams: { time, distance, altitude, heartrate },
    ...o.over,
  };
}

/** `run` without the samples between two times: the watch wrote nothing there. */
export function lostSamples(run: Activity, fromSec: number, toSec: number): Activity {
  const s = run.streams ?? {};
  const keep = (s.time ?? []).map((t) => t <= fromSec || t >= toSec);
  const cut = <T>(xs: T[] | undefined) => xs?.filter((_, i) => keep[i]);
  return {
    ...run,
    streams: {
      time: cut(s.time),
      distance: cut(s.distance),
      altitude: cut(s.altitude),
      heartrate: cut(s.heartrate),
    },
  };
}

/** `run` with its distance standing still between two times, then jumping to where the runner is: GPS lost. */
export function frozenGps(run: Activity, fromSec: number, toSec: number): Activity {
  const time = run.streams?.time ?? [];
  let held = 0;
  const distance = run.streams?.distance?.map((d, i) => {
    if (time[i] > fromSec && time[i] < toSec) return held;
    held = d;
    return d;
  });
  return { ...run, streams: { ...run.streams, distance } };
}

export function session(steps: WorkoutStep[] | undefined, over: Partial<WorkoutSuggestion> = {}) {
  return {
    type: 'interval',
    title: 'Session',
    description: '',
    rationale: '',
    date: '2026-07-01',
    ...(steps ? { steps } : {}),
    ...over,
  } as WorkoutSuggestion;
}

export const EASY = { fastSecPerKm: 320, slowSecPerKm: 360 };
export const INTERVAL = { fastSecPerKm: 236, slowSecPerKm: 242 };
export const TEMPO = { fastSecPerKm: 255, slowSecPerKm: 262 };

/** 15 min E, 5 x 3 min I with 2 min jog, 10 min E. */
export const INTERVALS = session([
  { kind: 'warmup', intensity: 'E', durationSec: 900, paceRange: EASY },
  {
    repeat: 5,
    steps: [
      { kind: 'work', intensity: 'I', durationSec: 180, paceRange: INTERVAL },
      { kind: 'recovery', intensity: 'jog', durationSec: 120 },
    ],
  },
  { kind: 'cooldown', intensity: 'E', durationSec: 600, paceRange: EASY },
]);

/** The reps of {@link INTERVALS} as run: `paces` one per rep. */
export function reps(paces: number[], jog = 420): Stretch[] {
  return paces.flatMap((pace) => [
    { sec: 180, pace, hr: 172 },
    { sec: 120, pace: jog, hr: 150 },
  ]);
}

export const LONG = session(
  [{ kind: 'steady', intensity: 'E', durationSec: 7200, paceRange: EASY }],
  { type: 'long' },
);

/** One planned day: its sessions, or a rest day. */
const day = (n: number, date: string, sessions: WorkoutSuggestion[]): PlanDay => ({
  day: n,
  date,
  sessions:
    sessions.length > 0
      ? sessions.map((s) => ({ ...s, date }))
      : [session(undefined, { type: 'rest', title: 'Rest', date })],
});

const easy = (km: number) =>
  session(undefined, {
    type: 'easy',
    label: 'E',
    title: `${km} km easy`,
    targetDistanceM: km * 1000,
    targetDurationSec: km * 340,
  });
const quality = {
  ...INTERVALS,
  title: '5 × 3 min',
  targetDistanceM: 9500,
  targetDurationSec: 3000,
};
const long = (km: number) =>
  session(undefined, {
    type: 'long',
    label: 'E',
    title: `${km} km long run`,
    targetDistanceM: km * 1000,
    targetDurationSec: km * 345,
  });
const race = session(undefined, {
  type: 'race',
  title: 'Race day: 10k',
  targetDistanceM: 10_000,
  targetDurationSec: 2550,
  targetPaceSecPerKm: 255,
});

/** Monday 2026-06-29: two rest days, 3 easy runs, 5 × 3 min on Wednesday and a long run; then a race week. */
export const REVIEW_PLAN: TrainingPlan = {
  id: 'review-plan',
  createdAt: '2026-06-01T00:00:00Z',
  goal: { distance: '10k', date: '2026-07-12' },
  startDate: '2026-06-29',
  endDate: '2026-07-12',
  weeks: [
    {
      weekNumber: 1,
      phase: 'build',
      focus: 'Build',
      days: [
        day(1, '2026-06-29', []),
        day(2, '2026-06-30', [easy(8)]),
        day(3, '2026-07-01', [quality]),
        day(4, '2026-07-02', [easy(6)]),
        day(5, '2026-07-03', []),
        day(6, '2026-07-04', [easy(6)]),
        day(7, '2026-07-05', [long(18)]),
      ],
    },
    {
      weekNumber: 2,
      phase: 'taper',
      focus: 'Race week',
      days: [
        day(1, '2026-07-06', []),
        day(2, '2026-07-07', [easy(6)]),
        day(3, '2026-07-08', [quality]),
        day(4, '2026-07-09', [easy(5)]),
        day(5, '2026-07-10', []),
        day(6, '2026-07-11', [easy(3)]),
        day(7, '2026-07-12', [race]),
      ],
    },
  ],
} as TrainingPlan;

/** {@link REVIEW_PLAN} with its long run on 5 July cut to 20 minutes, shorter than that week's easy runs (#1223). */
export const SHORT_LONG_PLAN: TrainingPlan = {
  ...REVIEW_PLAN,
  weeks: REVIEW_PLAN.weeks.map((w) => ({
    ...w,
    days: w.days.map((d) => ({
      ...d,
      sessions: d.sessions.map((s) =>
        s.type === 'long'
          ? {
              ...s,
              title: 'Long run (20 min)',
              description: 'Run easy for 20 minutes.',
              rationale: 'The long run builds endurance.',
              targetDistanceM: 3500,
              targetDurationSec: 1200,
            }
          : s,
      ),
    })),
  })),
};

/** Progress of {@link REVIEW_PLAN}: `statuses` by date; a done session is matched to the activity `a-<date>`. */
export function reviewProgress(statuses: Record<string, PlanSessionStatus>): PlanProgress {
  return {
    planId: REVIEW_PLAN.id,
    updatedAt: '2026-07-06T08:00:00Z',
    entries: Object.entries(statuses).map(([date, status]) => ({
      key: `${date}.0`,
      date,
      index: 0,
      status,
      ...(status === 'completed' || status === 'partial' ? { activityId: `a-${date}` } : {}),
      source: 'matcher' as const,
    })),
    overrides: [],
  };
}

export const reviewRun = (date: string, km: number, over: Partial<ReviewActivity> = {}) =>
  ({
    id: `a-${date}`,
    date,
    isRun: true,
    distanceM: km * 1000,
    durationSec: km * 340,
    load: km * 5.5,
    ...over,
  }) satisfies ReviewActivity;

/** Five weeks of wellness: normal is `rhr` bpm and `sleep` h, the last week `weekRhr` and `weekSleep`. */
export function reviewWellness(rhr: number, sleep: number, weekRhr: number, weekSleep: number) {
  return Array.from(
    { length: 35 },
    (_, i): ReviewWellness => ({
      date: addDays('2026-06-01', i),
      restingHr: (i < 28 ? rhr : weekRhr) + (i % 3) - 1,
      sleepHours: Number(((i < 28 ? sleep : weekSleep) + ((i % 5) - 2) / 10).toFixed(1)),
    }),
  );
}
