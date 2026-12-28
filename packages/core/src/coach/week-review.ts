/**
 * The week review (RVP execution lane): one training week against its plan, in plain words, and what matters next week.
 *
 * Wording rules (`week-review.guardrail.test.ts`): a rest day taken as planned is something done; a session that did
 * not happen is stated once, without blame and never with advice to make it up; nothing here suggests more training.
 *
 * It only reports numbers other engine code computed (matching, load, records, execution). Sleep and resting heart rate
 * are compared with the four weeks before the week, never with other people.
 */
import type {
  PlanProgress,
  PlanSessionStatus,
  TrainingPlan,
  WorkoutSuggestion,
} from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from '../science/dates';
import { mean } from '../science/util';
import type { ExecutionReport, StepStatus } from './execution';
import { plannedIntensityLevel, planSessions, sessionKey } from './matching';
import { planAsShown } from './plan-shown';
import { danielsPoints } from './steps';

/** Days before the week that make up "your normal". Engineering default. */
export const REVIEW_NORMAL_DAYS = 28;
/** Readings "normal" needs, and readings the week needs. Engineering defaults. */
export const REVIEW_NORMAL_MIN = 7;
export const REVIEW_WEEK_MIN = 3;
/** How far from normal is worth a word. Engineering defaults. */
export const REVIEW_SLEEP_HOURS = 0.5;
export const REVIEW_RESTING_HR_BPM = 3;
/** Sessions of next week the review names. */
export const REVIEW_NEXT_SESSIONS = 3;

/** One activity of any sport; `load` is the engine's (total load). */
export interface ReviewActivity {
  id: string;
  /** YYYY-MM-DD, local. */
  date: string;
  isRun: boolean;
  distanceM: number;
  durationSec: number;
  load: number;
  /** Load from running only, when the caller has it as a separate number. */
  runningLoad?: number;
}

export interface ReviewWellness {
  date: string;
  restingHr?: number;
  sleepHours?: number;
}

export interface ReviewRecord {
  /** YYYY-MM-DD. */
  date: string;
  /** The record's distance in words, e.g. "5 km". */
  label: string;
  timeSec: number;
  previousTimeSec?: number;
}

export interface ReviewPlanChange {
  date: string;
  /** One plain sentence, as the plan's own change log words it. */
  text: string;
}

export interface WeekReviewInput {
  /** The Monday of the week, YYYY-MM-DD. */
  weekStart: string;
  /** Today, YYYY-MM-DD: a week that is not over is reviewed up to it. */
  asOf: string;
  plan?: TrainingPlan | null;
  progress?: PlanProgress | null;
  activities: readonly ReviewActivity[];
  wellness?: readonly ReviewWellness[];
  records?: readonly ReviewRecord[];
  planChanges?: readonly ReviewPlanChange[];
  /** Execution reports of matched runs, by session key. */
  execution?: Readonly<Record<string, Pick<ExecutionReport, 'status' | 'summary'>>>;
  /** A check-in rests today or stops training: the review keeps its facts and gives no advice for the next runs. */
  resting?: boolean;
  /**
   * Dates (YYYY-MM-DD) a check-in held or eased, or on which the runner was told to do less for another reason. What
   * they were asked to do instead is not known, so once such a day is over its session is left out of the review: it
   * is not compared with the harder session of the plan (#1269).
   */
  notJudged?: readonly string[];
}

/** How a planned session stands in the review. */
export type ReviewSessionState = 'done' | 'partly_done' | 'not_done' | 'skipped' | 'to_come';

export const REVIEW_STATE_TEXT: Readonly<Record<ReviewSessionState, string>> = {
  done: 'Done',
  partly_done: 'Partly done',
  not_done: 'Not done',
  skipped: 'Left out',
  to_come: 'Still to come',
};

export interface ReviewKeySession {
  key: string;
  date: string;
  title: string;
  state: ReviewSessionState;
  activityId?: string;
  executionStatus?: StepStatus;
  executionSummary?: string;
}

/** A week's average against normal. */
export interface ReviewVital {
  average: number;
  normal: number;
  /** Average minus normal. */
  delta: number;
  /** Days of the week with a reading. */
  days: number;
  word: 'higher' | 'normal' | 'lower';
  text: string;
}

export type ReviewWhy = 'race' | 'long_run' | 'faster_running' | 'easy_running';

export const REVIEW_WHY_TEXT: Readonly<Record<ReviewWhy, string>> = {
  race: 'Race day',
  long_run: 'The long run of the week',
  faster_running: 'Faster running',
  easy_running: 'Easy running that builds your base',
};

export interface ReviewNextSession {
  key: string;
  date: string;
  title: string;
  distanceM?: number;
  durationSec?: number;
  why: ReviewWhy;
}

export interface WeekReview {
  weekStart: string;
  weekEnd: string;
  /** The week is not over: the counts run up to and including today. */
  inProgress: boolean;
  hasPlan: boolean;
  running: {
    count: number;
    distanceM: number;
    durationSec: number;
    /** The whole week's plan; absent without one. */
    plannedDistanceM?: number;
    plannedDurationSec?: number;
  };
  /** Every sport. */
  load: { total: number; previousWeek: number; running?: number };
  otherActivities: number;
  /** Sessions of the week up to today, plus the rest days. */
  sessions: {
    planned: number;
    done: number;
    partlyDone: number;
    notDone: number;
    skipped: number;
    toCome: number;
    restDaysPlanned: number;
    restDaysTaken: number;
  };
  /** Runs done or partly done, of those plus the runs that did not happen. Rest days have their own count and line. */
  kept: { done: number; of: number };
  keySessions: ReviewKeySession[];
  sleep?: ReviewVital;
  restingHr?: ReviewVital;
  records: ReviewRecord[];
  planChanges: ReviewPlanChange[];
  nextWeek?: { weekStart: string; distanceM: number; sessions: ReviewNextSession[] };
  headline: string;
  lines: string[];
}

const r1 = (x: number): number => Number(x.toFixed(1));

const STATE_OF: Readonly<Record<PlanSessionStatus, ReviewSessionState>> = {
  completed: 'done',
  partial: 'partly_done',
  missed: 'not_done',
  skipped: 'skipped',
};

const inRange = (date: string, from: string, to: string): boolean => date >= from && date <= to;

const count = (n: number, one: string, many: string): string => `${n} ${n === 1 ? one : many}`;

function whyOf(session: WorkoutSuggestion): ReviewWhy {
  if (session.type === 'race') return 'race';
  if (session.type === 'long') return 'long_run';
  return plannedIntensityLevel(session) >= 1 ? 'faster_running' : 'easy_running';
}

const WHY_RANK: Readonly<Record<ReviewWhy, number>> = {
  race: 3,
  long_run: 2,
  faster_running: 2,
  easy_running: 1,
};

/** How much of the week a session carries: its Daniels points, or its minutes at the easy rate without steps. */
function weight(session: WorkoutSuggestion): number {
  if (session.steps && session.steps.length > 0) return danielsPoints(session.steps);
  const sec = session.targetDurationSec ?? ((session.targetDistanceM ?? 0) / 1000) * 360;
  return (sec / 60) * 0.2;
}

function vital(
  readings: ReadonlyArray<{ date: string; value: number }>,
  weekStart: string,
  weekEnd: string,
  margin: number,
  text: (word: ReviewVital['word']) => string,
): ReviewVital | undefined {
  const week = readings.filter((r) => inRange(r.date, weekStart, weekEnd));
  const base = readings.filter((r) =>
    inRange(r.date, addDays(weekStart, -REVIEW_NORMAL_DAYS), addDays(weekStart, -1)),
  );
  if (week.length < REVIEW_WEEK_MIN || base.length < REVIEW_NORMAL_MIN) return undefined;
  const average = r1(mean(week.map((r) => r.value)));
  const normal = r1(mean(base.map((r) => r.value)));
  const delta = r1(average - normal);
  const word = delta >= margin ? 'higher' : delta <= -margin ? 'lower' : 'normal';
  return { average, normal, delta, days: week.length, word, text: text(word) };
}

const SLEEP_TEXT: Readonly<Record<ReviewVital['word'], string>> = {
  higher: 'You slept more than is normal for you.',
  normal: 'Your sleep was about normal for you.',
  lower: 'You slept less than is normal for you.',
};

const SHORT_NIGHT_ADVICE = 'An easy day is a good answer to a short night.';

const RESTING_HR_TEXT: Readonly<Record<ReviewVital['word'], string>> = {
  higher:
    'Your resting heart rate was higher than is normal for you. That can mean tiredness, heat or a cold coming on.',
  normal: 'Your resting heart rate was normal for you.',
  lower: 'Your resting heart rate was lower than is normal for you.',
};

/** The review of the week starting on `input.weekStart`. */
export function weekReview(input: WeekReviewInput): WeekReview {
  const weekStart = toDateKey(input.weekStart);
  const weekEnd = addDays(weekStart, 6);
  const asOf = toDateKey(input.asOf);
  const inProgress = asOf <= weekEnd;
  const until = inProgress ? asOf : weekEnd;
  const plan = input.plan ? planAsShown(input.plan, input.progress) : null;
  const resting = input.resting ?? false;

  const week = input.activities.filter((a) => inRange(a.date, weekStart, until));
  const runs = week.filter((a) => a.isRun);
  const previous = input.activities.filter((a) =>
    inRange(a.date, addDays(weekStart, -7), addDays(weekStart, -1)),
  );
  const total = (xs: readonly ReviewActivity[], f: (a: ReviewActivity) => number) =>
    xs.reduce((sum, a) => sum + f(a), 0);
  const runningLoads = week.map((a) => a.runningLoad).filter((v): v is number => v !== undefined);

  const all = plan ? planSessions(plan) : [];
  const inWeek = all.filter((s) => inRange(s.date, weekStart, weekEnd));
  const notJudged = new Set(input.notJudged ?? []);
  // Today's session is already the eased one in the plan given here.
  const planned = inWeek.filter((s) => !(s.date < asOf && notJudged.has(s.date)));
  const allJudged = planned.length === inWeek.length;
  const entries = new Map(
    (plan && input.progress?.planId === plan.id ? input.progress.entries : []).map((e) => [
      e.key,
      e,
    ]),
  );
  const states = planned.map((s) => {
    const entry = entries.get(s.key);
    // Without an entry, a day that is over has not been matched yet; it is not called "not done".
    return { ...s, entry, state: entry ? STATE_OF[entry.status] : ('to_come' as const) };
  });
  const stateCount = (state: ReviewSessionState) => states.filter((s) => s.state === state).length;

  // A rest day is a dated plan day with no session but rest.
  const restDays: string[] = [];
  for (const w of plan?.weeks ?? []) {
    for (const day of w.days) {
      const date = day.date ? toDateKey(day.date) : undefined;
      if (!date || !inRange(date, weekStart, weekEnd)) continue;
      if (day.sessions.every((s) => s.type === 'rest')) restDays.push(date);
    }
  }
  const ranOn = new Set(runs.map((a) => a.date));
  // Today's rest day counts once the day is over, unless the week is over too.
  const restOver = restDays.filter((d) => d <= until && !(inProgress && d === asOf));
  const restDaysTaken = restOver.filter((d) => !ranOn.has(d)).length;

  const done = stateCount('done');
  const partlyDone = stateCount('partly_done');
  const notDone = stateCount('not_done');
  const skipped = stateCount('skipped');
  // "2 of 3 runs" next to five runs would be about some of the days only: with a day not judged nothing is said.
  const kept = allJudged
    ? { done: done + partlyDone, of: done + partlyDone + notDone + skipped }
    : { done: 0, of: 0 };

  const keySessions = states
    .filter((s) => whyOf(s.session) !== 'easy_running')
    .map((s): ReviewKeySession => {
      const execution = s.entry?.activityId ? input.execution?.[s.key] : undefined;
      return {
        key: s.key,
        date: s.date,
        title: s.session.title,
        state: s.state,
        ...(s.entry?.activityId ? { activityId: s.entry.activityId } : {}),
        ...(execution
          ? { executionStatus: execution.status, executionSummary: execution.summary }
          : {}),
      };
    });

  const wellness = input.wellness ?? [];
  const sleep = vital(
    wellness.flatMap((w) =>
      w.sleepHours !== undefined ? [{ date: w.date, value: w.sleepHours }] : [],
    ),
    weekStart,
    until,
    REVIEW_SLEEP_HOURS,
    (word) =>
      word === 'lower' && !resting ? `${SLEEP_TEXT[word]} ${SHORT_NIGHT_ADVICE}` : SLEEP_TEXT[word],
  );
  const restingHr = vital(
    wellness.flatMap((w) =>
      w.restingHr !== undefined ? [{ date: w.date, value: w.restingHr }] : [],
    ),
    weekStart,
    until,
    REVIEW_RESTING_HR_BPM,
    (word) => RESTING_HR_TEXT[word],
  );
  const byDate = <T extends { date: string }>(xs: readonly T[] | undefined): T[] =>
    (xs ?? [])
      .filter((x) => inRange(x.date, weekStart, until))
      .sort((a, b) => daysBetween(b.date, a.date));
  const records = byDate(input.records);
  const planChanges = byDate(input.planChanges);

  const nextStart = addDays(weekStart, 7);
  const next = all.filter((s) => inRange(s.date, nextStart, addDays(nextStart, 6)));
  const nextWeek =
    next.length > 0
      ? {
          weekStart: nextStart,
          distanceM: Math.round(next.reduce((m, s) => m + (s.session.targetDistanceM ?? 0), 0)),
          sessions: next
            .map((s) => ({ s, why: whyOf(s.session), weight: weight(s.session) }))
            .sort(
              (a, b) =>
                WHY_RANK[b.why] - WHY_RANK[a.why] ||
                b.weight - a.weight ||
                daysBetween(b.s.date, a.s.date) ||
                a.s.index - b.s.index,
            )
            .slice(0, REVIEW_NEXT_SESSIONS)
            .sort((a, b) => daysBetween(b.s.date, a.s.date) || a.s.index - b.s.index)
            .map(
              ({ s, why }): ReviewNextSession => ({
                key: sessionKey(s.date, s.index),
                date: s.date,
                title: s.session.title,
                ...(s.session.targetDistanceM ? { distanceM: s.session.targetDistanceM } : {}),
                ...(s.session.targetDurationSec
                  ? { durationSec: s.session.targetDurationSec }
                  : {}),
                why,
              }),
            ),
        }
      : undefined;

  // The runs of a day that is not judged count, so there is nothing to hold the week's total against.
  const asked = allJudged ? planned : [];
  const plannedDistanceM = asked.reduce((m, s) => m + (s.session.targetDistanceM ?? 0), 0);
  const plannedDurationSec = asked.reduce((m, s) => m + (s.session.targetDurationSec ?? 0), 0);

  // The matcher gives every past session a status: one without is a sync that has not caught up.
  const unmatched = states.some((s) => s.state === 'to_come' && s.date < asOf);
  let headline: string;
  if (unmatched) {
    headline = 'This week is not lined up with your plan yet.';
  } else if (kept.of === 0) {
    headline =
      runs.length > 0
        ? `${count(runs.length, 'run', 'runs')} ${inProgress ? 'so far this week' : 'this week'}.`
        : inProgress
          ? resting || !allJudged
            ? 'No runs so far this week.'
            : 'Your week is just starting.'
          : 'A week without running. Rest counts too.';
  } else if (kept.done === kept.of) {
    headline = inProgress
      ? 'Everything planned so far is done.'
      : 'You did the whole week as planned.';
  } else if (kept.done === 0) {
    headline = `No runs from the plan ${inProgress ? 'so far this week' : 'this week'}.`;
  } else {
    headline = `You did ${kept.done} of the ${count(kept.of, 'run', 'runs')} the plan asked for${inProgress ? ' so far' : ''}.`;
  }
  const lines: string[] = [];
  if (restDaysTaken > 0) {
    lines.push(
      `${count(restDaysTaken, 'rest day', 'rest days')} taken as planned. Rest is when your body gets stronger.`,
    );
  }
  if (notDone + skipped > 0) {
    const left = `${count(notDone + skipped, 'session', 'sessions')} did not happen.`;
    lines.push(
      resting ? left : `${left} The plan carries on from here; there is nothing to make up.`,
    );
  }
  if (sleep) lines.push(sleep.text);
  if (restingHr) lines.push(restingHr.text);
  if (records.length > 0) {
    lines.push(`${count(records.length, 'new record', 'new records')} this week.`);
  }
  if (planChanges.length > 0) lines.push('Your plan changed this week.');

  return {
    weekStart,
    weekEnd,
    inProgress,
    hasPlan: inWeek.length > 0 || restDays.length > 0,
    running: {
      count: runs.length,
      distanceM: Math.round(total(runs, (a) => a.distanceM)),
      durationSec: Math.round(total(runs, (a) => a.durationSec)),
      ...(plannedDistanceM > 0 ? { plannedDistanceM: Math.round(plannedDistanceM) } : {}),
      ...(plannedDurationSec > 0 ? { plannedDurationSec: Math.round(plannedDurationSec) } : {}),
    },
    load: {
      total: r1(total(week, (a) => a.load)),
      previousWeek: r1(total(previous, (a) => a.load)),
      ...(runningLoads.length > 0
        ? { running: r1(runningLoads.reduce((sum, v) => sum + v, 0)) }
        : {}),
    },
    otherActivities: week.length - runs.length,
    sessions: {
      planned: planned.length,
      done,
      partlyDone,
      notDone,
      skipped,
      toCome: stateCount('to_come'),
      restDaysPlanned: restDays.length,
      restDaysTaken,
    },
    kept,
    keySessions,
    ...(sleep ? { sleep } : {}),
    ...(restingHr ? { restingHr } : {}),
    records,
    planChanges,
    ...(nextWeek ? { nextWeek } : {}),
    headline,
    lines,
  };
}
