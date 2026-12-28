/**
 * Editing a plan by hand: move, swap, shorten or skip a session, take days
 * off, change the running days or the goal, add, move or remove a tune-up race.
 *
 * {@link editPlan} is pure and returns a preview; nothing is saved until the
 * caller stores `plan`, a new revision (so the last plan can come back). Three
 * outcomes:
 *
 * - `ready`: the plan as asked.
 * - `adjusted`: as asked it would break a training limit (`broken` says which,
 *   in plain words), so `plan` is the nearest plan that keeps every limit.
 * - `refused`: no plan. `reason` says why and `nearest` is the closest edit
 *   that would be allowed, when there is one.
 *
 * Past days and days with a run are never touched. A move, swap, shorter
 * session, skip or time off never leaves a week with more distance, load or
 * quality than planned ({@link neverAddsLoad}); a change of days or goal, and a
 * tune-up race moved or taken out, rebuilds the future through `replan` and
 * its guardrails. The date of a race that is almost here is the exception: a
 * small correction keeps the plan and only eases it. Deterministic.
 */
import type {
  PlanDay,
  PlanHold,
  PlanPreferences,
  PlanProgress,
  PlanWeek,
  RaceDistance,
  RaceGoal,
  TrainingPlan,
  TuneUpRace,
  Units,
  WorkoutStep,
  WorkoutSuggestion,
} from '@stride/schemas';
import { PlanPreferences as PlanPreferencesSchema } from '@stride/schemas';
import { easyDaysAfterRace, easyDaysBeforeRace, returnToRunPlan } from '../science/daniels-adjust';
import { addDays, daysBetween, toDateKey } from '../science/dates';
import { danielsWeekTotals, structuredSessionTss } from './daniels-plan';
import {
  DISRUPTION_MIN_SESSION_MIN,
  type DisruptionChange,
  findingKey,
  GAP_CARRY_ON_MAX_DAYS,
  GAP_RESUME_EASY_DAYS,
  GAP_RESUME_FRACTION,
  GAP_RESUME_MAX_DAYS,
  isQualitySession,
  planEditKit as kit,
  neverAddsLoad,
  type PlanDayEdits,
} from './disruptions';
import type { ExtraLongRuns } from './extra-long-runs';
import { KEPT_HISTORY, validatePlan } from './guardrail';
import { holdEdits, holdOn, TUNE_UP_LONG_SHARE, tuneUpEdits } from './plan-keep';
import { planAsShown } from './plan-shown';
import { formatDistanceWords, plainDate, sessionWords } from './plan-words';
import { makeSession, resolveRaceDistanceM, thresholdFromSession, weekDistanceM } from './planner';
import {
  newRaceMinDays,
  planDayDate,
  ReplanError,
  type ReplanOptions,
  replan,
  TRIMMED_NOTE,
  trimmedDays,
  untrimmedFor,
  weakensTaper,
} from './replan';
import { describeSteps, planDisplayUnits, sessionTotals, stepAmount, withSteps } from './steps';
import { goalRaceSession } from './taper';

/** Engineering default: a shortened hard session keeps at least this much warm-up. */
export const SHORTEN_MIN_WARMUP_MIN = 10;
/** Engineering default: a shortened hard session keeps at least this much cool-down. */
export const SHORTEN_MIN_COOLDOWN_MIN = 5;
/** Engineering default: the longest time off a plan can hold; a longer break needs a new plan. */
export const TIME_OFF_MAX_DAYS = 28;
/** Engineering default: a light week after 3-6 days off, counted from the first day back. */
export const TIME_OFF_LIGHT_DAYS = 7;
/** Engineering default: no tune-up race this close to the goal race. */
export const TUNE_UP_MIN_DAYS_BEFORE_GOAL = 7;
/** At most one tune-up race falls in this many days before the goal race. */
export const TUNE_UP_FINAL_DAYS = 21;
/** Engineering default: the shortest tune-up race. */
export const TUNE_UP_MIN_DISTANCE_M = 1000;
/** Engineering default: a tune-up race up to this distance needs no recent run as long. */
export const TUNE_UP_FREE_DISTANCE_M = 5000;
/** The single-run limit: at most +10% on the longest run of the last 30 days. */
export const TUNE_UP_SPIKE = 1.1;
/** Engineering default: how many later weeks are tried for a race date that does not fit. */
export const GOAL_DATE_SEARCH_WEEKS = 8;

/**
 * Engineering default: a goal race may be brought forward this many days to a
 * date nearer than {@link newRaceMinDays}, in total since the plan was built or
 * last re-planned with room for a taper (`raceBuiltFor`). That corrects the date
 * of a race the athlete is about to run; it is not a new, rushed one.
 */
export const RACE_CORRECTION_MAX_DAYS = 3;

/** One edit. Dates are YYYY-MM-DD; a day moves with everything on it. */
export type PlanEditRequest =
  | { kind: 'move'; from: string; to: string }
  | { kind: 'swap'; first: string; second: string }
  | { kind: 'shorten'; date: string; minutes: number }
  | { kind: 'skip'; date: string }
  | { kind: 'time_off'; from: string; to: string }
  | {
      kind: 'days';
      runDaysPerWeek?: number;
      longRunDay?: number;
      qualityDays?: number[];
      unavailableDays?: number[];
    }
  | {
      kind: 'goal';
      date?: string;
      distance?: RaceDistance;
      customDistanceM?: number;
      name?: string;
      goalTimeSec?: number;
      /** Drop the goal time (a new distance also drops it). */
      clearGoalTime?: boolean;
    }
  | { kind: 'add_tune_up'; date: string; distanceM: number; name?: string }
  | { kind: 'remove_tune_up'; date: string }
  | { kind: 'move_tune_up'; from: string; to: string };

/** The athlete's state a rebuild starts from, as for `replan`. */
export type PlanEditOptions = Omit<ReplanOptions, 'reason' | 'gap'>;

export type PlanEditStatus = 'ready' | 'adjusted' | 'refused';

/** A training limit the edit, as asked, would break. */
export interface BrokenRule {
  rule: string;
  /** Plain words. */
  message: string;
  weekNumber?: number;
}

/** A week whose distance changed (null: the week did not exist before, or is gone). */
export interface EditedWeek {
  weekNumber: number;
  beforeKm: number | null;
  afterKm: number | null;
}

export interface PlanEditResult {
  status: PlanEditStatus;
  /** What was asked, in one sentence. */
  summary: string;
  /** Why it was refused. */
  reason: string | null;
  broken: BrokenRule[];
  /** Per-day changes, oldest first. */
  changes: DisruptionChange[];
  weeks: EditedWeek[];
  notes: string[];
  /** The closest edit that would be allowed. */
  nearest: PlanEditRequest | null;
  /** The plan to save on confirmation, one revision on; null when refused. */
  plan: TrainingPlan | null;
  /** See `ReplanResult.untrimmed`. */
  untrimmed?: TrainingPlan;
}

// ---------------------------------------------------------------------------
// Words
// ---------------------------------------------------------------------------

const LIMIT_WORDS: ReadonlyArray<[RegExp, string]> = [
  [/^ramp$/, 'That week would grow too fast from the weeks before it.'],
  [
    /^(back_to_back_hard|load\.(z3_spacing|z2_spacing|back_to_back_q))$/,
    'Two hard days would be too close together.',
  ],
  [/^load\.long_after_quality$/, 'The long run would come right after a hard session.'],
  [/^rest_minimum$/, 'That week would have no rest day.'],
  [/^(long_run_cap|daniels\.long_(cap|time))$/, 'One run would be too big a share of that week.'],
  [/^daniels\.long_recovery$/, 'The week after a longer long run would not be easy enough.'],
  [
    /^load\.single_run_spike$/,
    'One run would be much longer than anything you ran in the last 30 days.',
  ],
  [/^daniels\.taper_/, 'The easier weeks before your race would not be easy enough.'],
  [/^daniels\./, 'The hard part of a session would be too much for that week.'],
];

/** A guardrail rule in plain words. */
export function limitWords(rule: string): string {
  return LIMIT_WORDS.find(([re]) => re.test(rule))?.[1] ?? 'It would break a training limit.';
}

const isRestDay = (day: PlanDay | undefined) =>
  !day || day.sessions.every((s) => s.type === 'rest');
const isRaceDay = (day: PlanDay) => day.sessions.some((s) => s.type === 'race');
const titleOf = (day: PlanDay) =>
  day.sessions
    .filter((s) => s.type !== 'rest')
    .map((s) => `the ${sessionWords(s)}`)
    .join(' and ');

function refused(
  summary: string,
  reason: string,
  nearest: PlanEditRequest | null = null,
  broken: BrokenRule[] = [],
): PlanEditResult {
  return {
    status: 'refused',
    summary,
    reason,
    broken,
    changes: [],
    weeks: [],
    notes: [],
    nearest,
    plan: null,
  };
}

/** The weeks whose distance changed. */
export function editedWeeks(before: TrainingPlan, after: TrainingPlan): EditedWeek[] {
  const km = (p: TrainingPlan) =>
    new Map(
      p.weeks.map(
        (w) => [w.weekNumber, Number((weekDistanceM(w.days) / 1000).toFixed(1))] as const,
      ),
    );
  const b = km(before);
  const a = km(after);
  return [...new Set([...b.keys(), ...a.keys()])]
    .sort((x, y) => x - y)
    .map((n) => ({ weekNumber: n, beforeKm: b.get(n) ?? null, afterKm: a.get(n) ?? null }))
    .filter((w) => w.beforeKm !== w.afterKm);
}

const uniqueRules = (rules: BrokenRule[]): BrokenRule[] =>
  rules.filter(
    (r, i) =>
      rules.findIndex((x) => x.message === r.message && x.weekNumber === r.weekNumber) === i,
  );

// ---------------------------------------------------------------------------
// Settling an edited plan
// ---------------------------------------------------------------------------

interface Ctx {
  plan: TrainingPlan;
  progress: PlanProgress | null;
  opts: PlanEditOptions;
  asOf: string;
  ran: ReturnType<typeof kit.ranEntries>;
  days: ReturnType<typeof kit.daysByDate>;
  /** {@link days} as the screens show them ({@link planAsShown}): for words only. */
  shown: ReturnType<typeof kit.daysByDate>;
}

/** The runs of `date` in words, as the screens name them. */
const nameOf = (c: Ctx, date: string) => {
  const day = c.shown.get(date)?.day;
  return (day && titleOf(day)) || 'the run';
};

/** Limits `edited` breaks that `plan` did not, in weeks that are not over. */
function newlyBroken(c: Ctx, edited: TrainingPlan): BrokenRule[] {
  const ctx = kit.guardCtx(
    {
      asOf: c.asOf,
      runs: c.opts.runs,
      experienceLevel: c.opts.athleteContext?.experienceLevel,
    },
    c.asOf,
  );
  const errors = (p: TrainingPlan) =>
    validatePlan(p, ctx).violations.filter((v) => v.severity === 'error');
  const old = new Set(errors(c.plan).map(findingKey));
  return uniqueRules(
    errors(edited)
      .filter((v) => !old.has(findingKey(v)))
      .filter((v) => {
        const week = edited.weeks.find((w) => w.weekNumber === v.weekNumber);
        return (
          !week ||
          week.days.some((d) => kit.editable(planDayDate(edited, week, d), d, c.asOf, c.ran))
        );
      })
      .map((v) => ({
        rule: v.rule,
        message: limitWords(v.rule),
        ...(v.weekNumber !== undefined ? { weekNumber: v.weekNumber } : {}),
      })),
  );
}

/** Apply `edits`, keep every limit, and describe the result. */
function settle(
  c: Ctx,
  edits: PlanDayEdits,
  summary: string,
  /** `breakFrom`: the first day of a break of 3 days or more. */
  o: { extra?: Partial<TrainingPlan>; notes?: string[]; breakFrom?: string } = {},
): PlanEditResult {
  const applied = { ...kit.applyEdits(c.plan, edits, c.asOf, c.ran), ...o.extra };
  // #1219: longer long runs go back to the normal limits near the race, after a break, or when what was run no longer leads up to them.
  const far = kit.dropLongRunsNearRace(applied, c.progress, c.asOf, c.opts.runs);
  const rest = o.breakFrom
    ? kit.dropExtraLongRuns(far.plan, c.progress, o.breakFrom)
    : c.opts.runs.length > 0
      ? kit.fitExtraLongRuns(far.plan, c.progress, c.asOf, c.opts.runs)
      : { plan: far.plan, reasons: new Map<string, string>() };
  const less = { plan: rest.plan, reasons: new Map([...far.reasons, ...rest.reasons]) };
  const edited = less.plan;
  const { plan, validation } = kit.finalize(
    c.plan,
    edited,
    c.progress,
    c.asOf,
    kit.guardCtx(
      {
        asOf: c.asOf,
        runs: c.opts.runs,
        experienceLevel: c.opts.athleteContext?.experienceLevel,
      },
      c.asOf,
    ),
  );
  // A finding about running already done is no limit this edit could keep.
  const history = new Set(
    validation.violations
      .filter((v) => v.message.endsWith(KEPT_HISTORY))
      .map((v) => `${v.rule}|${v.weekNumber ?? ''}`),
  );
  const broken = newlyBroken(c, edited).filter(
    (b) => !history.has(`${b.rule}|${b.weekNumber ?? ''}`),
  );
  if (!validation.valid) {
    return refused(summary, broken[0]?.message ?? 'It would break a training limit.', null, broken);
  }
  const reasons = new Map([
    ...less.reasons,
    ...[...edits].map(([date, e]) => [date, e.reason] as const),
  ]);
  const changes = kit.diffChanges(
    c.plan,
    plan,
    c.asOf,
    reasons,
    'Eased, so the week keeps its training limits.',
  );
  if (changes.length === 0) return refused(summary, 'Nothing would change.');
  return {
    status: broken.length > 0 ? 'adjusted' : 'ready',
    summary,
    reason: null,
    broken,
    changes,
    weeks: editedWeeks(c.plan, plan),
    notes: o.notes ?? [],
    nearest: null,
    plan: kit.stampRevision(c.plan, plan, c.asOf, summary),
  };
}

/** Why the day on `date` cannot be edited, or null. */
function locked(c: Ctx, date: string): string | null {
  const at = c.days.get(date);
  if (!at) return `${plainDate(date)} is not in your plan.`;
  if (date < c.asOf) return `${plainDate(date)} has passed, and past days stay as they are.`;
  if (!kit.editable(date, at.day, c.asOf, c.ran)) {
    return `You already ran on ${plainDate(date)}, so that day stays as it is.`;
  }
  return null;
}

// ---------------------------------------------------------------------------
// Move and swap
// ---------------------------------------------------------------------------

function exchangeEdits(c: Ctx, a: string, b: string): PlanDayEdits {
  const at = (d: string) => (c.days.get(d) as { day: PlanDay }).day.sessions;
  const dated = (ss: WorkoutSuggestion[], date: string) =>
    ss.map((s) => (s.date === undefined ? s : { ...s, date }));
  return new Map([
    [a, { sessions: dated(at(b), a), reason: `Traded places with ${plainDate(b)}.` }],
    [b, { sessions: dated(at(a), b), reason: `Moved from ${plainDate(a)}.` }],
  ]);
}

/** Why the two days cannot trade places at all, or null. */
function exchangeProblem(c: Ctx, a: string, b: string): string | null {
  const lock = locked(c, a) ?? locked(c, b);
  if (lock) return lock;
  const [da, db] = [c.days.get(a), c.days.get(b)] as [{ day: PlanDay }, { day: PlanDay }];
  if (isRaceDay(da.day) || isRaceDay(db.day)) return 'Race day stays where it is.';
  for (const d of [a, b]) {
    if (holdOn(c.plan.holds, d))
      return `${plainDate(d)} is a day off or an easy day you asked for.`;
  }
  const edited = kit.applyEdits(c.plan, exchangeEdits(c, a, b), c.asOf, c.ran);
  if (!neverAddsLoad(c.plan, edited, c.progress, c.asOf)) {
    return 'One of the weeks would hold more running than planned.';
  }
  return null;
}

/** The closest day of the same week `from` could trade places with cleanly. */
function nearestDay(c: Ctx, from: string, wanted: string): string | null {
  const week = c.days.get(from)?.week;
  if (!week) return null;
  const distance = (d: string) => Math.abs(daysBetween(wanted, d));
  const dates = week.days
    .map((d) => planDayDate(c.plan, week, d))
    .filter((d) => d !== from && d !== wanted)
    .sort((x, y) => distance(x) - distance(y) || x.localeCompare(y));
  for (const d of dates) {
    if (exchangeProblem(c, from, d)) continue;
    if (settle(c, exchangeEdits(c, from, d), '').status === 'ready') return d;
  }
  return null;
}

function exchange(c: Ctx, a: string, b: string, kind: 'move' | 'swap'): PlanEditResult {
  const [da, db] = [c.days.get(a)?.day, c.days.get(b)?.day];
  const name = (date: string) => nameOf(c, date);
  const summary =
    kind === 'swap'
      ? `Swap ${name(a)} on ${plainDate(a)} with ${name(b)} on ${plainDate(b)}`
      : isRestDay(db)
        ? `Move ${name(a)} from ${plainDate(a)} to ${plainDate(b)}`
        : `Move ${name(a)} from ${plainDate(a)} to ${plainDate(b)}, and ${name(b)} to ${plainDate(a)}`;
  if (a === b) return refused(summary, 'That is the same day.');
  if (da && isRestDay(da)) return refused(summary, `There is no run on ${plainDate(a)}.`);
  const near = () => {
    if (locked(c, a) || (da && isRaceDay(da))) return null;
    const d = nearestDay(c, a, b);
    return d ? ({ kind: 'move', from: a, to: d } as const) : null;
  };
  if (kind === 'swap' && db && isRestDay(db)) {
    const moved = exchange(c, a, b, 'move');
    return refused(
      summary,
      `There is no run on ${plainDate(b)}.`,
      moved.status === 'refused' ? moved.nearest : { kind: 'move', from: a, to: b },
    );
  }
  const problem = exchangeProblem(c, a, b);
  if (problem) return refused(summary, problem, near());
  const r = settle(c, exchangeEdits(c, a, b), summary);
  return r.status === 'ready' ? r : { ...r, nearest: near() };
}

// ---------------------------------------------------------------------------
// Shorten and skip
// ---------------------------------------------------------------------------

const stepsSec = (steps: readonly WorkoutStep[]) => sessionTotals(steps).durationSec;

/**
 * `s` in at most `maxSec`, keeping its key part: the cool-down and warm-up
 * shrink first (to {@link SHORTEN_MIN_COOLDOWN_MIN} and
 * {@link SHORTEN_MIN_WARMUP_MIN}), then repeats drop from the last block on.
 * A hard session that still does not fit becomes an easy run. An easy or long
 * run is simply shorter. What is left is described in `units`.
 */
export function shortenSession(
  s: WorkoutSuggestion,
  maxSec: number,
  units: Units = 'metric',
): WorkoutSuggestion {
  const sec = s.targetDurationSec ?? 0;
  if (!kit.isRun(s) || sec <= maxSec) return s;
  const why = `Shortened to ${Math.round(maxSec / 60)} min.`;
  if (!isQualitySession(s)) return kit.scaledSession(s, maxSec / sec, why);
  if (s.steps) {
    const steps = [...s.steps];
    const trim = (kind: 'cooldown' | 'warmup', minSec: number) => {
      for (let i = steps.length - 1; i >= 0; i--) {
        const step = steps[i] as WorkoutStep;
        if ('repeat' in step || step.kind !== kind) continue;
        const over = stepsSec(steps) - maxSec;
        const has = stepAmount(step).durationSec;
        if (over <= 0 || has <= minSec) continue;
        const f = Math.max(minSec, has - over) / has;
        steps[i] = {
          ...step,
          ...(step.distanceM !== undefined
            ? { distanceM: Math.max(1, Math.floor(step.distanceM * f)) }
            : {}),
          ...(step.durationSec !== undefined
            ? { durationSec: Math.max(1, Math.floor(step.durationSec * f)) }
            : {}),
        };
      }
    };
    trim('cooldown', SHORTEN_MIN_COOLDOWN_MIN * 60);
    trim('warmup', SHORTEN_MIN_WARMUP_MIN * 60);
    for (let i = steps.length - 1; i >= 0; i--) {
      let step = steps[i] as WorkoutStep;
      while ('repeat' in step && step.repeat > 1 && stepsSec(steps) > maxSec) {
        step = { ...step, repeat: step.repeat - 1 };
        steps[i] = step;
      }
    }
    if (stepsSec(steps) <= maxSec) {
      const tss = structuredSessionTss(steps, thresholdFromSession(s));
      return {
        ...withSteps(s, steps),
        title: `${s.title} (short version)`,
        description: describeSteps(steps, units),
        rationale: `${why} The key part stays. ${s.rationale}`,
        ...(s.targetTss !== undefined ? { targetTss: Math.min(s.targetTss, tss) } : {}),
      };
    }
  }
  return kit.easyInstead(s, `${why} Too short for the hard part, so run easy.`, maxSec / 60);
}

function shorten(c: Ctx, date: string, minutes: number): PlanEditResult {
  const summary = `Shorten ${plainDate(date)} to ${minutes} min`;
  const lock = locked(c, date);
  if (lock) return refused(summary, lock);
  const day = (c.days.get(date) as { day: PlanDay }).day;
  if (isRaceDay(day)) return refused(summary, 'A race cannot be shortened.');
  if (isRestDay(day)) return refused(summary, `There is no run on ${plainDate(date)}.`);
  if (!(minutes >= DISRUPTION_MIN_SESSION_MIN)) {
    return refused(
      summary,
      `Under ${DISRUPTION_MIN_SESSION_MIN} minutes there is little to gain: skip it and rest.`,
      { kind: 'skip', date },
    );
  }
  let left = minutes * 60;
  const sessions = day.sessions.map((s) => {
    if (!kit.isRun(s)) return s;
    const next =
      left < DISRUPTION_MIN_SESSION_MIN * 60
        ? kit.restInstead(s, 'No time left today.')
        : shortenSession(s, left, planDisplayUnits(c.plan));
    left -= next.targetDurationSec ?? 0;
    return next;
  });
  return settle(c, new Map([[date, { sessions, reason: 'Short on time.' }]]), summary);
}

function skip(c: Ctx, date: string): PlanEditResult {
  const day = c.days.get(date)?.day;
  const summary = `Skip ${nameOf(c, date)} on ${plainDate(date)}`;
  const lock = locked(c, date);
  if (lock) return refused(summary, lock);
  if (isRestDay(day)) return refused(summary, `There is no run on ${plainDate(date)}.`);
  const race = c.plan.tuneUps?.some((t) => toDateKey(t.date) === date);
  if (day && isRaceDay(day)) {
    return refused(
      summary,
      'A race cannot be skipped like a run.',
      race ? { kind: 'remove_tune_up', date } : null,
    );
  }
  const reason = 'Skipped. The missed running is not added elsewhere.';
  return settle(
    c,
    new Map([
      [
        date,
        { sessions: (day as PlanDay).sessions.map((s) => kit.restInstead(s, reason)), reason },
      ],
    ]),
    summary,
  );
}

// ---------------------------------------------------------------------------
// Time off
// ---------------------------------------------------------------------------

/**
 * The holds for `days` planned days off from `from`: rest, then the return.
 * Up to 2 days need none; 3-6 days come back at 80% for a week, the first two
 * days easy; longer breaks follow DRF4 Table 9.2, easy running only.
 */
export function timeOffHolds(from: string, to: string): PlanHold[] {
  const days = daysBetween(from, to) + 1;
  const holds: PlanHold[] = [{ from, to, kind: 'rest', cause: 'time_off' }];
  if (days <= GAP_CARRY_ON_MAX_DAYS) return holds;
  if (days <= GAP_RESUME_MAX_DAYS) {
    holds.push(
      {
        from: addDays(to, 1),
        to: addDays(to, GAP_RESUME_EASY_DAYS),
        kind: 'easy',
        share: GAP_RESUME_FRACTION,
        cause: 'time_off',
      },
      {
        from: addDays(to, GAP_RESUME_EASY_DAYS + 1),
        to: addDays(to, TIME_OFF_LIGHT_DAYS),
        kind: 'light',
        share: GAP_RESUME_FRACTION,
        cause: 'time_off',
      },
    );
    return holds;
  }
  for (const p of returnToRunPlan(days, 0).phases) {
    holds.push({
      from: addDays(to, p.startDay),
      to: addDays(to, p.startDay + p.days - 1),
      kind: 'easy',
      share: p.loadFraction,
      cause: 'time_off',
    });
  }
  return holds;
}

/** Holds still running on `asOf`, plus `add`, in date order. */
export function joinHolds(
  old: readonly PlanHold[] | undefined,
  add: readonly PlanHold[],
  asOf: string,
): PlanHold[] {
  return [...(old ?? []).filter((h) => h.to >= asOf), ...add].sort(
    (a, b) => a.from.localeCompare(b.from) || a.to.localeCompare(b.to),
  );
}

/**
 * Write `holds` into the plan: the day edits, the plan's new holds, and any
 * tune-up race inside them taken out (`races`).
 */
export function writeHolds(
  plan: TrainingPlan,
  holds: readonly PlanHold[],
  asOf: string,
  ran: ReturnType<typeof kit.ranEntries>,
): { edits: PlanDayEdits; extra: Partial<TrainingPlan>; races: TuneUpRace[] } {
  const edits = holdEdits(plan, holds, plan.holds ?? [], asOf, ran);
  const days = kit.daysByDate(plan);
  const races = (plan.tuneUps ?? []).filter((t) => {
    const at = days.get(toDateKey(t.date));
    return (
      at !== undefined &&
      holdOn(holds, toDateKey(t.date)) !== null &&
      kit.editable(toDateKey(t.date), at.day, asOf, ran)
    );
  });
  for (const t of races) {
    const date = toDateKey(t.date);
    const day = (days.get(date) as { day: PlanDay }).day;
    edits.set(date, {
      reason: 'The race is off.',
      sessions: [
        makeSession('rest', 0, thresholdFromSession(day.sessions[0] as WorkoutSuggestion), {
          date,
        }),
      ],
    });
  }
  return {
    edits,
    extra: {
      holds: joinHolds(plan.holds, holds, asOf),
      ...(races.length > 0
        ? { tuneUps: (plan.tuneUps ?? []).filter((t) => !races.includes(t)) }
        : {}),
    },
    races,
  };
}

/** The race day corrections are counted from: the one before any correction, as `goalDateOf`. */
const builtFor = (plan: TrainingPlan) =>
  goalDateOf(plan) && plan.raceBuiltFor ? toDateKey(plan.raceBuiltFor) : goalDateOf(plan);

/**
 * A corrected plan whose race moves to `day` stays corrected, and a day past
 * the one it counts from is counted from next. Any other plan is rebuilt for
 * `day`, so there is nothing to keep.
 */
const laterBase = (plan: TrainingPlan, day: string): Partial<TrainingPlan> =>
  plan.raceBuiltFor
    ? { raceBuiltFor: day > toDateKey(plan.raceBuiltFor) ? day : plan.raceBuiltFor }
    : {};

/** The goal race's date, when the plan has one. */
const goalDateOf = (plan: TrainingPlan) =>
  plan.kind !== 'build' && plan.goal.date ? toDateKey(plan.goal.date) : null;

function timeOff(c: Ctx, from: string, to: string): PlanEditResult {
  const days = daysBetween(from, to) + 1;
  const summary =
    from === to
      ? `Take ${plainDate(from)} off`
      : `Take ${plainDate(from)} to ${plainDate(to)} off (${days} days)`;
  if (days < 1) return refused(summary, 'The last day is before the first.');
  if (from < c.asOf) {
    return refused(
      summary,
      'Past days stay as they are.',
      to >= c.asOf ? { kind: 'time_off', from: c.asOf, to } : null,
    );
  }
  const race = goalDateOf(c.plan);
  if (race && race >= from && race <= to) {
    return refused(
      summary,
      `Your race is on ${plainDate(race)}. Move the race first, or be back before it.`,
      from < race ? { kind: 'time_off', from, to: addDays(race, -1) } : null,
    );
  }
  if (days > TIME_OFF_MAX_DAYS) {
    return refused(
      summary,
      `A break of more than ${TIME_OFF_MAX_DAYS} days needs a new plan when you are back.`,
      { kind: 'time_off', from, to: addDays(from, TIME_OFF_MAX_DAYS - 1) },
    );
  }
  const holds = timeOffHolds(from, to);
  const w = writeHolds(c.plan, holds, c.asOf, c.ran);
  const notes = w.races.map(
    (t) => `The ${formatDistanceWords(t.distanceM)} race on ${plainDate(t.date)} comes out.`,
  );
  if (holds.length > 1) {
    const back = holds[holds.length - 1] as PlanHold;
    notes.push(`You ease back in until ${plainDate(back.to)}. Missed running is not made up.`);
  }
  if (days > GAP_RESUME_MAX_DAYS) {
    notes.push('When you are back, update your plan so your paces match your fitness.');
  }
  return settle(c, w.edits, summary, {
    extra: w.extra,
    notes,
    ...(holds.length > 1 ? { breakFrom: from } : {}),
  });
}

// ---------------------------------------------------------------------------
// Days and goal: rebuild the future
// ---------------------------------------------------------------------------

/**
 * Re-plan `next` (the plan with its new goal) and describe it against the plan
 * being edited. No held day gets more running than `before` has on it.
 */
function rebuild(
  c: Ctx,
  next: TrainingPlan,
  summary: string,
  notes: string[] = [],
  before: TrainingPlan = c.plan,
): PlanEditResult {
  let plan: TrainingPlan;
  let longer: ExtraLongRuns | undefined;
  let trimmed: string[];
  let untrimmed: TrainingPlan | undefined;
  try {
    const r = replan(next, c.progress, { ...c.opts, reason: summary, before });
    plan = r.plan;
    longer = r.extraLongRuns;
    trimmed = trimmedDays(r);
    untrimmed = r.untrimmed;
  } catch (e) {
    if (!(e instanceof ReplanError)) throw e;
    const broken = uniqueRules(
      e.violations.map((v) => ({ rule: v.rule, message: limitWords(v.rule) })),
    );
    return refused(
      summary,
      e.code === 'plan-finished'
        ? 'Your plan is over, so there is nothing left to change.'
        : e.code === 'guardrail-failed'
          ? (broken[0]?.message ?? 'It would break a training limit.')
          : 'There is no safe plan for that with the time left.',
      null,
      broken,
    );
  }
  const why = new Map(trimmed.map((date) => [date, TRIMMED_DAY] as const));
  const changes = kit.diffChanges(c.plan, plan, c.asOf, why, 'Rebuilt for your change.');
  const lost = (next.tuneUps ?? []).filter(
    (t) => !(plan.tuneUps ?? []).some((x) => x.date === t.date),
  );
  return {
    status: 'ready',
    summary,
    reason: null,
    broken: [],
    changes,
    weeks: editedWeeks(c.plan, plan),
    notes: [
      ...notes,
      ...(untrimmed ? [TRIMMED_NOTE] : []),
      ...(longer?.reason ? [`No longer long runs: ${longer.reason}`] : []),
      ...lost.map(
        (t) =>
          `The ${formatDistanceWords(t.distanceM)} race on ${plainDate(t.date)} no longer fits and comes out.`,
      ),
    ],
    nearest: null,
    plan,
    ...(untrimmed ? { untrimmed } : {}),
  };
}

/** Why a day has less running than the rebuild gave it, which may still be more than was planned (#1323). */
const TRIMMED_DAY = 'Held close to what you have been running.';

type DaysRequest = Extract<PlanEditRequest, { kind: 'days' }>;
type GoalRequest = Extract<PlanEditRequest, { kind: 'goal' }>;

const DAY_NAMES = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
const dayNames = (days: readonly number[]) => days.map((d) => DAY_NAMES[d - 1] ?? '').join(', ');

function changeDays(c: Ctx, r: DaysRequest): PlanEditResult {
  const old = PlanPreferencesSchema.parse(c.plan.goal.preferences ?? {});
  const parts: string[] = [];
  if (r.runDaysPerWeek !== undefined) parts.push(`run ${r.runDaysPerWeek} days a week`);
  if (r.longRunDay !== undefined) parts.push(`long run on ${dayNames([r.longRunDay])}`);
  if (r.qualityDays) parts.push(`hard sessions on ${dayNames(r.qualityDays) || 'any day'}`);
  if (r.unavailableDays) parts.push(`no running on ${dayNames(r.unavailableDays) || 'no day'}`);
  const summary = `Change your days: ${parts.join('; ') || 'nothing'}`;
  const wanted = {
    ...old,
    ...(r.runDaysPerWeek !== undefined ? { runDaysPerWeek: r.runDaysPerWeek } : {}),
    ...(r.longRunDay !== undefined ? { longRunDay: r.longRunDay } : {}),
    ...(r.qualityDays ? { qualityDays: r.qualityDays } : {}),
    ...(r.unavailableDays ? { unavailableDays: r.unavailableDays } : {}),
  };
  const parsed = PlanPreferencesSchema.safeParse(wanted);
  if (!parsed.success) {
    const run = Math.min(7, Math.max(3, Math.round(wanted.runDaysPerWeek)));
    return refused(
      summary,
      'A plan has 3 to 7 running days a week.',
      run !== wanted.runDaysPerWeek ? { ...r, runDaysPerWeek: run } : null,
    );
  }
  const prefs: PlanPreferences = parsed.data;
  if (JSON.stringify(prefs) === JSON.stringify(old))
    return refused(summary, 'Nothing would change.');
  const free = 7 - new Set(prefs.unavailableDays ?? []).size;
  if (free < prefs.runDaysPerWeek) {
    return refused(
      summary,
      `That leaves ${free} days to run, fewer than the ${prefs.runDaysPerWeek} a week you asked for.`,
      free >= 3 ? { ...r, runDaysPerWeek: free } : null,
    );
  }
  if (prefs.unavailableDays?.includes(prefs.longRunDay)) {
    return refused(summary, 'The long run is on a day you cannot run.');
  }
  const attempt = (p: PlanPreferences) =>
    rebuild(c, { ...c.plan, goal: { ...c.plan.goal, preferences: p } }, summary);
  const result = attempt(prefs);
  if (result.status !== 'refused') return result;
  const step = Math.sign(old.runDaysPerWeek - prefs.runDaysPerWeek);
  for (let n = prefs.runDaysPerWeek + step; step !== 0 && n !== old.runDaysPerWeek; n += step) {
    if (attempt({ ...prefs, runDaysPerWeek: n }).status !== 'refused') {
      return { ...result, nearest: { ...r, runDaysPerWeek: n } };
    }
  }
  return result;
}

/**
 * `plan` regrouped so its last week ends on `raceDate`. Every day that exists
 * keeps its date and sessions byte for byte; when the new race is not a whole
 * number of weeks away the days fall into weeks that start on another weekday
 * (so `day` and the week totals follow). Weeks past the old plan are empty
 * until the re-plan fills them, and the old race day is no longer a race.
 * `everyDay` keeps every day of the plan, the first ones of a plan that has not
 * begun too, and each week keeps its phase: the last ones stay the taper.
 * The race itself is on the new day, for a week the re-plan leaves as it is.
 */
function regroup(
  plan: TrainingPlan,
  goal: RaceGoal,
  raceDate: string,
  asOf: string,
  everyDay = false,
): TrainingPlan {
  const oldStart = toDateKey(plan.startDate);
  const oldEnd = addDays(oldStart, plan.weeks.length * 7 - 1);
  const shift = ((daysBetween(oldEnd, raceDate) % 7) + 7) % 7;
  const start =
    shift === 0 ? oldStart : addDays(oldStart, asOf <= oldStart && !everyDay ? shift : shift - 7);
  const count = Math.floor((daysBetween(start, raceDate) + 1) / 7);
  const days = kit.daysByDate(plan);
  const oldRace = goalDateOf(plan);
  const threshold = plan.weeks
    .flatMap((w) => w.days.flatMap((d) => d.sessions))
    .filter(kit.isRun)
    .map(thresholdFromSession)[0];
  const rest = (date: string) => makeSession('rest', 0, threshold ?? 3, { date });
  const old =
    oldRace === null ? undefined : days.get(oldRace)?.day.sessions.find((s) => s.type === 'race');
  const race = old && raceFor(old, plan.goal, goal, raceDate);
  const lastKnown = [...plan.weeks].sort((a, b) => a.weekNumber - b.weekNumber).at(-1) as PlanWeek;
  const weeks: PlanWeek[] = [];
  for (let w = 0; w < count; w++) {
    const dates = Array.from({ length: 7 }, (_, i) => addDays(start, w * 7 + i));
    const from =
      (everyDay
        ? plan.weeks.find((x) => x.weekNumber === w + 1)
        : dates.map((d) => days.get(d)?.week).find((x) => x !== undefined)) ?? lastKnown;
    const asIs = (d: string) =>
      days.has(d) && (d !== oldRace || d < asOf) && (d !== raceDate || race === undefined);
    if (shift === 0 && dates.every(asIs)) {
      weeks.push(from);
      continue;
    }
    // The mark for a longer long run (#1219) goes with its run, into whichever week that is now.
    const { extraLongRun: _mark, ...fields } = from;
    const marked = dates.some((d) => {
      const at = days.get(d);
      return at?.week.extraLongRun && at.day.sessions.some((s) => s.type === 'long');
    });
    weeks.push(
      danielsWeekTotals({
        ...fields,
        ...(marked ? { extraLongRun: true } : {}),
        weekNumber: w + 1,
        days: dates.map((date, i) => {
          if (race && date === raceDate) return { day: i + 1, date, sessions: [race] };
          const day = days.get(date)?.day;
          return day && (date < asOf || date !== oldRace)
            ? { ...day, day: i + 1 }
            : { day: i + 1, date, sessions: [rest(date)] };
        }),
      }),
    );
  }
  return { ...plan, goal, startDate: start, endDate: raceDate, weeks };
}

/**
 * The goal race a few days earlier, with too little time left for a rebuild:
 * the plan stays as it is and the race goes in on `goal.date`. The days before
 * it are easy, the races in `lost` come out and the days after it are gone. No
 * day gets more running than it had, and no week, counted back from the race,
 * more than it had before. No race goes onto a held day.
 */
function correctRaceDate(
  c: Ctx,
  goal: RaceGoal & { date: string },
  lost: readonly TuneUpRace[],
  summary: string,
  notes: string[],
): PlanEditResult {
  const { date } = goal;
  const held = [...(c.opts.held ?? []), ...(c.plan.holds ?? []).filter((h) => h.kind !== 'light')];
  if (held.some((h) => date >= h.from && date <= h.to)) {
    return refused(summary, `${plainDate(date)} is a rest day or an easy day for now.`);
  }
  const old = c.days
    .get(goalDateOf(c.plan) as string)
    ?.day.sessions.find((s) => s.type === 'race') as WorkoutSuggestion | undefined;
  const race = old && raceFor(old, c.plan.goal, goal, date);
  if (!race) return refused(summary, 'There is no safe plan for that with the time left.');
  const moved = regroup(c.plan, goal, date, c.asOf, true);
  const edits: PlanDayEdits = new Map();
  const from = addDays(date, -easyDaysBeforeRace({ important: true }));
  for (const [d, { day }] of kit.daysByDate(moved)) {
    if (d < from || d >= date) continue;
    const reason = 'Easy before your race.';
    edits.set(d, {
      reason,
      sessions: day.sessions.map((s) =>
        s.type === 'long'
          ? kit.easyInstead(s, reason, Number.POSITIVE_INFINITY, TUNE_UP_LONG_SHARE)
          : isQualitySession(s)
            ? kit.easyInstead(s, reason)
            : s,
      ),
    });
  }
  for (const t of lost) {
    const d = toDateKey(t.date);
    edits.set(d, {
      reason: 'The race is off.',
      sessions: [makeSession('rest', 0, thresholdFromSession(old), { date: d })],
    });
  }
  edits.set(date, { reason: 'Your race.', sessions: [race] });
  const { goal: g, startDate, endDate, weeks } = kit.applyEdits(moved, edits, c.asOf, c.ran);
  const tuneUps = c.plan.tuneUps?.filter((t) => !lost.includes(t));
  const result = settle(c, edits, summary, {
    extra: {
      goal: g,
      startDate,
      endDate,
      weeks,
      ...(tuneUps ? { tuneUps } : {}),
      raceBuiltFor: builtFor(c.plan) as string,
    },
    notes: [...notes, 'The race is close, so the plan only gets easier.'],
  });
  if (!result.plan) return result;
  // The weeks now end on another weekday: compare each with what the plan had on the same days.
  const raceOnly: PlanDayEdits = new Map([[date, { sessions: [race], reason: '' }]]);
  const sameDays = kit.applyEdits(moved, raceOnly, c.asOf, c.ran);
  return { ...result, weeks: editedWeeks(sameDays, result.plan) };
}

/** The race of a goal with another name: only the words change. */
function renamed(s: WorkoutSuggestion, from?: string, to?: string): WorkoutSuggestion {
  const words = (name?: string) => `Race day: ${name ?? 'goal race'}.`;
  return s.type === 'race' && s.description?.startsWith(words(from))
    ? { ...s, description: words(to) + s.description.slice(words(from).length) }
    : s;
}

/** `old`, the race of the goal `was`, as the race of `goal` on `date`; undefined when it says too little. */
function raceFor(
  old: WorkoutSuggestion,
  was: RaceGoal,
  goal: RaceGoal,
  date: string,
): WorkoutSuggestion | undefined {
  const distanceM = resolveRaceDistanceM(goal);
  const sameDistance = distanceM === resolveRaceDistanceM(was);
  if (sameDistance && (goal.goalTimeSec === was.goalTimeSec || old.vdot === undefined)) {
    return { ...renamed(old, was.name, goal.name), date };
  }
  if (old.vdot === undefined) return undefined;
  return goalRaceSession({
    distanceM,
    goalTimeSec: goal.goalTimeSec,
    vdot: old.vdot,
    date,
    name: goal.name,
    marathon: sameDistance ? old.label === 'M' : goal.distance === 'marathon',
  });
}

/** `plan` with its race as the race of `goal`, on the same day: a week the re-plan leaves as it is has it too. */
function withGoal(plan: TrainingPlan, goal: RaceGoal): TrainingPlan {
  const date = goalDateOf(plan);
  return {
    ...plan,
    goal,
    weeks: plan.weeks.map((week) => {
      const at = week.days.find((d) => planDayDate(plan, week, d) === date);
      const old = at?.sessions.find((s) => s.type === 'race');
      const race = old && raceFor(old, plan.goal, goal, date as string);
      if (!race) return week;
      const days = week.days.map((d) => (d === at ? { ...d, sessions: [race] } : d));
      return danielsWeekTotals({ ...week, days });
    }),
  };
}

/** Another name for the race: the training stays as it is. */
function renameGoal(c: Ctx, goal: RaceGoal, summary: string): PlanEditResult {
  const race = goalDateOf(c.plan);
  const plan: TrainingPlan = {
    ...c.plan,
    goal,
    weeks: c.plan.weeks.map((week) => ({
      ...week,
      days: week.days.map((d) =>
        race !== null && planDayDate(c.plan, week, d) === race
          ? { ...d, sessions: d.sessions.map((s) => renamed(s, c.plan.goal.name, goal.name)) }
          : d,
      ),
    })),
  };
  return {
    status: 'ready',
    summary,
    reason: null,
    broken: [],
    changes: [],
    weeks: [],
    notes: ['Only the name changes, your training stays the same.'],
    nearest: null,
    plan: kit.stampRevision(c.plan, plan, c.asOf, summary),
  };
}

function changeGoal(c: Ctx, r: GoalRequest): PlanEditResult {
  const old = c.plan.goal;
  const oldDate = goalDateOf(c.plan);
  const distance = r.distance ?? old.distance;
  const newDistance =
    distance !== old.distance ||
    (r.customDistanceM !== undefined && r.customDistanceM !== old.customDistanceM);
  const { goalTimeSec: oldTime, customDistanceM: oldCustom, name: oldName, ...rest } = old;
  const time = r.goalTimeSec ?? (r.clearGoalTime === true || newDistance ? undefined : oldTime);
  const custom = distance === 'custom' ? (r.customDistanceM ?? oldCustom) : undefined;
  if (distance === 'custom' && custom === undefined) {
    return refused('Change your goal', 'Say how long the race is.');
  }
  const name = r.name ?? (newDistance ? undefined : oldName);
  const date = r.date !== undefined ? toDateKey(r.date) : oldDate;
  const goal: RaceGoal = {
    ...rest,
    distance,
    ...(custom !== undefined ? { customDistanceM: custom } : {}),
    ...(name !== undefined ? { name } : {}),
    ...(date !== null ? { date } : {}),
    ...(time !== undefined ? { goalTimeSec: time } : {}),
  };
  const parts: string[] = [];
  if (newDistance) parts.push(formatDistanceWords(resolveRaceDistanceM(goal)));
  if (r.date !== undefined && date !== oldDate) parts.push(`race on ${plainDate(date as string)}`);
  if (time !== oldTime) parts.push(time === undefined ? 'no goal time' : `goal ${clock(time)}`);
  const onlyName = parts.length === 0 && name !== undefined && name !== oldName;
  if (name !== undefined && name !== oldName) parts.push(`named ${name}`);
  const summary = `Change your goal: ${parts.join(', ') || 'nothing'}`;
  if (c.plan.kind === 'build') {
    return refused(summary, 'This plan has no race. Make a new plan for a race.');
  }
  if (parts.length === 0) return refused(summary, 'Nothing would change.');
  if (oldDate !== null && oldDate < c.asOf) {
    return refused(summary, 'Your plan is over, so there is nothing left to change.');
  }
  if (onlyName) return renameGoal(c, goal, summary);
  if (date === null || date <= c.asOf) {
    return refused(summary, 'The race needs a date after today.');
  }
  const gone = (t: TuneUpRace) =>
    toDateKey(t.date) >= c.asOf && daysBetween(toDateKey(t.date), date) < tuneUpGap(t.distanceM);
  const { tuneUps, ...bare } = c.plan;
  const lost = (tuneUps ?? []).filter(gone);
  const base: TrainingPlan = tuneUps
    ? { ...bare, tuneUps: tuneUps.filter((t) => !gone(t)) }
    : c.plan;
  const notes = lost.map(
    (t) =>
      `The ${formatDistanceWords(t.distanceM)} race on ${plainDate(t.date)} is too close to the new race and comes out.`,
  );
  const minDays = newRaceMinDays(resolveRaceDistanceM(goal));
  // The same race a few days earlier, with no time left for a new taper: only its date was wrong.
  // Counted from the date the plan was built for, so corrections do not add up to more.
  const built = builtFor(c.plan);
  const isCorrection = (day: string) =>
    oldDate !== null &&
    built !== null &&
    !newDistance &&
    day < oldDate &&
    daysBetween(day, built) <= RACE_CORRECTION_MAX_DAYS &&
    daysBetween(c.asOf, day) < minDays;
  const attempt = (day: string) =>
    isCorrection(day)
      ? correctRaceDate(c, { ...goal, date: day }, lost, summary, notes)
      : rebuild(
          c,
          day === oldDate
            ? withGoal(base, goal)
            : {
                ...regroup(base, { ...goal, date: day }, day, c.asOf),
                ...laterBase(c.plan, day),
              },
          summary,
          notes,
        );
  const tooClose =
    oldDate !== null &&
    date < oldDate &&
    daysBetween(c.asOf, date) < minDays &&
    !isCorrection(date);
  const result = tooClose
    ? refused(
        summary,
        `That is too close: leave at least ${minDays} days from today, so there is time to ease off before the race.`,
      )
    : attempt(date);
  if (result.status !== 'refused') return result;
  const earlier = oldDate !== null && date < oldDate;
  const dates: string[] = [];
  if (built !== null && earlier && isCorrection(addDays(built, -RACE_CORRECTION_MAX_DAYS))) {
    // The corrections that are allowed, the closest to the date asked for first.
    for (let n = 1; n <= RACE_CORRECTION_MAX_DAYS; n++) dates.push(addDays(built, -n));
    const off = (d: string) => Math.abs(daysBetween(date, d));
    dates.sort((x, y) => off(x) - off(y) || x.localeCompare(y));
  } else {
    // The first date that is far enough away, then the same weekday later on.
    const first = tooClose ? addDays(c.asOf, minDays) : addDays(date, 7);
    for (let k = 0; k < GOAL_DATE_SEARCH_WEEKS; k++) dates.push(addDays(first, k * 7));
  }
  // A race brought forward is never offered a date after the one it has.
  const onlyDate = !newDistance && time === oldTime && name === oldName;
  const nearest = dates.find(
    (d) =>
      d > c.asOf &&
      d !== date &&
      !(earlier && (d > oldDate || (d === oldDate && onlyDate))) &&
      attempt(d).status !== 'refused',
  );
  return nearest ? { ...result, nearest: { ...r, date: nearest } } : result;
}

/** "1:45:00" or "42:30". */
function clock(sec: number): string {
  const t = Math.round(sec);
  const h = Math.floor(t / 3600);
  const m = Math.floor((t % 3600) / 60);
  const two = (n: number) => String(n).padStart(2, '0');
  return h > 0 ? `${h}:${two(m)}:${two(t % 60)}` : `${m}:${two(t % 60)}`;
}

// ---------------------------------------------------------------------------
// Tune-up races
// ---------------------------------------------------------------------------

/** The fewest days between a tune-up race and the goal race. */
export function tuneUpGap(distanceM: number): number {
  return Math.max(
    TUNE_UP_MIN_DAYS_BEFORE_GOAL,
    easyDaysAfterRace(distanceM) + easyDaysBeforeRace({ important: true }),
  );
}

/** Why a race cannot go there, with a distance or date that would solve it. */
function tuneUpProblem(
  c: Ctx,
  race: TuneUpRace,
): { reason: string; distanceM?: number; date?: string } | null {
  const { date, distanceM } = race;
  if (date <= c.asOf) return { reason: 'A race needs a date after today.' };
  const lock = locked(c, date);
  if (lock) return { reason: lock };
  if (!(distanceM >= TUNE_UP_MIN_DISTANCE_M)) {
    return { reason: 'That is too short for a race.', distanceM: TUNE_UP_FREE_DISTANCE_M };
  }
  const goalDate = goalDateOf(c.plan);
  if (goalDate) {
    const goalM = resolveRaceDistanceM(c.plan.goal);
    if (distanceM > goalM) {
      return { reason: 'A tune-up race is no longer than your goal race.', distanceM: goalM };
    }
    const toGoal = daysBetween(date, goalDate);
    const gap = tuneUpGap(distanceM);
    if (toGoal < gap) {
      return {
        reason: `That is too close to your race on ${plainDate(goalDate)}: leave at least ${gap} days.`,
        date: addDays(goalDate, -gap),
      };
    }
    if (
      toGoal <= TUNE_UP_FINAL_DAYS &&
      (c.plan.tuneUps ?? []).some(
        (t) => daysBetween(toDateKey(t.date), goalDate) <= TUNE_UP_FINAL_DAYS,
      )
    ) {
      return { reason: 'One race in the last three weeks before your goal race is enough.' };
    }
  }
  for (const t of c.plan.tuneUps ?? []) {
    const other = toDateKey(t.date);
    const [first, firstM, second] =
      other <= date ? [other, t.distanceM, date] : [date, distanceM, other];
    const gap = easyDaysAfterRace(firstM) + easyDaysBeforeRace() + 1;
    if (daysBetween(first, second) < gap) {
      return {
        reason: `That is too close to your race on ${plainDate(other)}: leave at least ${gap} days.`,
        ...(other <= date ? { date: addDays(other, gap) } : {}),
      };
    }
  }
  if (holdOn(c.plan.holds, date)) {
    return { reason: `${plainDate(date)} is a day off or an easy day you asked for.` };
  }
  // The race is one run: within +10% of the longest of the last 30 days.
  const since = addDays(date, -30);
  let longest = 0;
  for (const run of c.opts.runs) {
    const d = toDateKey(run.date);
    if (d >= since && d < c.asOf && run.sportType.includes('run')) {
      longest = Math.max(longest, run.distanceM);
    }
  }
  for (const [d, { day }] of c.days) {
    if (d < since || d >= date || d < c.asOf) continue;
    for (const s of day.sessions)
      if (kit.isRun(s)) longest = Math.max(longest, s.targetDistanceM ?? 0);
  }
  const limit = Math.max(TUNE_UP_FREE_DISTANCE_M, longest * TUNE_UP_SPIKE);
  if (distanceM > limit) {
    return {
      reason: 'That race is much longer than anything you will have run in the 30 days before it.',
      distanceM: Math.floor(limit / 1000) * 1000,
    };
  }
  return null;
}

function addTuneUp(c: Ctx, r: { date: string; distanceM: number; name?: string }): PlanEditResult {
  const race: TuneUpRace = {
    date: toDateKey(r.date),
    distanceM: r.distanceM,
    ...(r.name ? { name: r.name } : {}),
  };
  const attempt = (t: TuneUpRace): PlanEditResult & { fix?: Partial<TuneUpRace> } => {
    const summary = `Add a ${formatDistanceWords(t.distanceM)} race on ${plainDate(t.date)}`;
    const p = tuneUpProblem(c, t);
    if (p) {
      const { reason, ...fix } = p;
      return { ...refused(summary, reason), fix };
    }
    const edits = tuneUpEdits(c.plan, t, c.asOf, c.ran);
    if (!edits) return refused(summary, 'That race alone is more running than the week holds.');
    const tuneUps = [...(c.plan.tuneUps ?? []), t].sort((a, b) => a.date.localeCompare(b.date));
    return settle(c, edits, summary, {
      extra: { tuneUps },
      notes: ['Your training paces follow the result.'],
    });
  };
  const { fix, ...result } = attempt(race);
  if (result.status !== 'refused' || !fix || Object.keys(fix).length === 0) return result;
  // One or two fixes in a row (a date, then a distance) still make one suggestion.
  let next: TuneUpRace = { ...race, ...fix };
  for (let i = 0; i < 3; i++) {
    const { fix: more, ...tried } = attempt(next);
    if (tried.status !== 'refused') {
      return { ...result, nearest: { kind: 'add_tune_up', ...next } };
    }
    if (!more || Object.keys(more).length === 0) break;
    next = { ...next, ...more };
  }
  return result;
}

function removeTuneUp(c: Ctx, date: string): PlanEditResult {
  const race = c.plan.tuneUps?.find((t) => toDateKey(t.date) === date);
  if (!race) return refused(`Remove the race on ${plainDate(date)}`, 'There is no race that day.');
  const summary = `Remove the ${formatDistanceWords(race.distanceM)} race on ${plainDate(date)}`;
  const lock = locked(c, date);
  if (lock) return refused(summary, lock);
  const day = (c.days.get(date) as { day: PlanDay }).day;
  const rest = makeSession('rest', 0, thresholdFromSession(day.sessions[0] as WorkoutSuggestion), {
    date,
  });
  const without = kit.applyEdits(
    c.plan,
    new Map([[date, { sessions: [rest], reason: 'The race is off.' }]]),
    c.asOf,
    c.ran,
  );
  return rebuild(
    c,
    { ...without, tuneUps: (c.plan.tuneUps ?? []).filter((t) => t !== race) },
    summary,
    [],
    // A race taken off a held day leaves rest there, not another run.
    without,
  );
}

/**
 * The race on `from` run on `to` instead, as one change: `from` and the days
 * around it get their training back (a rebuild, as {@link removeTuneUp}), then
 * the race goes in on `to` under every rule of {@link addTuneUp}. No race goes
 * onto a held day, and held days get no more running than they had.
 */
function moveTuneUp(c: Ctx, from: string, to: string): PlanEditResult {
  const race = c.plan.tuneUps?.find((t) => toDateKey(t.date) === from);
  if (!race) return refused(`Move the race on ${plainDate(from)}`, 'There is no race that day.');
  const words = `Move the ${formatDistanceWords(race.distanceM)} race from ${plainDate(from)}`;
  const summary = `${words} to ${plainDate(to)}`;
  if (from === to) return refused(summary, 'That is the same day.');
  const lock = locked(c, from);
  if (lock) return refused(summary, lock);
  const off = removeTuneUp(c, from);
  if (!off.plan) return refused(summary, off.reason ?? 'It would break a training limit.');
  const without: Ctx = {
    ...c,
    plan: off.plan,
    days: kit.daysByDate(off.plan),
    shown: kit.daysByDate(planAsShown(off.plan, c.progress)),
  };

  const attempt = (date: string): { result: PlanEditResult; fix?: string } => {
    const title = `${words} to ${plainDate(date)}`;
    if ((c.opts.held ?? []).some((h) => date >= h.from && date <= h.to)) {
      return { result: refused(title, `${plainDate(date)} is a rest day or an easy day for now.`) };
    }
    const moved = { ...race, date };
    const p = tuneUpProblem(without, moved);
    if (p) return { result: refused(title, p.reason), ...(p.date ? { fix: p.date } : {}) };
    const edits = tuneUpEdits(without.plan, moved, c.asOf, c.ran);
    if (!edits) {
      return { result: refused(title, 'That race alone is more running than the week holds.') };
    }
    const tuneUps = [...(without.plan.tuneUps ?? []), moved].sort((a, b) =>
      a.date.localeCompare(b.date),
    );
    const put = settle(without, edits, title, { extra: { tuneUps } });
    if (!put.plan) return { result: put };
    // One revision on from the plan being edited, and described against it.
    const plan: TrainingPlan = {
      ...put.plan,
      revision: (c.plan.revision ?? 1) + 1,
      replannedFrom: (off.plan as TrainingPlan).replannedFrom,
    };
    // The race and the days around it are no cut of the first days (#1323).
    const untrimmed = untrimmedFor(plan, {
      plan: off.plan as TrainingPlan,
      untrimmed: off.untrimmed,
    });
    const cut = trimmedDays({ plan, ...(untrimmed ? { untrimmed } : {}) });
    const reasons = new Map([
      ...cut.map((d) => [d, TRIMMED_DAY] as const),
      ...[...edits].map(([d, e]) => [d, e.reason] as const),
    ]);
    return {
      result: {
        ...put,
        changes: kit.diffChanges(c.plan, plan, c.asOf, reasons, 'Rebuilt for your change.'),
        weeks: editedWeeks(c.plan, plan),
        notes: [
          ...off.notes.filter((n) => n !== TRIMMED_NOTE || untrimmed),
          'Your training paces follow the result.',
        ],
        plan,
        ...(untrimmed ? { untrimmed } : {}),
      },
    };
  };
  const first = attempt(to);
  const { plan: moved, untrimmed } = first.result;
  // With the race on its new day the cut first days can leave a taper that does not step down (#1323).
  if (moved && untrimmed && weakensTaper(untrimmed, moved)) {
    return moveTuneUp({ ...c, opts: { ...c.opts, uncut: true } }, from, to);
  }
  if (first.result.status !== 'refused' || !first.fix || first.fix === from) return first.result;
  return attempt(first.fix).result.status === 'refused'
    ? first.result
    : { ...first.result, nearest: { kind: 'move_tune_up', from, to: first.fix } };
}

// ---------------------------------------------------------------------------

/** Preview one edit of `plan` as of `opts.asOf`. Nothing is stored. */
export function editPlan(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  request: PlanEditRequest,
  opts: PlanEditOptions,
): PlanEditResult {
  const asOf = toDateKey(opts.asOf);
  const c: Ctx = {
    plan,
    progress,
    opts,
    asOf,
    ran: kit.ranEntries(plan, progress),
    days: kit.daysByDate(plan),
    shown: kit.daysByDate(planAsShown(plan, progress)),
  };
  switch (request.kind) {
    case 'move':
      return exchange(c, toDateKey(request.from), toDateKey(request.to), 'move');
    case 'swap':
      return exchange(c, toDateKey(request.first), toDateKey(request.second), 'swap');
    case 'shorten':
      return shorten(c, toDateKey(request.date), request.minutes);
    case 'skip':
      return skip(c, toDateKey(request.date));
    case 'time_off':
      return timeOff(c, toDateKey(request.from), toDateKey(request.to));
    case 'days':
      return changeDays(c, request);
    case 'goal':
      return changeGoal(c, request);
    case 'add_tune_up':
      return addTuneUp(c, request);
    case 'remove_tune_up':
      return removeTuneUp(c, toDateKey(request.date));
    case 'move_tune_up':
      return moveTuneUp(c, toDateKey(request.from), toDateKey(request.to));
  }
}
