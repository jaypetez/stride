/**
 * Re-plan the rest of a season from the athlete's current state without
 * rewriting the past (PLAN-031). Every adaptation (a new VDOT, missed days,
 * illness) goes through this one primitive.
 *
 * - **Past is immutable.** Every day before `asOf`, and every later day with a
 *   completed or partial session (plan progress, PLAN-030), is kept byte for
 *   byte, so its progress entries (keyed by date and index) stay valid.
 *   Everything else from the current week on is regenerated.
 * - **Start state from reality:** the resolved current VDOT (PLAN-003), the
 *   actual weekly km of the last 4 weeks and every real run of the last 30
 *   days (the PLAN-013 spike baseline), read by {@link danielsPlanInputs}.
 * - **Season continuity:** the remaining weeks keep the race date and are
 *   rebuilt by {@link buildDanielsPlan} over the weeks left, so
 *   `allocateDanielsPhases` and the taper run again. Missed load is never
 *   moved into later weeks: the builder starts from what was actually run.
 * - **Guardrails:** the joined plan passes {@link validatePlan} against the
 *   real runs, the rebuilt season passes {@link validateDanielsPlan} (its
 *   taper included), and the remaining weeks pass the single-run spike rule
 *   (and, with a CTL seed, the GOAL §7 ramp) against the real history: past
 *   days count as what was run, not as what was planned. Repairs only ever
 *   touch regenerated days.
 * - **A gentle join:** the first rebuilt days are eased to the ones already
 *   run (`easeJoin`): no second long run days later, and never more in 7
 *   days than `joinLoad` allows. Where that leaves no valid plan, an older
 *   plan keeps its weekdays (`savedWeekdays`); else the re-plan is refused.
 *
 * Pure and deterministic: nothing reads the clock and nothing is random.
 */
import {
  type GuardrailViolation,
  type PlanDay,
  type PlanHold,
  PlanPreferences,
  type PlanProgress,
  type PlanProgressEntry,
  type PlanValidation,
  type PlanWeek,
  type RaceGoal,
  type TrainingPlan,
  type WorkoutSuggestion,
} from '@stride/schemas';
import { addDays, daysBetween, isoWeekday, toDateKey } from '../science/dates';
import type { VdotResolution } from '../science/vdot-resolver';
import { planTrainingVdot } from './checkpoints';
import {
  DANIELS_BUILDER_RAMP,
  danielsWeekTotals,
  type ExtraLongRunsDone,
  validateDanielsPlan,
} from './daniels-plan';
import {
  acceptedFindings,
  type DayLimit,
  DISRUPTION_RECOVERY_WEEK_CUT,
  type HeldDays,
  heldAfterGap,
  isQualitySession,
  planEditKit as kit,
  OWN_DAY,
  plannedWeekLoads,
} from './disruptions';
import {
  EXTRA_LONG_RUN_MISSED_SHARE,
  EXTRA_LONG_RUN_NEXT_WEEK_FRACTION,
  EXTRA_LONG_RUN_WAIT_DAYS,
  EXTRA_LONG_RUNS_PAUSED,
  type ExtraLongRuns,
  waitAfterDaysOff,
} from './extra-long-runs';
import { type PlanGuardrailContext, repairPlan, validatePlan } from './guardrail';
import {
  CAP_RULES,
  E_RUN_MIN_SEC,
  easeWeeksAfterLongRuns,
  isExtraLongRunWeek,
  LOAD_RULES,
  longRunLimits,
  type RecentRun,
  recoveryWeekOver,
  repairDanielsLoad,
  sessionWorkVolume,
} from './guardrail-daniels';
import { TAPER_GUARDRAIL_MIN_MEAN_CUT, validateDanielsTaper } from './guardrail-taper';
import { MATCH_WINDOW_DAYS, sessionKey } from './matching';
import {
  buildAthletePlan,
  type DanielsPlanInputs,
  danielsPlanInputs,
  PLAN_MIN_START_WEEKLY_KM,
  type PlanHistoryRun,
} from './plan-inputs';
import { keepOnReplan } from './plan-keep';
import {
  BUILD_MIN_WEEKS,
  makeSession,
  resolveRaceDistanceM,
  thresholdFromSession,
} from './planner';
import type { DanielsAllocationOptions } from './season';
import { MARATHON_LONG_BLOCK_MIN_WEEKS, taperLengthDays, taperSummaryOf } from './taper';

/**
 * The fewest days from today to a race brought forward to a new date: the
 * shortest taper for its distance (Bosquet 2007 and the defaults of
 * `TAPER_LENGTH_DAYS`), so there is still time to ease off before it.
 */
export function newRaceMinDays(distanceM: number): number {
  return taperLengthDays(distanceM, MARATHON_LONG_BLOCK_MIN_WEEKS - 1);
}

/**
 * The race day the training was built for, once it is re-planned as of `asOf`.
 * With less time than a taper needs, a re-plan cannot build for the race date
 * it has, so the earlier one stays; with enough time there is nothing to keep.
 */
function stillBuiltFor(plan: TrainingPlan, asOf: string): string | undefined {
  const { raceBuiltFor, goal } = plan;
  if (!raceBuiltFor || plan.kind === 'build') return undefined;
  return raceIsClose(goal, asOf) ? raceBuiltFor : undefined;
}

/** True when the race of `goal` is too close to `asOf` for a new taper. */
function raceIsClose(goal: RaceGoal, asOf: string): boolean {
  return (
    goal.date !== undefined &&
    daysBetween(asOf, toDateKey(goal.date)) < newRaceMinDays(resolveRaceDistanceM(goal))
  );
}

/**
 * With no time left for a new taper a re-plan only ever eases the training: no
 * day until the race gets more than `before`, the plan the athlete has, had on
 * it, and no day after the race day it had anything hard. `next` is the plan
 * with its new goal. A plan whose race was brought forward is eased already, so
 * a day that would get longer is run easy, as it is after a break or for a
 * runner who is held; any other plan keeps that day as it was. Null when the
 * race is far enough away.
 */
function onlyEases(
  before: TrainingPlan,
  next: TrainingPlan,
  { held = [], gap }: ReplanOptions,
  asOf: string,
): { before: TrainingPlan; held: readonly HeldDays[]; most: DayLimit } | null {
  if (before.kind === 'build' || !before.goal.date || !next.goal.date) return null;
  if (!raceIsClose(next.goal, asOf)) return null;
  const race = toDateKey(before.goal.date);
  const date = toDateKey(next.goal.date);
  const light: PlanHold = { from: asOf, to: addDays(race, -1), kind: 'light', cause: 'time_off' };
  return {
    before: { ...before, holds: [...(before.holds ?? []), light] },
    held: date > race ? [...held, { from: race, to: addDays(date, -1), stop: false }] : held,
    most: stillBuiltFor(before, asOf)
      ? 'length'
      : isReturn(gap) || held.length > 0
        ? 'work'
        : 'planned',
  };
}

/** Engineering default: bound the validate-and-repair passes over the joined plan. */
export const REPLAN_REPAIR_PASSES = 8;
/** The longest `replanReason` kept (the schema cap). */
export const REPLAN_REASON_MAX = 500;

/** Session statuses that make a day history: the athlete ran it (PLAN-030). */
const RAN: ReadonlySet<PlanProgressEntry['status']> = new Set(['completed', 'partial']);

/** Why a re-plan was refused. */
export type ReplanErrorCode = 'plan-finished' | 'misaligned' | 'build-failed' | 'guardrail-failed';

/** A re-plan that cannot be made; `violations` is set for `guardrail-failed`. */
export class ReplanError extends Error {
  constructor(
    readonly code: ReplanErrorCode,
    message: string,
    readonly violations: GuardrailViolation[] = [],
  ) {
    super(message);
    this.name = 'ReplanError';
  }
}

export interface ReplanOptions {
  /** The reference instant (ISO or YYYY-MM-DD): days before its date are history. */
  asOf: string;
  /** Free-text reason, stored as `replanReason`. */
  reason?: string;
  /** The athlete's profile (the VDOT fallbacks of {@link danielsPlanInputs}). */
  profile: Parameters<typeof danielsPlanInputs>[0]['profile'];
  /** Every real run the athlete has (activities as {@link PlanHistoryRun}s). */
  runs: readonly PlanHistoryRun[];
  /** The resolved current VDOT (`resolveCurrentVdot`, PLAN-003). */
  currentVdot?: Pick<VdotResolution, 'vdot' | 'source'> | null;
  /** The training-estimate VDOT, for the resolver fallback. */
  trainingVdot?: number | null;
  /**
   * The athlete side of the guardrail context. `seedCtl`/`seedAtl` must be the
   * fitness on the day before the current week starts (see
   * {@link replanWeekStart}); with them the remaining weeks get the GOAL §7
   * CTL ramp cap over the real history.
   */
  athleteContext?: Pick<PlanGuardrailContext, 'seedCtl' | 'seedAtl' | 'experienceLevel'>;
  /**
   * PLAN-033: a break the athlete is returning from (`detectGap` in
   * `disruptions.ts`). `vdotFactor` (DRF4 Table 9.1) multiplies `currentVdot`
   * before the rest is rebuilt; pass 1 when the resolver already applied it.
   */
  gap?: ReplanGap;
  /**
   * Days a check-in holds: the rebuild gives none of them more than `plan` had,
   * and nothing hard. The holds saved in `plan` always count, without being
   * passed here.
   */
  held?: readonly HeldDays[];
  /**
   * The plan as the athlete has it, when `plan` was regrouped for another race
   * date: only its days say how much a held day had. Default: `plan`.
   */
  before?: TrainingPlan;
  /** #1219: the last day an illness, an injury or pain stopped or eased, when the plan does not hold it (YYYY-MM-DD). */
  easedUntil?: string;
  /** Take a lighter rebuild and cut no days (#1323): for a change after which the cut one would break the taper. */
  uncut?: true;
}

/** A training break a re-plan starts from (PLAN-033). */
export interface ReplanGap {
  /** Whole days without training. */
  days: number;
  /** DRF4 ch. 9, Table 9.1 multiplier on the current VDOT (`detrainingFactor`), 0-1. */
  vdotFactor: number;
  /**
   * The break is over and this is the re-plan of a VDOT raise weeks later: only the join limit counts it.
   * The runner is well, so their days close to the race stay as for anyone else.
   */
  raise?: true;
}

/** True when the re-plan is the return from a break, not a raise that comes after one. */
const isReturn = (gap: ReplanGap | undefined): boolean => gap !== undefined && !gap.raise;

/** The current VDOT after a break's Table 9.1 factor (PLAN-033); unchanged without one. */
function gapVdot(
  v: Pick<VdotResolution, 'vdot' | 'source'> | null,
  gap: ReplanGap | undefined,
): Pick<VdotResolution, 'vdot' | 'source'> | null {
  if (!v || v.vdot === null || !gap || !(gap.vdotFactor > 0) || gap.vdotFactor >= 1) return v;
  return { ...v, vdot: Number((v.vdot * gap.vdotFactor).toFixed(1)) };
}

export interface ReplanResult {
  /** The joined plan: kept history plus the regenerated remainder. */
  plan: TrainingPlan;
  /** The progress for the joined plan: entries of kept days unchanged, regenerated keys dropped. */
  progress: PlanProgress | null;
  /**
   * Always valid: the joined plan's `validatePlan` findings plus the rebuilt
   * season's taper findings (`validateDanielsTaper`). A finding only about kept
   * history is reported as a warning, since no re-plan can change it.
   */
  validation: PlanValidation;
  /** The builder inputs the remainder was built from. */
  inputs: DanielsPlanInputs;
  /** The first day that may have been regenerated (YYYY-MM-DD). */
  replannedFrom: string;
  /**
   * 1-based number of the first week the builder rebuilt: the current week,
   * or the next one when the current week's remaining days were kept as
   * planned (and only re-checked against the real history).
   */
  fromWeek: number;
  /** Dates of the days kept verbatim from the current week on. */
  keptDays: string[];
  /** Dates of the regenerated days. */
  regeneratedDays: string[];
  /** What the repair passes changed on regenerated days. */
  repairs: GuardrailViolation[];
  /**
   * True when the rest could not be rebuilt and the saved plan is far too much
   * for what the athlete has been running: its days are eased, at their old paces.
   */
  savedPlanEased?: boolean;
  /**
   * #1323: the plan as it would be without the cut of its first days, which held far more running than was run lately.
   * Absent when nothing was cut for that. {@link trimmedDays} says which days it made lighter.
   */
  untrimmed?: TrainingPlan;
  /**
   * #1219: whether the rebuilt weeks have the longer long runs the runner asked
   * for, and why not. Absent without that wish, and when the race is so close
   * that the last of them is over.
   */
  extraLongRuns?: ExtraLongRuns;
}

/** A plan day's date: its own, else the plan start plus its offset. */
export function planDayDate(plan: TrainingPlan, week: PlanWeek, day: PlanDay): string {
  return toDateKey(day.date ?? addDays(plan.startDate, (week.weekNumber - 1) * 7 + day.day - 1));
}

/** 0-based index of the week holding `date` (negative before the plan, >= weeks after it). */
function weekIndexOf(plan: TrainingPlan, date: string): number {
  return Math.floor(daysBetween(toDateKey(plan.startDate), date) / 7);
}

/** The first day of the week a re-plan as of `asOf` regenerates from. */
export function replanWeekStart(plan: TrainingPlan, asOf: string): string {
  const idx = Math.max(0, weekIndexOf(plan, toDateKey(asOf)));
  return addDays(toDateKey(plan.startDate), idx * 7);
}

/** Session keys with a completed or partial status (the athlete ran them). */
function ranKeys(
  plan: TrainingPlan,
  progress: PlanProgress | null,
): Map<string, PlanProgressEntry> {
  const out = new Map<string, PlanProgressEntry>();
  if (!progress || progress.planId !== plan.id) return out;
  for (const e of progress.entries) if (RAN.has(e.status)) out.set(e.key, e);
  return out;
}

/** True when a day is history: before `asOf`, or holding a session the athlete ran. */
function isKeptDay(date: string, day: PlanDay, asOf: string, ran: Map<string, unknown>): boolean {
  return date < asOf || day.sessions.some((_, i) => ran.has(sessionKey(date, i)));
}

/**
 * Where a re-plan may start in DRF4 ch. 10's phases, from the weeks already
 * behind the athlete: once phase II has been reached phase I is not repeated,
 * and once phase III has been reached the season goes on from III. The
 * conservative reading: these only permit skipping, as `danielsEntryOptions` does.
 */
export function replanEntryOptions(pastWeeks: readonly PlanWeek[]): DanielsAllocationOptions {
  const phases = new Set(pastWeeks.map((w) => w.danielsPhase).filter(Boolean));
  if (phases.has('III') || phases.has('IV')) return { startAtIII: true };
  if (phases.has('II')) return { skipPhaseI: true };
  return {};
}

/**
 * A day as the athlete actually ran it, for the real-history checks: a run
 * session shrinks to the matched activity's distance (never grows), a session
 * that was not run becomes rest. Only used for validation, never stored.
 */
function realizedDay(
  date: string,
  day: PlanDay,
  ran: Map<string, PlanProgressEntry>,
  threshold: number,
): PlanDay {
  const sessions: WorkoutSuggestion[] = [];
  day.sessions.forEach((s, i) => {
    if (s.type === 'rest') {
      sessions.push(s);
      return;
    }
    const e = ran.get(sessionKey(date, i));
    if (!e) return;
    const planned = s.targetDistanceM ?? 0;
    const actual = e.actualDistanceM;
    if (actual === undefined || planned <= 0 || actual >= planned) {
      sessions.push(s);
      return;
    }
    const f = actual / planned;
    sessions.push({
      ...s,
      targetDistanceM: Math.round(actual),
      ...(s.targetDurationSec !== undefined
        ? { targetDurationSec: Math.round(s.targetDurationSec * f) }
        : {}),
      ...(s.targetTss !== undefined ? { targetTss: Math.round(s.targetTss * f) } : {}),
      steps: undefined,
    });
  });
  if (sessions.length === 0) sessions.push(makeSession('rest', 0, threshold, { date }));
  return { ...day, sessions };
}

/** Only the violations the real-history checks own: single-run spikes and the CTL ramp. */
function realHistoryErrors(v: PlanValidation, seeded: boolean): GuardrailViolation[] {
  return v.violations.filter(
    (x) =>
      x.severity === 'error' &&
      (x.rule === LOAD_RULES.singleRunSpike || (seeded && x.rule === 'ramp')),
  );
}

/** One way of re-planning: rebuild from week index `from`, keeping history. */
interface Attempt {
  /** The try it came from. */
  how: Try;
  plan: TrainingPlan;
  validation: PlanValidation;
  errors: GuardrailViolation[];
  keptDays: string[];
  regenerated: Set<string>;
  repairs: GuardrailViolation[];
  inputs: DanielsPlanInputs;
  /** Eases the first days of a plan to the ones already run. */
  join: (p: TrainingPlan) => TrainingPlan;
  /** The jump left in the first days of a plan. */
  jump: (p: TrainingPlan) => GuardrailViolation[];
  /** What a plan asks too much of after the days as really run: a single-run spike, or the ramp. */
  overHistory: (p: TrainingPlan) => GuardrailViolation[];
  /** True when `join` made the rebuilt plan lighter. */
  eased: boolean;
  /** 1-based number of the first rebuilt week. */
  fromWeek: number;
  /** Errors left on kept days of the current week (reported as warnings). */
  historyFindings: number;
  /** True when the repairs took all the running before the race out of the rebuilt days. */
  emptied: boolean;
  /** See {@link ReplanResult.extraLongRuns}. */
  extraLongRuns?: ExtraLongRuns;
  /** See {@link ReplanResult.untrimmed}. */
  untrimmed?: TrainingPlan;
}

/**
 * Re-plan `plan` as of `opts.asOf`: keep the history, rebuild the remaining
 * weeks with the Daniels builder from the athlete's real state, and validate
 * the result. Throws {@link ReplanError} when the plan is over, does not end
 * on its race date, or cannot be made to validate.
 *
 * Two attempts, in order: rebuild from the current week (its remaining days
 * come from the rebuilt week 1), else rebuild from the next week and keep the
 * current week's remaining days as planned, re-checked (and repaired) against
 * the real history like a regenerated day. The second is taken when the
 * mixed week cannot pass the guardrails, e.g. a kept quality session sized
 * for the old week's volume is over its cap in a lighter rebuilt week.
 */
export function replan(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  opts: ReplanOptions,
): ReplanResult {
  const asOf = toDateKey(opts.asOf);
  // #1219: the longer long runs that cannot stay go first, also from the days that stay.
  const { plan: normal } = extraLongRunsPaused(plan, opts, asOf)
    ? kit.dropExtraLongRuns(plan, progress, asOf)
    : kit.dropLongRunsNearRace(plan, progress, asOf);
  if (normal !== plan) {
    const { before } = opts;
    return replan(normal, progress, {
      ...opts,
      ...(before === undefined ? {} : { before: before === plan ? normal : before }),
    });
  }
  const weeks = [...plan.weeks].sort((a, b) => a.weekNumber - b.weekNumber);
  const c = Math.max(0, weekIndexOf(plan, asOf));
  if (c >= weeks.length) {
    throw new ReplanError('plan-finished', 'The plan is over: there are no weeks left to re-plan.');
  }
  const keepsDays = () => {
    const vdot = opts.currentVdot?.vdot;
    return (
      (opts.before ?? plan) === plan &&
      !opts.gap &&
      !opts.held?.length &&
      (vdot === undefined || vdot === planTrainingVdot(plan, asOf)) &&
      stillBuiltFor(plan, asOf) !== undefined
    );
  };
  const keeps = keepsDays();
  // A plan never loses its race, whatever else would fit.
  const raceDay = plan.kind !== 'build' && plan.goal.date ? toDateKey(plan.goal.date) : null;
  const hasRace = (p: TrainingPlan) =>
    raceDay === null ||
    raceDay < asOf ||
    p.weeks.some((w) =>
      w.days.some(
        (d) => planDayDate(p, w, d) === raceDay && d.sessions.some((s) => s.type === 'race'),
      ),
    );
  // Prefer a clean result, then a valid one, then one the repairs left without a run; the first attempt wins ties.
  const rank = (a: Attempt) =>
    !hasRace(a.plan) ? 4 : a.errors.length > 0 ? 3 : a.emptied ? 2 : a.historyFindings > 0 ? 1 : 0;
  // With nothing to rebuild for, the days of a corrected plan stay, re-checked: a
  // finding about a day already done is no reason to rebuild them.
  const attempts: Attempt[] = [];
  const saved = keeps ? undefined : savedWeekdays(opts.before ?? plan, plan, asOf);
  const both = (goal: RaceGoal, taper: boolean) =>
    [c, c + 1].map((from) => ({ from, goal, taper }));
  const tries: Omit<Try, 'fit'>[] = [
    ...(keeps
      ? [{ from: weeks.length, goal: plan.goal, taper: false, unchanged: true as const }]
      : []),
    ...both(plan.goal, false),
    ...(keeps ? [] : both(plan.goal, true)),
    ...(saved ? both(saved, true) : []),
  ];
  const now = stateOf(plan, progress, opts, asOf, c);
  const failed: ReplanError[] = [];
  const make = (fit: boolean) => {
    for (const [i, next] of tries.entries()) {
      if (attempts.some((a) => rank(a) <= (keeps || fit || i > 1 ? 1 : 0))) break;
      // A smaller taper only follows days that were eased.
      if (next.taper && next.goal !== saved && !attempts.some((a) => a.eased)) continue;
      try {
        attempts.push(attemptReplan(plan, weeks, progress, opts, now, { ...next, fit }));
      } catch (e) {
        if (!(e instanceof ReplanError)) throw e;
        failed.push(e);
      }
    }
  };
  make(false);
  // Nothing changed and the saved days are within the limit: they are no worse than they were.
  const kept = keeps ? attempts[0] : undefined;
  const staysAsSaved = kept !== undefined && !kept.eased;
  if (!staysAsSaved) make(true);
  const best = attempts.length ? attempts.reduce((a, b) => (rank(b) < rank(a) ? b : a)) : undefined;
  /** `a` as it would be saved, with the time off, held days and races of the plan; undefined when that is refused. */
  const finished = (a: Attempt): TrainingPlan | undefined => {
    try {
      return checked(plan, progress, opts, asOf, a, hasRace).plan;
    } catch (e) {
      if (!(e instanceof ReplanError)) throw e;
      return undefined;
    }
  };
  /** `a`, whose finished plan is `full`, with its first days cut. */
  const cutWith = (
    a: Attempt,
    full: TrainingPlan,
    keepLong: boolean,
    hold: ReadonlySet<string> = new Set(),
  ): Attempt | undefined => {
    try {
      const how: Try = { ...a.how, trim: { full: sessionsByDate(full), hold, keepLong } };
      const less = attemptReplan(plan, weeks, progress, opts, now, how);
      const cut = rank(less) > 0 ? undefined : finished(less);
      if (!cut) return undefined;
      // A repair that shortened a day may not be needed after the cut: that day then keeps to the length it had.
      const more = daysWithMore(full, cut, asOf).filter((d) => !hold.has(d));
      if (more.length > 0) return cutWith(a, full, keepLong, new Set([...hold, ...more]));
      const fits = heaviestShare(cut, asOf, now.load) <= REPLAN_HEAVY_OVER + REPLAN_TRIM_TOLERANCE;
      if (!fits || daysWithMore(full, cut, asOf).length > 0 || weakensTaper(full, cut))
        return undefined;
      // Only a rounding of the days: nothing to tell.
      const told = trimmedDays({ plan: cut, untrimmed: full }).length > 0;
      return told ? { ...less, untrimmed: full } : less;
    } catch (e) {
      if (!(e instanceof ReplanError)) throw e;
      return undefined;
    }
  };
  /** With the long run as the longest of its week, or without that when a limit has no room for it. */
  const trimmed = (a: Attempt, full: TrainingPlan) =>
    cutWith(a, full, true) ?? cutWith(a, full, false);
  /** The try with the lightest first days that can be saved, or `a`, when none is lighter than its `share`. */
  const lighter = (a: Attempt, share: number): Attempt => {
    let least = { a, share };
    for (const x of attempts) {
      const done = x === a || rank(x) > 1 ? undefined : finished(x);
      const its = done ? heaviestShare(done, asOf, now.load) : Number.POSITIVE_INFINITY;
      if (its < least.share - REPLAN_LIGHTER_BY) least = { a: x, share: its };
    }
    return least.a;
  };
  /**
   * A clean try can be much heavier than what was run lately (#1323): its first days are cut, or a lighter try is taken.
   * Judged as it would be saved: time off makes it lighter, and a run can go back on a day.
   */
  const notHeavy = (a: Attempt): Attempt => {
    const full = rank(a) === 0 ? finished(a) : undefined;
    const share = full ? heaviestShare(full, asOf, now.load) : 0;
    if (!full || share <= REPLAN_HEAVY_OVER + REPLAN_TRIM_TOLERANCE) return a;
    return (opts.uncut ? undefined : trimmed(a, full)) ?? lighter(a, share);
  };
  const chosen = best && notHeavy(best);
  /** The plan with its own days, when only its race moved. Null when they do not pass either. */
  const ownDays = (emptied = chosen?.emptied === true): ReplanResult | null => {
    if (!onlyMoved(plan, opts, asOf, emptied)) return null;
    // The runs stay on their dates and none is added, so a share of a week that ends on another day is a warning too.
    try {
      const own: Try = { from: weeks.length, goal: plan.goal, taper: false, fit: false };
      const days = attemptReplan(plan, weeks, progress, opts, now, own);
      const safe =
        days.errors.length > 0 || days.emptied
          ? asSaved(days, days.join({ ...plan, weeks }).weeks)
          : days;
      return checked(plan, progress, opts, asOf, safe, hasRace);
    } catch (e) {
      if (!(e instanceof ReplanError)) throw e;
      return null;
    }
  };
  try {
    if (!chosen) throw failed[0];
    if (chosen.emptied && kept && staysAsSaved) {
      return checked(plan, progress, opts, asOf, asSaved(kept, weeks), hasRace);
    }
    const own = chosen.emptied ? ownDays() : null;
    if (own) return own;
    const done = checked(plan, progress, opts, asOf, chosen, hasRace);
    // The limits of the days can take the runs of a rebuild that had some.
    const resting = longestRest(done.plan, asOf);
    const well = !opts.held?.length && !inPain(plan, asOf);
    if (!well || resting < REPLAN_LONG_REST_DAYS) return done;
    if (longestRest(opts.before ?? plan, asOf) >= REPLAN_LONG_REST_DAYS) return done;
    const instead = ownDays(true);
    return instead && longestRest(instead.plan, asOf) < resting ? instead : done;
  } catch (e) {
    if (!(e instanceof ReplanError)) throw e;
    const own = ownDays();
    if (own) return own;
    const eased =
      hasRace(plan) && !staysAsSaved ? easeSaved(plan, progress, opts, now, chosen?.plan) : null;
    if (eased) return { ...eased, plan: restGoneRuns(eased.plan, progress, asOf) };
    if (!kept) throw e;
    // The plan as saved: its findings are warnings.
    return checked(plan, progress, opts, asOf, asSaved(kept, weeks), hasRace);
  }
}

/** Whether the runner is coming back from a break, an illness or pain, so no long run goes past the normal limits (#1219). */
function extraLongRunsPaused(
  plan: TrainingPlan,
  opts: Pick<ReplanOptions, 'gap' | 'held'>,
  asOf: string,
): boolean {
  const coming = plan.holds?.some((h) => h.to >= asOf && (h.cause === 'pain' || h.kind !== 'rest'));
  return isReturn(opts.gap) || (opts.held?.length ?? 0) > 0 || coming === true;
}

/**
 * The last day without a longer long run (#1219): {@link EXTRA_LONG_RUN_WAIT_DAYS}
 * days after the last day that a break, an illness, an injury or pain stopped or
 * eased. Undefined when there was none lately. A new plan waits as long after
 * what `plan`, the one it replaces, knows of.
 */
export function extraLongRunsNotUntil(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  opts: RestoreOptions,
  asOf: string,
): string | undefined {
  // The return from a long break is long, so the whole plan counts.
  const breaks = kit
    .breaksOf(plan, progress, opts.runs, asOf, '')
    .map((g) => heldAfterGap(g)?.to ?? g.lastDay ?? '');
  const holds = (plan.holds ?? [])
    .filter((h) => h.cause === 'pain' || h.kind !== 'rest')
    .map((h) => h.to);
  const held = (opts.held ?? []).map((h) => h.to);
  const last = [...breaks, ...holds, ...held, opts.easedUntil ?? ''].sort().at(-1);
  const until = last ? addDays(last, EXTRA_LONG_RUN_WAIT_DAYS) : '';
  const history = { runs: kit.realRuns(opts.runs, asOf), to: addDays(asOf, -1) };
  const daysOff = waitAfterDaysOff(history) ?? '';
  return [until, daysOff, toDateKey(plan.longRunsNotUntil ?? '')].sort().at(-1) || undefined;
}

/**
 * The day of {@link extraLongRunsNotUntil} to keep in the plan while it is still
 * ahead: for a plan that asks for them, and one that was refused them while it
 * waited, for the plan after it.
 */
const waitOf = (plan: TrainingPlan, until: string | undefined, asOf: string) =>
  until !== undefined &&
  until >= asOf &&
  (plan.goal.preferences?.extraLongRuns || plan.longRunsNotUntil)
    ? { longRunsNotUntil: until }
    : {};

/** What {@link restoreLongRuns} needs to know of the runner. */
export type RestoreOptions = Pick<ReplanOptions, 'asOf' | 'runs' | 'held' | 'easedUntil'>;

/**
 * An undo puts `restored` back in place of `replaced`. That never brings a
 * longer long run (#1219) back too soon or too long: none stays up to
 * {@link EXTRA_LONG_RUN_WAIT_DAYS} days after a break, an illness, an injury or
 * pain that either plan, the history or `opts` knows of, and the others keep
 * their limits. Only shortens; `restored` itself for a plan without the option.
 * `reasons` says why some do not come back.
 */
export function restoreLongRuns(
  restored: TrainingPlan,
  replaced: TrainingPlan,
  progress: PlanProgress | null,
  opts: RestoreOptions,
): { plan: TrainingPlan; reasons: string[] } {
  if (!restored.weeks.some((w) => w.extraLongRun) && !restored.goal.preferences?.extraLongRuns) {
    return { plan: restored, reasons: [] };
  }
  const asOf = toDateKey(opts.asOf);
  // Time off the undo takes back was planned, not run: a break shows in the runs.
  const pain = replaced.holds?.filter((h) => h.cause !== 'time_off');
  const until = [restored, { ...replaced, holds: pain }]
    .map((p) => extraLongRunsNotUntil(p, progress, opts, asOf) ?? '')
    .sort()
    .at(-1);
  const waits: TrainingPlan = { ...restored, ...waitOf(restored, until || undefined, asOf) };
  const less = extraLongRunsPaused(restored, opts, asOf)
    ? { ...kit.dropExtraLongRuns(waits, progress, asOf), why: EXTRA_LONG_RUNS_PAUSED }
    : kit.fitExtraLongRuns(waits, progress, asOf, opts.runs);
  if (less.plan === waits) return { plan: waits, reasons: [] };
  const ctx = kit.guardCtx({ asOf, runs: opts.runs }, asOf);
  const { plan } = kit.finalize(restored, less.plan, progress, asOf, ctx);
  return { plan, reasons: less.reasons.size > 0 ? [less.why] : [] };
}

/**
 * A new plan with the `held` days of a check-in no harder and no longer than `before`,
 * the plan it replaces, had them, and without a longer long run that comes too soon
 * after them (#1279). The twin of `PlanBuilder.kt#easedOn`. `plan` itself when nothing
 * changes; the caller must not use a plan whose `validation` fails.
 */
export function newPlanOnHeldDays(
  plan: TrainingPlan,
  before: TrainingPlan | null,
  opts: RestoreOptions,
  ctx: PlanGuardrailContext,
): { plan: TrainingPlan; validation: PlanValidation | null; reasons: string[] } {
  const asOf = toDateKey(opts.asOf);
  // Its time off belongs to the old plan; the pain days saved in it stay as easy.
  const old = before && { ...before, holds: before.holds?.filter((h) => h.cause === 'pain') };
  const rested = opts.held?.length
    ? (kit.easeHeldDays(plan, old, opts.held, null, asOf, ctx)?.plan ?? plan)
    : plan;
  const back = restoreLongRuns(rested, old ?? rested, null, opts);
  if (back.plan === plan || JSON.stringify(back.plan) === JSON.stringify(plan)) {
    return { plan, validation: null, reasons: [] };
  }
  return { plan: back.plan, validation: validatePlan(back.plan, ctx), reasons: back.reasons };
}

/**
 * The longer long run (#1219) of `week` against the real runs: its planned day, what
 * the normal limits would have given, the most the week after it may hold, and the
 * run that did it. That is any run of its day, else the longest of its week, or of
 * the day before or after it, when that is long enough to be it: runners move
 * their long run by a day. While its day is still ahead only the day before
 * counts: a long quality run earlier in the week is not it. Undefined for a week
 * without one.
 */
function markedLongRun(
  plan: TrainingPlan,
  week: PlanWeek,
  realRuns: readonly RecentRun[],
  asOf: string,
): { date: string; normalM: number; nextWeekMaxKm: number; ran?: RecentRun } | undefined {
  if (!isExtraLongRunWeek(plan, week)) return undefined;
  const long = week.days.find((d) => d.sessions.some((s) => s.type === 'long'));
  if (!long) return undefined;
  const planned = kit.runMetres(week.days);
  const { maxM } = longRunLimits(planned);
  const date = planDayDate(plan, week, long);
  const ownWeek = new Set(week.days.map((d) => planDayDate(plan, week, d)));
  const enoughM = Math.min(maxM, kit.runMetres([long]) * EXTRA_LONG_RUN_MISSED_SHARE);
  const longest = (runs: RecentRun[]) =>
    runs.reduce<RecentRun | undefined>(
      (a, r) => (a && a.distanceM >= r.distanceM ? a : r),
      undefined,
    );
  const near = longest(
    realRuns.filter(
      (r) =>
        r.distanceM >= enoughM &&
        ((date < asOf && ownWeek.has(r.date)) ||
          Math.abs(daysBetween(date, r.date)) <= MATCH_WINDOW_DAYS),
    ),
  );
  const onDay = longest(realRuns.filter((r) => r.date === date));
  const ran = onDay && (!near || onDay.distanceM >= enoughM) ? onDay : near;
  return {
    date,
    normalM: Math.round(maxM),
    nextWeekMaxKm: Number(((planned / 1000) * EXTRA_LONG_RUN_NEXT_WEEK_FRACTION).toFixed(1)),
    ...(ran ? { ran } : {}),
  };
}

/** The runs of {@link markedLongRun} that went over the normal limits, as those would have had them. */
const asNormalRun = (long: { normalM: number; ran?: RecentRun } | undefined): RecentRun[] =>
  long?.ran && long.ran.distanceM > long.normalM
    ? [{ date: long.ran.date, distanceM: long.normalM }]
    : [];

/**
 * The longer long runs (#1219) of `plan` for the new plan that replaces it: those
 * the runner has done, and those still ahead, which count when they come before
 * the new plan starts. The easier week after the last of them stays, and no
 * other one comes beside it. Undefined when the plan has none.
 */
export function extraLongRunsReplaced(
  plan: TrainingPlan,
  runs: readonly PlanHistoryRun[],
  asOf: string,
): ExtraLongRunsDone | undefined {
  const real = kit.realRuns(runs, asOf);
  const longs = plan.weeks.flatMap((w) => markedLongRun(plan, w, real, asOf) ?? []);
  const replaced = longs
    .filter((l) => l.ran || l.date >= asOf)
    .map((l) => ({
      date: l.ran?.date ?? l.date,
      done: l.ran !== undefined,
      nextWeekMaxKm: l.nextWeekMaxKm,
    }))
    .sort((a, b) => a.date.localeCompare(b.date));
  return replaced.length > 0 ? { normalM: longs.flatMap(asNormalRun), replaced } : undefined;
}

/**
 * The longer long runs (#1219) of `weeks` the runner has done, for the builder
 * that rebuilds the weeks from index `from`: their size within the normal
 * limits, and the easier week after the last of them. That week also follows one
 * that was no big share of its week, or that is still ahead in a week that stays.
 */
function extraLongRunsDone(
  plan: TrainingPlan,
  weeks: readonly PlanWeek[],
  from: number,
  realRuns: readonly RecentRun[],
  asOf: string,
): ExtraLongRunsDone | undefined {
  const normalM: RecentRun[] = [];
  let easierWeek: ExtraLongRunsDone['easierWeek'];
  for (const [i, week] of weeks.entries()) {
    const long = markedLongRun(plan, week, realRuns, asOf);
    if (!long) continue;
    normalM.push(...asNormalRun(long));
    const stays = i < from && long.date >= asOf;
    if (i + 1 >= from && (long.ran || stays)) {
      easierWeek = { index: i + 1 - from, maxKm: long.nextWeekMaxKm };
    }
  }
  if (normalM.length === 0 && !easierWeek) return undefined;
  return { normalM, ...(easierWeek ? { easierWeek } : {}) };
}

/** Engineering default: a healthy athlete whose race moves gets fewer days in a row without a run than this, when their own days allow it. */
const REPLAN_LONG_REST_DAYS = 7;

/** The most days in a row without a run from `asOf` until the race (or the end) of `plan`. */
function longestRest(plan: TrainingPlan, asOf: string): number {
  const end = toDateKey(plan.goal.date ?? plan.endDate ?? asOf);
  const days = sessionsByDate(plan);
  let row = 0;
  let most = 0;
  for (let date = asOf; date < end; date = addDays(date, 1)) {
    const runs = (days.get(date) ?? []).some(
      (s) => s.type === 'race' || (kit.isRun(s) && (s.targetDistanceM ?? 0) >= REPLAN_GONE_RUN_M),
    );
    row = runs ? 0 : row + 1;
    most = Math.max(most, row);
  }
  return most;
}

/**
 * True when `plan` is the athlete's plan with its corrected race on another day,
 * up to the one the plan was built for, and still too close for a new taper. Its
 * own days can stay then, with rest where it has none, when the rebuilt ones
 * break a limit. Any later day will do when the rebuilt plan has no run left, or none for a week (`emptied`).
 */
function onlyMoved(
  plan: TrainingPlan,
  opts: ReplanOptions,
  asOf: string,
  emptied: boolean,
): boolean {
  const { before } = opts;
  if (!before || before === plan || opts.gap || !raceIsClose(plan.goal, asOf)) return false;
  // An edit may write the same goal in another order.
  const rest = ({ date: _date, ...goal }: RaceGoal) =>
    JSON.stringify(Object.entries(goal).sort(([a], [b]) => a.localeCompare(b)));
  const built = stillBuiltFor(before, asOf);
  if (!emptied && (!built || toDateKey(plan.goal.date as string) > built)) return false;
  return rest(before.goal) === rest(plan.goal);
}

/**
 * One attempt to make: rebuild from week index `from` for `goal`, with or without
 * a taper cut to follow the join. `fit`: also cut what the repairs leave just over a limit.
 * `unchanged`: every day stays, because the plan and the athlete are as they were.
 */
interface Try {
  from: number;
  goal: RaceGoal;
  taper: boolean;
  fit: boolean;
  unchanged?: true;
  /**
   * Its first days are cut to {@link REPLAN_HEAVY_OVER} of what was run lately (#1323), counted with the days of `full`,
   * the plan as it would be saved without the cut. The days in `hold` keep the sessions they have there.
   * `keepLong`: the easy runs of its week get no longer than a long run that is cut.
   */
  trim?: {
    full: ReadonlyMap<string, WorkoutSuggestion[]>;
    hold: ReadonlySet<string>;
    keepLong: boolean;
  };
}

/** What every attempt starts from: the athlete's real running and the limit it sets. */
function stateOf(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  opts: ReplanOptions,
  asOf: string,
  /** 0-based index of the current week. */
  c: number,
) {
  const ran = ranKeys(plan, progress);
  // Every run before asOf (the spike walker keeps its 30 days).
  const realRuns: RecentRun[] = opts.runs
    .filter((r) => r.distanceM > 0 && RUN_SPORTS.has(r.sportType) && toDateKey(r.date) < asOf)
    .map((r) => ({ date: toDateKey(r.date), distanceM: Math.round(r.distanceM) }))
    .sort((a, b) => a.date.localeCompare(b.date) || a.distanceM - b.distanceM);
  const inputs = danielsPlanInputs({
    profile: opts.profile,
    runs: opts.runs,
    asOf,
    currentVdot: gapVdot(opts.currentVdot ?? null, opts.gap),
    trainingVdot: opts.trainingVdot ?? null,
  });
  return {
    asOf,
    c,
    ran,
    realRuns,
    inputs,
    load: joinLoad(plan, asOf, progress, realRuns, opts.gap !== undefined),
  };
}

/**
 * The saved plan held to the limit of {@link joinLoad}, for when the rest cannot
 * be rebuilt: refusing would leave a runner who is coming back with more running
 * than was refused. No 7 days of the first {@link REPLAN_JOIN_DAYS} x 2 days get
 * more than the limit or than `refused`, the best attempt, had. Null when the
 * saved plan is the lighter one, so that refusing is right, and when the plan was
 * changed for the re-plan (`opts.before`): then the athlete keeps the plan they had.
 */
function easeSaved(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  opts: ReplanOptions,
  { asOf, ran, inputs, load }: ReturnType<typeof stateOf>,
  refused: TrainingPlan | undefined,
): ReplanResult | null {
  if ((opts.before ?? plan) !== plan) return null;
  const ahead = plan.weeks.flatMap((w) =>
    w.days.map((d) => ({ d, date: planDayDate(plan, w, d) })),
  );
  const open = new Set(
    ahead.filter(({ d, date }) => !isKeptDay(date, d, asOf, ran)).map(({ date }) => date),
  );
  const had = refused ? sessionsByDate(refused) : null;
  const limit = (end: string) =>
    Math.min(load.limit(end), had ? load.sevenM(had, end) : Number.POSITIVE_INFINITY);
  const join = (p: TrainingPlan) => easeJoin(p, open, open, asOf, ran, { ...load, limit });
  if (join(plan).weeks.every((w, i) => w === plan.weeks[i])) return null;
  const ctx = kit.guardCtx(
    { asOf, runs: opts.runs, experienceLevel: opts.athleteContext?.experienceLevel },
    asOf,
  );
  const done =
    kit.easeHeldDays(plan, plan, opts.held, progress, asOf, ctx, 'length', false, join) ??
    kit.finalize(plan, join(plan), progress, asOf, ctx);
  if (!done.validation.valid) return null;
  const start = toDateKey(plan.startDate);
  const replannedFrom = asOf < start ? start : asOf;
  const { replanReason: _previousReason, ...rest } = done.plan;
  const reason = opts.reason?.trim();
  return {
    plan: {
      ...rest,
      revision: (plan.revision ?? 1) + 1,
      replannedFrom,
      ...(reason ? { replanReason: reason.slice(0, REPLAN_REASON_MAX) } : {}),
    },
    progress,
    validation: done.validation,
    inputs,
    replannedFrom,
    fromWeek: plan.weeks.length + 1,
    keptDays: ahead
      .map(({ date }) => date)
      .filter((d) => d >= replanWeekStart(plan, asOf) && !open.has(d))
      .sort(),
    regeneratedDays: [...open].sort(),
    repairs: [],
    savedPlanEased: true,
  };
}

/**
 * The goal with the weekdays an older plan was built on. Before #1162 a plan
 * took a weekday as if its race were on a Sunday, so its long run is on another
 * day than asked. Moving it close to the race may leave no valid plan; then the
 * rest is built on the weekdays the athlete is running already, as when the
 * re-plan is refused. Undefined for any other plan, and when the athlete just
 * changed the race day or the weekdays.
 */
function savedWeekdays(
  before: TrainingPlan,
  plan: TrainingPlan,
  asOf: string,
): RaceGoal | undefined {
  const { goal } = plan;
  if (plan.kind === 'build' || !goal.date) return undefined;
  const asked = (g: RaceGoal) => JSON.stringify([g.date, g.preferences]);
  if (asked(before.goal) !== asked(goal)) return undefined;
  const prefs = PlanPreferences.parse(goal.preferences ?? {});
  const race = isoWeekday(toDateKey(goal.date));
  const was = (weekday: number) => ((weekday + race - 1) % 7) + 1;
  const longs = plan.weeks.flatMap((w) =>
    w.days
      .filter((d) => d.sessions.some((s) => s.type === 'long'))
      .map((d) => planDayDate(plan, w, d))
      .filter((d) => d >= asOf)
      .map(isoWeekday),
  );
  const on = (weekday: number) => longs.filter((d) => d === weekday).length;
  if (on(was(prefs.longRunDay)) <= on(prefs.longRunDay)) return undefined;
  return {
    ...goal,
    preferences: {
      ...prefs,
      longRunDay: was(prefs.longRunDay),
      ...(prefs.qualityDays ? { qualityDays: prefs.qualityDays.map(was) } : {}),
      ...(prefs.unavailableDays ? { unavailableDays: prefs.unavailableDays.map(was) } : {}),
    },
  };
}

/** `kept`, the attempt that keeps every day, with `weeks`, the days as they were saved, in place of its repaired ones. */
function asSaved(kept: Attempt, weeks: PlanWeek[]): Attempt {
  return {
    ...kept,
    emptied: false,
    plan: { ...kept.plan, weeks },
    errors: [],
    repairs: [],
    validation: {
      ...kept.validation,
      valid: true,
      violations: kept.validation.violations.map((v) =>
        v.severity === 'error'
          ? { ...v, severity: 'warning', message: `${v.message} (as in the saved plan)` }
          : v,
      ),
    },
  };
}

/** The result of `chosen`, with the races, time off and holds of the plan. Throws when it is not safe. */
function checked(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  opts: ReplanOptions,
  asOf: string,
  chosen: Attempt,
  hasRace: (p: TrainingPlan) => boolean,
): ReplanResult {
  if (chosen.errors.length > 0) {
    throw new ReplanError(
      'guardrail-failed',
      `The re-planned weeks do not pass the guardrails:\n${chosen.errors.map((v) => `${v.rule}: ${v.message}`).join('\n')}`,
      chosen.errors,
    );
  }
  if (!hasRace(chosen.plan)) {
    throw new ReplanError('build-failed', 'The remaining weeks have no room for the race.');
  }
  // Tune-up races, time off and pain holds outlive the rebuild (no-op without any).
  const limits = {
    asOf,
    runs: opts.runs,
    experienceLevel: opts.athleteContext?.experienceLevel,
  };
  const joined = keepOnReplan(plan, chosen.plan, progress, limits);
  const before = opts.before ?? plan;
  const close = onlyEases(before, plan, opts, asOf);
  const limit = close ?? { before, held: opts.held, most: 'length' };
  // A run the athlete loses to the limit of its day goes to another of their days.
  const puts = close ? refillOf(plan, opts.before ?? plan, opts, asOf) : 'none';
  const refill = puts === 'all';
  const easedTo = (most: DayLimit, fill: boolean) =>
    kit.easeHeldDays(
      joined?.plan ?? chosen.plan,
      limit.before,
      limit.held,
      progress,
      asOf,
      kit.guardCtx(limits, asOf),
      most,
      fill,
      chosen.join,
    ) ?? joined;
  const eased = (most: DayLimit) => {
    const full = easedTo(most, refill);
    // No run goes back where the first days have no room for it.
    return refill && full && chosen.jump(full.plan).length > 0 ? easedTo(most, false) : full;
  };
  let kept = joined && !joined.validation.valid ? joined : eased(limit.most);
  // A day that had to be cut is no longer the day as it was: it does not keep the old paces next to the new ones.
  const mixed =
    kept !== null && limit.most === 'planned' && mixesPaces(before, chosen.plan, kept.plan);
  if (mixed || (close && kit.asksMore(before, kept?.plan ?? chosen.plan, asOf))) {
    kept = eased('work');
  }
  const jump = kept ? chosen.jump(kept.plan) : [];
  if (puts === 'few' && kept?.validation.valid && jump.length === 0) {
    const back = kit.keepFewRuns(
      joined?.plan ?? chosen.plan,
      kept.plan,
      limit.before,
      limit.held,
      progress,
      asOf,
      kit.guardCtx(limits, asOf),
      chosen.join,
    );
    if (back && chosen.jump(back.plan).length === 0) kept = back;
  }
  const passes = (kept?.validation.valid ?? true) && jump.length === 0;
  const now = kept?.plan ?? joined?.plan ?? chosen.plan;
  const ctx = kit.guardCtx(limits, asOf);
  // The last steps can rest a day, and so change what the week's findings are.
  const finish = (p: TrainingPlan) => {
    const free = restNewDaysOff(p, before, progress, asOf, chosen.fromWeek, ctx);
    const rested = restAfterLongRun(free, before, progress, asOf, ctx, chosen.overHistory);
    return {
      plan: restOwnDays(restGoneRuns(rested.plan, progress, asOf), progress, asOf),
      validation: rested.validation,
    };
  };
  if (
    puts === 'all' &&
    passes &&
    !asksForLess(before.goal, now.goal) &&
    !kit.onReturnFromBreak(before, progress, opts.runs, asOf)
  ) {
    const off = now.goal.preferences?.unavailableDays ?? [];
    const running = (p: TrainingPlan) => metresAhead(p, asOf, off);
    const back =
      running(now) < LIGHT_REPLAN_SHARE * running(before)
        ? kit.keepSavedDays(now, before, progress, asOf, ctx, chosen.join)
        : null;
    if (
      back !== null &&
      running(back.plan) > running(now) &&
      chosen.jump(back.plan).length === 0 &&
      chosen.overHistory(back.plan).length === 0 &&
      !kit.asksMore(before, back.plan, asOf) &&
      !mixesPaces(before, chosen.plan, back.plan) &&
      !kit.addsFindings(finish(now).plan, finish(back.plan).plan, ctx)
    ) {
      kept = back;
    }
  }
  if (kept && (!kept.validation.valid || jump.length > 0)) {
    const errors = [...kept.validation.violations.filter((v) => v.severity === 'error'), ...jump];
    throw new ReplanError(
      'guardrail-failed',
      `The re-planned weeks do not pass the guardrails:\n${errors.map((v) => `${v.rule}: ${v.message}`).join('\n')}`,
      errors,
    );
  }
  const stayed = limit.most === 'planned' && kept ? stayedDays(before, chosen.plan, kept.plan) : [];
  const regenerated = new Set([...chosen.regenerated].filter((d) => !stayed.includes(d)));
  const last = finish(kept?.plan ?? chosen.plan);
  return {
    plan: last.plan,
    progress: replanProgress(chosen.plan, progress, regenerated),
    validation: {
      ...(last.validation ?? kept?.validation ?? chosen.validation),
      repaired: chosen.repairs.length > 0,
    },
    ...(chosen.untrimmed ? { untrimmed: chosen.untrimmed } : {}),
    inputs: chosen.inputs,
    replannedFrom: chosen.plan.replannedFrom ?? asOf,
    fromWeek: chosen.fromWeek,
    keptDays: [...chosen.keptDays, ...stayed].sort(),
    regeneratedDays: [...regenerated].sort(),
    repairs: chosen.repairs,
    ...(chosen.extraLongRuns ? { extraLongRuns: chosen.extraLongRuns } : {}),
  };
}

/** `plan` with rest in place of the runs ahead that `which` picks, none on a day already run. */
function restRuns(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
  rationale: string,
  which: (s: WorkoutSuggestion, date: string, week: PlanWeek) => boolean,
): TrainingPlan {
  const ran = ranKeys(plan, progress);
  const weeks = plan.weeks.map((w) => {
    const days = w.days.map((d) => {
      const date = planDayDate(plan, w, d);
      const goes = (s: WorkoutSuggestion) => kit.isRun(s) && which(s, date, w);
      if (!d.sessions.some(goes) || isKeptDay(date, d, asOf, ran)) return d;
      const rest = (s: WorkoutSuggestion) =>
        makeSession('rest', 0, thresholdFromSession(s), { date, rationale });
      return { ...d, sessions: d.sessions.map((s) => (goes(s) ? rest(s) : s)) };
    });
    return days.every((d, i) => d === w.days[i]) ? w : danielsWeekTotals({ ...w, days });
  });
  return weeks.every((w, i) => w === plan.weeks[i]) ? plan : { ...plan, weeks };
}

/**
 * `plan` without the runs ahead on a weekday the athlete just took off. When only
 * the weeks from `fromWeek` on could be rebuilt, this week still has them. Today's own
 * run stays, and so do a race, a weekday that was off before (the athlete put that
 * run there) and all of them when the week without them breaks a limit.
 */
function restNewDaysOff(
  plan: TrainingPlan,
  before: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
  fromWeek: number,
  ctx: PlanGuardrailContext,
): TrainingPlan {
  const was = before.goal.preferences?.unavailableDays ?? [];
  const off = (plan.goal.preferences?.unavailableDays ?? []).filter((d) => !was.includes(d));
  const why = 'Rest: you no longer run on this day of the week.';
  const rested = restRuns(
    plan,
    progress,
    asOf,
    why,
    (_, date, w) => w.weekNumber < fromWeek && date > asOf && off.includes(isoWeekday(date)),
  );
  if (rested === plan) return plan;
  const next = kit.easeAfterLongRuns(rested, asOf, ranKeys(rested, progress));
  return acceptedFindings(next, progress, asOf, ctx, undefined, before) ? next : plan;
}

/** Engineering default: the days after a long run on which a rest day of the saved plan stays one (#1314). */
export const REPLAN_REST_AFTER_LONG_DAYS = 7;

/** The day of the last long run of `plan` that was run, on that day or one near it, up to `asOf`. */
function lastLongRunDone(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  runs: readonly RecentRun[],
  asOf: string,
): string | undefined {
  const ran = ranKeys(plan, progress);
  const { byDay, doneElsewhere } = metresRunByDay(plan, progress, runs);
  const done = [...sessionsByDate(plan)].flatMap(([date, ss]) =>
    ss.flatMap((s, i) => {
      if (s.type !== 'long') return [];
      const key = sessionKey(date, i);
      if (ran.has(key)) return [doneElsewhere.get(key) ?? date];
      // Not matched to its session: the longest run of its day or the days beside it, when that is long enough.
      const near = Array.from({ length: 2 * MATCH_WINDOW_DAYS + 1 }, (_, k) =>
        addDays(date, k - MATCH_WINDOW_DAYS),
      ).sort((a, b) => (byDay.get(b) ?? 0) - (byDay.get(a) ?? 0))[0] as string;
      return (byDay.get(near) ?? 0) >= (s.targetDistanceM ?? Infinity) / 2 ? [near] : [];
    }),
  );
  return done
    .filter((d) => d <= asOf)
    .sort()
    .at(-1);
}

/** True when `next` runs on other days than `goal`: another number of them, long-run day or days off. */
function choseOtherDays(goal: RaceGoal, next: RaceGoal): boolean {
  const days = (g: RaceGoal) => {
    const p = PlanPreferences.parse(g.preferences ?? {});
    return JSON.stringify([p.runDaysPerWeek, p.longRunDay, [...(p.unavailableDays ?? [])].sort()]);
  };
  return days(goal) !== days(next);
}

/**
 * Engineering default: a run on a rest day of the saved plan goes when, with it, some 7 days that hold it
 * have more than this many times the most run in any 7 of the last {@link REPLAN_REST_LOOKBACK_DAYS} days
 * (#1314). A choice, not a measured limit: the common rule of thumb of 10% more in a week.
 */
export const REPLAN_REST_OVER = 1.1;

/** Engineering default: the days whose biggest 7 days {@link REPLAN_REST_OVER} is held against, four weeks. */
export const REPLAN_REST_LOOKBACK_DAYS = 28;

/** Engineering default: in this many days before the race no rest day is forced; the taper is as it was built (#1314). */
export const REPLAN_REST_BEFORE_RACE_DAYS = 7;

/**
 * Why a run stays on a day the saved plan had rest: it is close to the race, it is the long run of its week,
 * no 7 days are too heavy with it, the plan without it breaks a limit, leaves {@link REPLAN_LONG_REST_DAYS}
 * days in a row without a run, or makes another week shorter.
 */
export type RunStays =
  'race-week' | 'long-run' | 'not-heavy' | 'limit' | 'week-without-run' | 'other-week';

/** True when some 7 days that hold `day` are over {@link REPLAN_REST_OVER} times what was run lately. */
function heavyAround(
  plan: TrainingPlan,
  day: string,
  progress: PlanProgress | null,
  asOf: string,
  runs: readonly RecentRun[],
): boolean {
  const { byDay, doneElsewhere } = metresRunByDay(plan, progress, runs);
  const ahead = sessionsByDate(plan);
  // A session of today or tomorrow that was run yesterday is not still ahead.
  const left = (date: string) =>
    (ahead.get(date) ?? []).filter(
      (s, i) => kit.isRun(s) && !doneElsewhere.has(sessionKey(date, i)),
    );
  const dayM = (date: string) =>
    date < asOf
      ? (byDay.get(date) ?? 0)
      : left(date).reduce((t, s) => t + (s.targetDistanceM ?? 0), 0);
  /** The metres of the 7 days up to `last`. */
  const sevenM = (last: string) =>
    [0, 1, 2, 3, 4, 5, 6].reduce((t, k) => t + dayM(addDays(last, -k)), 0);
  let most = 0;
  for (let k = 1; k <= REPLAN_REST_LOOKBACK_DAYS; k++) {
    most = Math.max(most, sevenM(addDays(asOf, -k)));
  }
  return [0, 1, 2, 3, 4, 5, 6].some((k) => sevenM(addDays(day, k)) > REPLAN_REST_OVER * most);
}

/** True when every week of `plan` but that of `day` has all its running in `next`, from `asOf` on. */
function sparesOtherWeeks(
  plan: TrainingPlan,
  next: TrainingPlan,
  day: string,
  asOf: string,
): boolean {
  const now = sessionsByDate(next);
  return plan.weeks.every((w) => {
    const dates = w.days.map((d) => planDayDate(plan, w, d));
    if (dates.includes(day)) return true;
    return w.days.every((d, i) => {
      const date = dates[i] as string;
      if (date < asOf) return true;
      return d.sessions.every((s, n) => {
        const after = now.get(date)?.[n];
        const m = s.targetDistanceM ?? 0;
        if (!kit.isRun(s) || m < REPLAN_GONE_RUN_M) return true;
        return after?.type === s.type && (after.targetDistanceM ?? 0) >= m - SAME_RUN_M;
      });
    });
  });
}

/**
 * `plan` with rest on `day`, when its run makes some 7 days too heavy: its running goes nowhere else, and
 * other runs of its week may get shorter or go. `stays` says why the run has to stay instead; null when
 * `day` has no run to rest.
 */
export function restOneDay(
  plan: TrainingPlan,
  day: string,
  progress: PlanProgress | null,
  asOf: string,
  ctx: PlanGuardrailContext,
  overHistory: (p: TrainingPlan) => GuardrailViolation[] = () => [],
): { plan: TrainingPlan; validation: PlanValidation | null; stays?: RunStays } | null {
  const why = 'Rest: your plan had a rest day here, after your long run.';
  const rested = restRuns(plan, progress, asOf, why, (_, date) => date === day);
  if (rested === plan) return null;
  const as = (stays: RunStays) => ({ plan, validation: null, stays });
  const race = plan.goal.date ? daysBetween(day, toDateKey(plan.goal.date)) : Infinity;
  if (race >= 0 && race <= REPLAN_REST_BEFORE_RACE_DAYS) return as('race-week');
  if (
    sessionsByDate(plan)
      .get(day)
      ?.some((s) => s.type === 'long')
  )
    return as('long-run');
  if (!heavyAround(plan, day, progress, asOf, ctx.recentRuns ?? [])) return as('not-heavy');
  const { plan: next, validation } = kit.finalize(plan, rested, progress, asOf, ctx);
  const done = { plan: next, validation };
  if (!validation.valid || overHistory(next).length > overHistory(plan).length) {
    return { ...done, stays: 'limit' };
  }
  const resting = longestRest(next, asOf);
  if (resting >= REPLAN_LONG_REST_DAYS && resting > longestRest(plan, asOf)) {
    return { ...done, stays: 'week-without-run' };
  }
  return sparesOtherWeeks(plan, next, day, asOf) ? done : { ...done, stays: 'other-week' };
}

/**
 * `plan` with the rest days of `before`, the plan the athlete had, in the
 * {@link REPLAN_REST_AFTER_LONG_DAYS} days after the long run they did last (#1314): a rebuilt week
 * lies on other days and could take them. Only a day that makes some 7 days too heavy goes back to rest, and
 * not when {@link restOneDay} says its run has to stay. None does when the athlete chose other days.
 * `validation` is that of the plan with them, null when no day changed.
 */
function restAfterLongRun(
  plan: TrainingPlan,
  before: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
  ctx: PlanGuardrailContext,
  overHistory: Attempt['overHistory'],
): { plan: TrainingPlan; validation: PlanValidation | null } {
  let done: { plan: TrainingPlan; validation: PlanValidation | null } = { plan, validation: null };
  if (choseOtherDays(before.goal, plan.goal)) return done;
  const last = lastLongRunDone(before, progress, ctx.recentRuns ?? [], asOf);
  if (last === undefined) return done;
  const was = sessionsByDate(before);
  for (let k = 1; k <= REPLAN_REST_AFTER_LONG_DAYS; k++) {
    const day = addDays(last, k);
    const had = was.get(day);
    if (day < asOf || !had || had.some((s) => kit.isRun(s) || s.type === 'race')) continue;
    const next = restOneDay(done.plan, day, progress, asOf, ctx, overHistory);
    if (next && !next.stays) done = next;
  }
  return done;
}

/**
 * Engineering default: a healthy runner's plan rebuilt close to the race with less than this share of the
 * running it had on the days the runner can still run, gets that back as easy running (#1214).
 */
export const LIGHT_REPLAN_SHARE = 0.75;

/** The running of `plan` from `asOf` on (m), the race and the weekdays in `off` not counted. */
function metresAhead(plan: TrainingPlan, asOf: string, off: readonly number[]): number {
  return [...sessionsByDate(plan)]
    .filter(([date]) => date >= asOf && !off.includes(isoWeekday(date)))
    .flatMap(([, ss]) => ss.filter(kit.isRun))
    .reduce((t, s) => t + (s.targetDistanceM ?? 0), 0);
}

/** True when `next` asks for less running than `goal`: an earlier or shorter race, a slower time or fewer running days. */
function asksForLess(goal: RaceGoal, next: RaceGoal): boolean {
  const days = (g: RaceGoal) => PlanPreferences.parse(g.preferences ?? {}).runDaysPerWeek;
  const date = (g: RaceGoal) => (g.date ? toDateKey(g.date) : '');
  const time = (g: RaceGoal) => g.goalTimeSec ?? 0;
  return (
    days(next) < days(goal) ||
    date(next) < date(goal) ||
    resolveRaceDistanceM(next) < resolveRaceDistanceM(goal) ||
    time(next) > time(goal)
  );
}

/**
 * Which lost runs a re-plan close to the race may put back. None on the return from a
 * break, whose re-plan sets its own days, and none while fever or severe pain stops
 * running. A runner who is sore or was ill gets a few back when they changed the plan
 * themself: re-planning it as it is only ever eases it.
 */
function refillOf(
  plan: TrainingPlan,
  before: TrainingPlan,
  opts: ReplanOptions,
  asOf: string,
): 'none' | 'few' | 'all' {
  if (isReturn(opts.gap)) return 'none';
  if (!opts.held?.length && !inPain(before, asOf)) return 'all';
  const stopped =
    // Days from JSON that do not say it count as stopped.
    opts.held?.some((h) => h.stop !== false) || before.holds?.some((h) => stopsRunning(h, asOf));
  return stopped || plan === before ? 'none' : 'few';
}

/** The days {@link PAIN_STOP_DAYS} of `pain.ts` rests for severe pain, which imports this file. */
const SEVERE_REST_DAYS = 7;

/** True when `hold` rests `asOf` for severe pain: no other hold for pain rests that long. */
function stopsRunning(hold: PlanHold, asOf: string): boolean {
  const { from, to, kind, cause } = hold;
  const today = asOf >= from && asOf <= to;
  return (
    today && kind === 'rest' && cause === 'pain' && daysBetween(from, to) >= SEVERE_REST_DAYS - 1
  );
}

/** True when `plan` holds days for pain, from `asOf` on, by more than leaving out the hard work. */
function inPain(plan: TrainingPlan, asOf: string): boolean {
  return (plan.holds ?? []).some((h) => h.cause === 'pain' && h.kind !== 'light' && h.to >= asOf);
}

/**
 * Engineering default: a run ahead of less than this is a rest day. A long run
 * that has what is left of its week to itself is always over its share of it, so
 * the repair cuts it until a few metres are left, or less (#1201).
 */
export const REPLAN_GONE_RUN_M = 100;

/**
 * `plan` with rest in place of the runs that were cut to nothing. It is the last
 * step, on the plan already chosen and checked: resting them sooner changes which
 * rebuild passes, and so other days.
 */
function restGoneRuns(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
): TrainingPlan {
  const why = 'Rest: this week has too little running left for a long run.';
  return restRuns(
    plan,
    progress,
    asOf,
    why,
    (s) => s.targetDistanceM !== undefined && s.targetDistanceM < REPLAN_GONE_RUN_M,
  );
}

/** `plan` without the reason of an easy run on the days ahead that a later step cut to rest (#1216). */
function restOwnDays(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
): TrainingPlan {
  const ran = ranKeys(plan, progress);
  const rationale = 'Rest: no run fits on this day so close to the race.';
  const wrong = (s: WorkoutSuggestion) => s.type === 'rest' && s.rationale === OWN_DAY;
  const weeks = plan.weeks.map((w) => ({
    ...w,
    days: w.days.map((d) =>
      !d.sessions.some(wrong) || isKeptDay(planDayDate(plan, w, d), d, asOf, ran)
        ? d
        : { ...d, sessions: d.sessions.map((s) => (wrong(s) ? { ...s, rationale } : s)) },
    ),
  }));
  return { ...plan, weeks };
}

/** The sessions of `plan` by date, as text to compare them. */
function sessionTexts(plan: TrainingPlan): Map<string, string> {
  return new Map(
    plan.weeks.flatMap((w) =>
      w.days.map((d) => [planDayDate(plan, w, d), JSON.stringify(d.sessions)] as const),
    ),
  );
}

/** The dates `rebuilt` had another day for, that are in `plan` as they were in `before`. */
function stayedDays(before: TrainingPlan, rebuilt: TrainingPlan, plan: TrainingPlan): string[] {
  const was = sessionTexts(before);
  const built = sessionTexts(rebuilt);
  return [...sessionTexts(plan)]
    .filter(([date, day]) => day === was.get(date) && day !== built.get(date))
    .map(([date]) => date);
}

/** True when a day of `plan` that is neither as in `before` nor as `rebuilt` made it has another VDOT than there. */
function mixesPaces(before: TrainingPlan, rebuilt: TrainingPlan, plan: TrainingPlan): boolean {
  const was = sessionTexts(before);
  const vdots = (p: TrainingPlan) =>
    new Map(
      p.weeks.flatMap((w) =>
        w.days.map((d) => [planDayDate(p, w, d), d.sessions.map((s) => s.vdot)] as const),
      ),
    );
  const built = vdots(rebuilt);
  const texts = sessionTexts(plan);
  return [...vdots(plan)].some(
    ([date, now]) =>
      texts.get(date) !== was.get(date) &&
      now.some((v, i) => v !== undefined && v !== (built.get(date)?.[i] ?? v)),
  );
}

const RUN_SPORTS = new Set(['run', 'trail_run', 'treadmill_run']);

/** Engineering default: a rebuilt long run this soon after a long run already done becomes easy. */
export const REPLAN_LONG_GAP_DAYS = 4;
/** Engineering default: the days before the re-plan whose biggest 7 days the join is held against. */
export const REPLAN_JOIN_LOOKBACK_DAYS = 42;
/** Engineering default: a biggest 7 days of the last 14 under this share of the last 42 days' is a break. */
export const REPLAN_BREAK_SHARE = 0.75;
/** Engineering default: the days from the re-plan on in which no 7 days pass the join's limit. After them it climbs. */
export const REPLAN_JOIN_DAYS = 14;
/** The shortest run the join leaves (min), just over the 10 min below which a run is rest. */
const JOIN_MIN_RUN_MIN = 11;
/** At most this many passes over the first days: each cuts a part of what is over, for the runs already at the shortest size cannot give theirs. */
const JOIN_PASSES = 12;
/** Tries to bring a rebuilt plan just under the limits it fails. */
const FIT_PASSES = 3;
/** Engineering default: cutting a rebuilt plan to its limits leaves every week at least this share of its running. */
export const REPLAN_FIT_SHARE = 0.75;
/** The taper is cut by this much more than its limits ask, so rounding never undoes it. */
const JOIN_TAPER_MARGIN = 0.02;
/** Rounding of a few runs. */
const JOIN_TOLERANCE_M = 100;
const JOIN_TAPER = 'Reduced: the taper follows a lighter week.';
const JOIN_LONG = 'Eased: you ran long only days before.';
const JOIN_LOAD = 'Reduced: these 7 days stay close to what you have been running.';

/** Rounding between the distance of a run and the one saved with the session it did. */
const SAME_RUN_M = 1;

/**
 * What was run on each day (m), for {@link joinLoad}. Every run counts once, on the
 * day it was run. The progress of a session is saved under its planned day, so one
 * done a day early or late is not counted there as well (`doneElsewhere`: its key and the
 * day of its run).
 * A session without its run in `runs` counts as its progress says; one marked done
 * by hand, as planned.
 */
export function metresRunByDay(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  runs: readonly RecentRun[],
): { byDay: Map<string, number>; doneElsewhere: Map<string, string> } {
  const ran = ranKeys(plan, progress);
  const sessions = [...sessionsByDate(plan)].flatMap(([date, ss]) =>
    ss.flatMap((s, i) => {
      const key = sessionKey(date, i);
      const e = ran.get(key);
      return e && kit.isRun(s) ? [{ key, date, doneM: e.actualDistanceM, session: s }] : [];
    }),
  );
  const byDay = new Map<string, number>();
  for (const r of runs) byDay.set(r.date, (byDay.get(r.date) ?? 0) + r.distanceM);
  const daysWithRun = new Set(byDay.keys());
  const free = [...runs];
  /** Takes the run that did a session, at most `days` from its day, so no other session has it too. */
  const take = ({ date, doneM }: (typeof sessions)[number], days: number) => {
    if (doneM === undefined) return undefined;
    const at = free.findIndex(
      (r) =>
        Math.abs(daysBetween(date, r.date)) <= days && Math.abs(r.distanceM - doneM) <= SAME_RUN_M,
    );
    return at < 0 ? undefined : free.splice(at, 1)[0];
  };
  for (const s of sessions) take(s, 0);
  const doneElsewhere = new Map<string, string>();
  for (const s of sessions) {
    if (daysWithRun.has(s.date)) continue;
    const run = take(s, MATCH_WINDOW_DAYS);
    if (run) doneElsewhere.set(s.key, run.date);
    else {
      const m = s.doneM ?? s.session.targetDistanceM ?? 0;
      byDay.set(s.date, (byDay.get(s.date) ?? 0) + m);
    }
  }
  return { byDay, doneElsewhere };
}

/**
 * The running of any 7 days of `plan` (m), past days as run, and the most the 7
 * days across the join may hold: {@link DANIELS_BUILDER_RAMP} times the most run
 * in any 7 of the last {@link REPLAN_JOIN_LOOKBACK_DAYS} days, or the builder's
 * own floor for a first week when that is more. After a break (`gap`, or
 * {@link REPLAN_BREAK_SHARE}) only the last 14 days count, and never more than
 * was run before it. `limit` is that most for the 7 days that end on a date: the
 * same for the first {@link REPLAN_JOIN_DAYS} days, then {@link DANIELS_BUILDER_RAMP}
 * times more every week.
 */
function joinLoad(
  plan: TrainingPlan,
  asOf: string,
  progress: PlanProgress | null,
  runs: readonly RecentRun[],
  gap: boolean,
) {
  const metres = runMetres;
  const { byDay, doneElsewhere } = metresRunByDay(plan, progress, runs);
  // A session of today or tomorrow that was run yesterday is not still ahead.
  const left = (days: ReadonlyMap<string, WorkoutSuggestion[]>, date: string) =>
    (days.get(date) ?? []).filter((_, i) => !doneElsewhere.has(sessionKey(date, i)));
  const dayM = (days: ReadonlyMap<string, WorkoutSuggestion[]>, date: string) =>
    date < asOf ? (byDay.get(date) ?? 0) : metres(left(days, date));
  const sevenM = (days: ReadonlyMap<string, WorkoutSuggestion[]>, end: string) =>
    [0, 1, 2, 3, 4, 5, 6].reduce((a, k) => a + dayM(days, addDays(end, -k)), 0);
  const most = (lastEnd: number) => {
    let m = 0;
    for (let k = 1; k <= lastEnd; k++) m = Math.max(m, sevenM(new Map(), addDays(asOf, -k)));
    return m;
  };
  const before = most(REPLAN_JOIN_LOOKBACK_DAYS);
  const recent = most(8);
  const floor = PLAN_MIN_START_WEEKLY_KM * 1000;
  const cap =
    gap || recent < REPLAN_BREAK_SHARE * before
      ? Math.min(Math.max(DANIELS_BUILDER_RAMP * recent, floor), before || floor)
      : Math.max(DANIELS_BUILDER_RAMP * before, floor);
  // After the first days the limit climbs by the builder's ramp, a step a week.
  const limit = (end: string) => {
    let most = cap;
    for (let k = REPLAN_JOIN_DAYS; k <= daysBetween(asOf, end); k += 7)
      most *= DANIELS_BUILDER_RAMP;
    return most;
  };
  return { metres, dayM, sevenM, limit };
}

/**
 * Engineering default: a clean rebuild whose heaviest 7 days are over this share of what was run lately
 * gives way to a lighter one (#1323).
 */
export const REPLAN_HEAVY_OVER = 1.2;
/** Rounding of the runs cut to {@link REPLAN_HEAVY_OVER}. */
const REPLAN_TRIM_TOLERANCE = 0.005;
/** Engineering default: a rebuild is lighter than another when that share is lower by more than this. */
export const REPLAN_LIGHTER_BY = 0.02;

/**
 * The most running of any 7 days of `plan` that end in the {@link REPLAN_JOIN_DAYS} days from `asOf`,
 * as a share of the most run in any 7 of the last {@link REPLAN_REST_LOOKBACK_DAYS} days.
 */
function heaviestShare(
  plan: TrainingPlan,
  asOf: string,
  { sevenM }: ReturnType<typeof joinLoad>,
): number {
  const days = sessionsByDate(plan);
  const most = (n: number, end: (k: number) => string) =>
    Math.max(...Array.from({ length: n }, (_, k) => sevenM(days, end(k))));
  const ahead = most(REPLAN_JOIN_DAYS, (k) => addDays(asOf, k));
  const ran = most(REPLAN_REST_LOOKBACK_DAYS, (k) => addDays(asOf, -k - 1));
  // The smallest first week a plan may have is not heavy, however little was run (after a break, say).
  return ahead / Math.max(ran, (PLAN_MIN_START_WEEKLY_KM * 1000) / REPLAN_HEAVY_OVER);
}

/** The running of a day's sessions (m). */
const runMetres = (ss: readonly WorkoutSuggestion[]) =>
  ss.reduce((a, s) => a + (kit.isRun(s) ? (s.targetDistanceM ?? 0) : 0), 0);

/** The sessions of a plan by date. */
const sessionsByDate = (plan: TrainingPlan) =>
  new Map(plan.weeks.flatMap((w) => w.days.map((d) => [planDayDate(plan, w, d), d.sessions])));

/**
 * The last days of the 7-day windows held against {@link joinLoad}, from the
 * first day that may change: every window across the join, those of the first
 * {@link REPLAN_JOIN_DAYS} days, and those of as many days after them.
 */
function joinEnds(may: ReadonlySet<string>, rebuilt: ReadonlySet<string>, asOf: string): string[] {
  const first = [...rebuilt].sort()[0];
  const from = [...may].sort()[0];
  if (first === undefined || from === undefined) return [];
  const last = Math.max(
    daysBetween(from, first) + 7,
    daysBetween(from, asOf) + 2 * REPLAN_JOIN_DAYS,
  );
  return Array.from({ length: last }, (_, k) => addDays(from, k));
}

/**
 * Ease the first rebuilt days to the ones already run. The two can come from
 * different weeks (a plan saved with its long run on another weekday), so on
 * their own both are fine and together they are not:
 *
 * - a rebuilt long run within {@link REPLAN_LONG_GAP_DAYS} days of a long run
 *   already done becomes an easy run of the week's usual size;
 * - no 7 days that hold both pass the limit of {@link joinLoad}.
 *   Easy running goes first; when half of it is not enough, quality goes easy.
 *   A long run no longer than the rest is an easy one.
 *   A week cut by {@link DISRUPTION_RECOVERY_WEEK_CUT} becomes a recovery week,
 *   so the next one ramps from the last full week. No run is dropped: a week
 *   of two runs cannot keep the long-run share. The days ahead kept as
 *   planned (`open`) are shortened with the rebuilt ones.
 *
 * Only days ahead change, and each only gets less. The race is left alone.
 */
function easeJoin(
  plan: TrainingPlan,
  rebuilt: ReadonlySet<string>,
  open: ReadonlySet<string>,
  asOf: string,
  ran: ReturnType<typeof ranKeys>,
  { metres, dayM: dayOf, sevenM, limit }: ReturnType<typeof joinLoad>,
): TrainingPlan {
  const first = [...rebuilt].sort()[0];
  if (first === undefined) return plan;
  const days = sessionsByDate(plan);
  const dayM = (date: string) => dayOf(days, date);

  // Long runs.
  const doneLong = (date: string) =>
    (days.get(date) ?? []).some(
      (s, i) =>
        s.type === 'long' &&
        (date >= asOf ||
          ran.has(sessionKey(date, i)) ||
          dayM(date) >= (s.targetDistanceM ?? Infinity) / 2),
    );
  for (let k = 0; k < REPLAN_LONG_GAP_DAYS; k++) {
    const date = addDays(first, k);
    const ss = days.get(date);
    if (!ss || !rebuilt.has(date) || !ss.some((s) => s.type === 'long')) continue;
    const near = Array.from({ length: REPLAN_LONG_GAP_DAYS }, (_, b) => addDays(date, -b - 1));
    if (!near.some((d) => !rebuilt.has(d) && doneLong(d))) continue;
    const week = plan.weeks.find((w) => w.days.some((d) => planDayDate(plan, w, d) === date));
    const easy = (week?.days ?? []).flatMap((d) => d.sessions.filter((s) => s.type === 'easy'));
    const mean =
      easy.length > 0
        ? easy.reduce((a, s) => a + (s.targetDurationSec ?? 0), 0) / easy.length / 60
        : Number.POSITIVE_INFINITY;
    days.set(
      date,
      ss.map((s) => (s.type === 'long' ? kit.easyInstead(s, JOIN_LONG, mean) : s)),
    );
  }

  // Seven-day load. A pass more than once, because the runs held at the shortest size cut less than asked.
  const ends = joinEnds(open, rebuilt, asOf);
  /** Eases the 7 days to `end`; false when they are within the limit. */
  const easeWeek = (end: string): boolean => {
    const over = sevenM(days, end) - limit(end);
    if (over <= 0) return false;
    const mine = [6, 5, 4, 3, 2, 1, 0].map((b) => addDays(end, -b)).filter((d) => open.has(d));
    const sum = (only: (s: WorkoutSuggestion) => boolean) =>
      mine.reduce((a, d) => a + metres((days.get(d) ?? []).filter(only)), 0);
    const flexM = sum((s) => !isQualitySession(s));
    const all = over > flexM / 2;
    const f = Math.max(0, 1 - over / (all ? sum(() => true) : flexM));
    const least = (s: WorkoutSuggestion) =>
      Math.min(1, Math.max(f, (JOIN_MIN_RUN_MIN * 60) / Math.max(1, s.targetDurationSec ?? 0)));
    const secs = (s: WorkoutSuggestion) => (s.targetDurationSec ?? 0) * least(s);
    // When all of them are easy, a long run no longer than the others is an easy one too.
    const runs = mine.flatMap((d) => days.get(d) ?? []);
    const others = all || !runs.some(isQualitySession) ? runs.filter((s) => s.type !== 'long') : [];
    const notLong = Math.max(JOIN_MIN_RUN_MIN * 60, ...others.filter(kit.isRun).map(secs));
    for (const d of mine) {
      days.set(
        d,
        (days.get(d) ?? []).map((s) => {
          if ((s.type === 'long' && secs(s) <= notLong) || (all && isQualitySession(s))) {
            return kit.easyInstead(s, JOIN_LOAD, Number.POSITIVE_INFINITY, least(s));
          }
          return isQualitySession(s) ? s : kit.scaledSession(s, least(s), JOIN_LOAD);
        }),
      );
    }
    return true;
  };
  for (let pass = 0; pass < JOIN_PASSES; pass++) {
    // A pass that finds nothing over the limit changes nothing, and nor would the next.
    if (ends.filter(easeWeek).length === 0) break;
  }

  return withDays(plan, days);
}

/**
 * `plan` with the sessions of `days`. A week cut by {@link DISRUPTION_RECOVERY_WEEK_CUT} becomes a
 * recovery week, so the next one ramps from the last full week.
 */
function withDays(
  plan: TrainingPlan,
  days: ReadonlyMap<string, WorkoutSuggestion[]>,
): TrainingPlan {
  return {
    ...plan,
    weeks: plan.weeks.map((w) => {
      let changed = false;
      const next = w.days.map((d) => {
        const sessions = days.get(planDayDate(plan, w, d)) ?? d.sessions;
        if (sessions.every((s, i) => s === d.sessions[i])) return d;
        changed = true;
        return { ...d, sessions };
      });
      if (!changed) return w;
      const eased = danielsWeekTotals({ ...w, days: next });
      const lighter =
        w.phase !== 'taper' &&
        (eased.targetTss ?? 0) < (w.targetTss ?? 0) * (1 - DISRUPTION_RECOVERY_WEEK_CUT);
      return lighter ? { ...eased, phase: 'recovery' } : eased;
    }),
  };
}

/** The days from `asOf` on that are longer or harder in `after` than in `before`. */
function daysWithMore(before: TrainingPlan, after: TrainingPlan, asOf: string): string[] {
  const was = sessionsByDate(before);
  // Both rounded: hence the 1 and the 10 seconds.
  const load = (ss: readonly WorkoutSuggestion[]) =>
    ss.reduce((t, s) => t + (kit.isRun(s) ? (s.targetTss ?? 0) : 0), 0);
  const hardSec = (ss: readonly WorkoutSuggestion[]) =>
    ss
      .filter(kit.isRun)
      .flatMap((s) => Object.values(sessionWorkVolume(s.steps ?? [])))
      .reduce((t, w) => t + w.durationSec, 0);
  return [...sessionsByDate(after)]
    .filter(([date, ss]) => {
      const old = was.get(date) ?? [];
      const more =
        runMetres(ss) > runMetres(old) + JOIN_TOLERANCE_M ||
        load(ss) > load(old) + 1 ||
        hardSec(ss) > hardSec(old) + 10 ||
        (ss.some(isQualitySession) && !old.some(isQualitySession));
      return date >= asOf && more;
    })
    .map(([date]) => date);
}

/**
 * True when `after` has a finding about its taper that `before` has not. The taper is measured against the weeks before
 * it, so with less running there it may no longer step down.
 */
export function weakensTaper(before: TrainingPlan, after: TrainingPlan): boolean {
  const findings = (p: TrainingPlan) =>
    validateDanielsTaper(p).map((v) => `${v.rule}@${v.weekNumber ?? '-'}`);
  const had = findings(before);
  return findings(after).some((v) => !had.includes(v));
}

const TRIM = 'Reduced: these days stay close to what you have been running.';

/** What a plan with an `untrimmed` one tells the runner (#1323). */
export const TRIMMED_NOTE = 'Your first days are held close to what you have been running.';

/**
 * `untrimmed` for `next`, a plan made from the rebuilt `plan` by a later step: a day that step changed is as in `next`, so
 * only the days still as the cut left them count as cut. Undefined when there are none.
 */
export function untrimmedFor(
  next: TrainingPlan,
  { plan, untrimmed }: { plan: TrainingPlan; untrimmed?: TrainingPlan },
): TrainingPlan | undefined {
  if (!untrimmed) return undefined;
  const rebuilt = sessionsByDate(plan);
  const last = sessionsByDate(next);
  const same = (d: string) => JSON.stringify(rebuilt.get(d)) === JSON.stringify(last.get(d));
  const weeks = untrimmed.weeks.map((w) => ({
    ...w,
    days: w.days.map((d) => {
      const date = planDayDate(untrimmed, w, d);
      return same(date) ? d : { ...d, sessions: last.get(date) ?? d.sessions };
    }),
  }));
  const as = { ...untrimmed, weeks };
  return trimmedDays({ plan: next, untrimmed: as }).length > 0 ? as : undefined;
}

/** The days a re-plan made lighter to stay close to what was run lately (#1323). */
export function trimmedDays({
  plan,
  untrimmed,
}: Pick<ReplanResult, 'plan' | 'untrimmed'>): string[] {
  if (!untrimmed) return [];
  const was = sessionsByDate(untrimmed);
  return [...sessionsByDate(plan)]
    .filter(([date, ss]) => {
      const old = was.get(date) ?? [];
      const easier = old.some(isQualitySession) && !ss.some(isQualitySession);
      return easier || runMetres(old) - runMetres(ss) > JOIN_TOLERANCE_M;
    })
    .map(([date]) => date);
}

/**
 * `plan` with its first days cut (#1323): no 7 days that end in the first {@link REPLAN_JOIN_DAYS} hold more than
 * {@link REPLAN_HEAVY_OVER} times the most run in any 7 of the last {@link REPLAN_REST_LOOKBACK_DAYS} days. Only `open` days
 * are cut:
 *
 * 1. Easy runs get shorter, down to {@link E_RUN_MIN_SEC}, then the long run, down to the longest of them.
 * 2. When that is not enough it starts again, with quality as easy running.
 * 3. Then runs become rest, the shortest first and the long run after all others.
 *
 * With `keepLong` a long run that is cut stays the longest of its week: the easy runs ahead in it get no longer. A
 * later repair can still leave a run shorter than {@link E_RUN_MIN_SEC}. Nothing moves to another day. The days in
 * `hold` get the sessions they have in `full`, the plan as it would be saved. A race there, or a day that has less
 * there, counts as it is there. Days that hold too much by themselves cannot be mended, so nothing is cut for them.
 */
function trimFirstDays(
  plan: TrainingPlan,
  { full: saved, hold, keepLong }: NonNullable<Try['trim']>,
  open: ReadonlySet<string>,
  asOf: string,
  { metres, dayM, sevenM }: ReturnType<typeof joinLoad>,
): TrainingPlan {
  const days = sessionsByDate(plan);
  const races = new Set<string>();
  for (let k = 0; k < REPLAN_JOIN_DAYS; k++) {
    const date = addDays(asOf, k);
    const as = saved.get(date);
    if (!as || !days.has(date) || !open.has(date)) continue;
    if (as.some((s) => s.type === 'race')) races.add(date);
    if (races.has(date) || metres(as) < metres(days.get(date) ?? [])) days.set(date, as);
  }
  const cut = new Map<string, WorkoutSuggestion[]>();
  for (const date of hold) {
    const as = saved.get(date);
    if (!as || !open.has(date) || as.some((s) => s.type === 'race')) continue;
    days.set(date, as);
    cut.set(date, as);
  }
  const weekOf = new Map(
    plan.weeks.flatMap((w) => {
      const dates = w.days.map((d) => planDayDate(plan, w, d));
      return dates.map((d) => [d, dates] as const);
    }),
  );
  const none = new Map<string, WorkoutSuggestion[]>();
  const ran = Array.from({ length: REPLAN_REST_LOOKBACK_DAYS }, (_, k) =>
    sevenM(none, addDays(asOf, -k - 1)),
  );
  const most = Math.max(REPLAN_HEAVY_OVER * Math.max(...ran), PLAN_MIN_START_WEEKLY_KM * 1000);
  const secs = (s: WorkoutSuggestion) => s.targetDurationSec ?? 0;
  const isEasy = (s: WorkoutSuggestion) =>
    kit.isRun(s) && s.type !== 'long' && !isQualitySession(s);
  const isLong = (s: WorkoutSuggestion) => s.type === 'long' && !isQualitySession(s);
  const trimWeek = (end: string) => {
    const week = [6, 5, 4, 3, 2, 1, 0].map((k) => addDays(end, -k));
    const mine = week.filter((d) => d >= asOf && open.has(d) && !races.has(d));
    const fixed = week.filter((d) => !mine.includes(d)).reduce((t, d) => t + dayM(days, d), 0);
    const over = () => sevenM(days, end) - most;
    const still = () => over() > JOIN_TOLERANCE_M;
    if (!still() || fixed > most) return;
    const put = (d: string, ss: WorkoutSuggestion[]) => {
      days.set(d, ss);
      cut.set(d, ss);
    };
    const edit = (f: (s: WorkoutSuggestion, d: string) => WorkoutSuggestion) => {
      for (const d of mine) {
        const ss = days.get(d) ?? [];
        const next = ss.map((s) => (kit.isRun(s) ? f(s, d) : s));
        if (next.some((s, i) => s !== ss[i])) put(d, next);
      }
    };
    const runs = () => mine.flatMap((d) => days.get(d) ?? []).filter(kit.isRun);
    /** Shortens the runs of `only` alike, none under `leastSec`. */
    const shorten = (only: (s: WorkoutSuggestion) => boolean, leastSec: number) => {
      const spare = (s: WorkoutSuggestion) => Math.max(0, 1 - leastSec / Math.max(1, secs(s)));
      const room = runs()
        .filter(only)
        .reduce((t, s) => t + metres([s]) * spare(s), 0);
      const part = Math.min(1, over() / Math.max(1, room));
      if (part > 0) edit((s) => (only(s) ? kit.scaledSession(s, 1 - spare(s) * part, TRIM) : s));
    };
    /** The easy runs first, then the long run down to the longest of them. */
    const shortenAll = () => {
      shorten(isEasy, E_RUN_MIN_SEC);
      if (still()) shorten(isLong, Math.max(E_RUN_MIN_SEC, ...runs().filter(isEasy).map(secs)));
    };
    const start = mine.map((d) => [d, days.get(d) ?? []] as const);
    shortenAll();
    if (still() && runs().some(isQualitySession)) {
      for (const [d, ss] of start) put(d, ss);
      // A run made easy is no longer than the long run of its week.
      const longSec = (d: string) => {
        const longs = (weekOf.get(d) ?? []).flatMap((x) => days.get(x) ?? []);
        const secsOf = longs.filter((s) => s.type === 'long').map(secs);
        return secsOf.length > 0 ? Math.max(...secsOf) : Number.POSITIVE_INFINITY;
      };
      const longMin = new Map(mine.map((d) => [d, longSec(d) / 60]));
      edit((s, d) => (isQualitySession(s) ? kit.easyInstead(s, TRIM, longMin.get(d)) : s));
      shortenAll();
    }
    for (let left = runs().length; left > 0 && still(); left--) {
      const others = runs().filter((s) => !isLong(s));
      const least = (others.length > 0 ? others : runs()).reduce((a, b) =>
        metres([b]) < metres([a]) ? b : a,
      );
      const rest = { date: least.date, rationale: TRIM };
      edit((s) => (s === least ? makeSession('rest', 0, thresholdFromSession(s), rest) : s));
    }
  };
  for (let k = 0; k < REPLAN_JOIN_DAYS; k++) trimWeek(addDays(asOf, k));
  const plainSec = (at: ReadonlyMap<string, WorkoutSuggestion[]>, d: string) =>
    Math.max(0, ...(at.get(d) ?? []).filter((s) => isEasy(s) || isLong(s)).map(secs));
  for (const w of keepLong ? plan.weeks : []) {
    const dates = w.days.map((d) => planDayDate(plan, w, d)).filter((d) => d >= asOf);
    const long = dates.find((d) => (saved.get(d) ?? []).some(isLong));
    if (!long || !dates.some((d) => daysBetween(asOf, d) < REPLAN_JOIN_DAYS)) continue;
    const was = plainSec(saved, long);
    const now = plainSec(days, long);
    // Lengths are rounded: hence the 10 seconds.
    const lost = now > 0 && now < was - 10;
    if (!lost || dates.some((d) => d !== long && plainSec(saved, d) > was + 10)) continue;
    for (const d of dates.filter((x) => x !== long && open.has(x) && !races.has(x))) {
      const ss = days.get(d) ?? [];
      const over = (s: WorkoutSuggestion) => isEasy(s) && secs(s) > now;
      if (!ss.some(over)) continue;
      const next = ss.map((s) => (over(s) ? kit.scaledSession(s, now / secs(s), TRIM) : s));
      days.set(d, next);
      cut.set(d, next);
    }
  }
  return cut.size > 0 ? withDays(plan, cut) : plan;
}

/**
 * The taper of `season` cut to follow a week eased by {@link easeJoin}: its easy
 * and long runs shrink by one factor until the taper steps down from that week
 * and cuts at least {@link TAPER_GUARDRAIL_MIN_MEAN_CUT}. When half of them is
 * not enough, quality goes easy and shrinks too.
 */
function easeTaper(season: TrainingPlan): TrainingPlan {
  // Nothing was rebuilt after the last week.
  if (season.weeks.length === 0) return season;
  const t = taperSummaryOf(season.weeks, {
    distance: resolveRaceDistanceM(season.goal),
    blockWeeks: season.weeks.length,
  });
  const [first] = t.weeks;
  if (!first || t.preTaperKm === undefined) return season;
  const inTaper = new Set(t.weeks.map((w) => w.weekNumber));
  const runKm = (all: boolean, week?: number) =>
    season.weeks
      .filter((w) => (week === undefined ? inTaper.has(w.weekNumber) : w.weekNumber === week))
      .flatMap((w) => w.days.flatMap((d) => d.sessions))
      .filter((s) => kit.isRun(s) && (all || !isQualitySession(s)))
      .reduce((a, s) => a + (s.targetDistanceM ?? 0) / 1000, 0);
  const total = t.weeks.reduce((a, w) => a + w.volumeKm, 0);
  const most = t.referenceKm * (t.weeks.length - (TAPER_GUARDRAIL_MIN_MEAN_CUT * t.lengthDays) / 7);
  const over = first.volumeKm - t.preTaperKm;
  const cutOf = (all: boolean) =>
    Math.max(
      (total - most) / Math.max(1, runKm(all)),
      over / Math.max(1, runKm(all, first.weekNumber)),
    );
  const all = cutOf(false) > 0.5;
  const cut = cutOf(all);
  if (cut <= 0) return season;
  const f = 1 - cut - JOIN_TAPER_MARGIN;
  const shorter = (s: WorkoutSuggestion) => {
    const share = Math.max(f, (JOIN_MIN_RUN_MIN * 60) / Math.max(1, s.targetDurationSec ?? 0));
    if (!isQualitySession(s)) return kit.scaledSession(s, share, JOIN_TAPER);
    return all ? kit.easyInstead(s, JOIN_TAPER, Number.POSITIVE_INFINITY, Math.min(1, share)) : s;
  };
  return {
    ...season,
    weeks: season.weeks.map((w) =>
      inTaper.has(w.weekNumber)
        ? { ...w, days: w.days.map((d) => ({ ...d, sessions: d.sessions.map(shorter) })) }
        : w,
    ),
  };
}

/**
 * The first 7 days that still hold more than allowed, which refuses the rebuilt
 * plan. Not when the days already done pass the limit on their own, and not when
 * `saved`, the plan the athlete keeps then, holds at least as much.
 */
function joinJump(
  plan: TrainingPlan,
  may: ReadonlySet<string>,
  ends: readonly string[],
  saved: TrainingPlan,
  { sevenM, limit }: ReturnType<typeof joinLoad>,
): GuardrailViolation[] {
  const days = sessionsByDate(plan);
  const kept = new Map([...days].filter(([date]) => !may.has(date)));
  const old = sessionsByDate(saved);
  const end = ends.find(
    (d) =>
      sevenM(kept, d) <= limit(d) &&
      sevenM(days, d) > Math.max(limit(d), sevenM(old, d)) + JOIN_TOLERANCE_M,
  );
  if (end === undefined) return [];
  const km = (m: number) => (m / 1000).toFixed(1);
  return [
    {
      rule: 'ramp',
      severity: 'error',
      message: `The 7 days to ${end} would hold ${km(sevenM(days, end))} km; at most ${km(limit(end))} km fits what was run before.`,
    },
  ];
}

function attemptReplan(
  plan: TrainingPlan,
  weeks: PlanWeek[],
  progress: PlanProgress | null,
  opts: ReplanOptions,
  { asOf, c, ran, realRuns, inputs, load }: ReturnType<typeof stateOf>,
  how: Try,
): Attempt {
  const { from, goal, taper, fit, unchanged } = how;
  const start = toDateKey(plan.startDate);
  const total = weeks.length;
  const remaining = total - from;
  const fromStart = addDays(start, from * 7);
  const build = plan.kind === 'build';

  // A build block is at least BUILD_MIN_WEEKS long; a shorter remainder takes
  // the first weeks of one (it has no taper to cut off).
  const buildWeeks = build ? Math.max(BUILD_MIN_WEEKS, remaining) : remaining;
  // Coming back from missed training, the weeks climb from the join's limit to the plan's own level.
  const weekMaxKm = Array.from({ length: Math.max(0, buildWeeks) }, (_, i) => {
    const first = addDays(fromStart, i * 7);
    return Number((load.limit(first < asOf ? asOf : first) / 1000).toFixed(1));
  });
  const slow = weekMaxKm.some((km) => km < inputs.recentWeeklyKm);
  const notUntil = extraLongRunsNotUntil(plan, progress, opts, asOf);
  const longDone = extraLongRunsDone(plan, weeks, from, realRuns, asOf);
  let extraLongRuns: ExtraLongRuns | undefined;
  const buildFrom = (climb: boolean) => {
    const { result } = buildAthletePlan(inputs, {
      goal,
      startDate: fromStart,
      weeks: buildWeeks,
      asOf: plan.createdAt,
      planId: plan.id,
      entry: replanEntryOptions(weeks.slice(0, from)),
      ...(build ? { kind: 'build' as const } : {}),
      ...(climb ? { weekMaxKm } : {}),
      ...(opts.athleteContext ? { athleteContext: opts.athleteContext } : {}),
      underWay: true,
      ...(weeks.slice(c).some((w) => isExtraLongRunWeek(plan, w))
        ? { extraLongRunsKept: true, extraLongRunsEnough: kit.runsEnoughNow(opts.runs, asOf) }
        : {}),
      extraLongRunsHistory: { runs: kit.realRuns(opts.runs, asOf), to: addDays(asOf, -1) },
      ...(notUntil ? { extraLongRunsNotUntil: notUntil } : {}),
      ...(extraLongRunsPaused(plan, opts, asOf) ? { extraLongRunsPaused: true } : {}),
      ...(longDone ? { extraLongRunsDone: longDone } : {}),
    });
    extraLongRuns = result.extraLongRuns;
    return result.plan;
  };
  let rebuilt: TrainingPlan = { ...plan, startDate: fromStart, weeks: [] };
  try {
    if (remaining > 0) {
      try {
        rebuilt = buildFrom(slow);
      } catch (err) {
        if (!slow) throw err;
        // Too little running for the builder: build its smallest weeks, which the join then eases.
        rebuilt = buildFrom(false);
      }
    }
  } catch (err) {
    throw new ReplanError(
      'build-failed',
      `The remaining weeks could not be built: ${err instanceof Error ? err.message : String(err)}`,
    );
  }
  if (toDateKey(rebuilt.startDate) !== fromStart) {
    throw new ReplanError(
      'misaligned',
      `The plan's weeks do not end on its race date (${plan.goal.date ?? 'none'}); make a new plan instead.`,
    );
  }

  const keptDays: string[] = [];
  const regenerated = new Set<string>();
  const newWeeks = [...rebuilt.weeks].sort((a, b) => a.weekNumber - b.weekNumber);

  const joinedWeeks: PlanWeek[] = weeks.map((old, w) => {
    if (w < c) return old;
    if (w < from) {
      // The current week when rebuilding from the next one: its remaining days
      // stay as planned but are re-checked (and may be repaired) like new ones.
      for (const d of old.days) {
        const date = planDayDate(plan, old, d);
        if (isKeptDay(date, d, asOf, ran)) keptDays.push(date);
        else regenerated.add(date);
      }
      return old;
    }
    const fresh = newWeeks[w - from] as PlanWeek;
    const byDate = new Map<string, PlanDay>();
    let anyKept = false;
    let anyNew = false;
    for (const d of old.days) {
      const date = planDayDate(plan, old, d);
      if (isKeptDay(date, d, asOf, ran)) {
        byDate.set(date, d);
        keptDays.push(date);
        anyKept = true;
      }
    }
    for (const d of fresh.days) {
      const date = planDayDate(rebuilt, fresh, d);
      if (byDate.has(date)) continue;
      byDate.set(date, d);
      regenerated.add(date);
      anyNew = true;
    }
    if (!anyNew) return old;
    const days = [...byDate.entries()].sort(([a], [b]) => a.localeCompare(b)).map(([, d]) => d);
    const { extraLongRun: _fresh, ...freshWeek } = fresh;
    // #1219: a longer long run already done keeps its week's mark.
    const longDays = (d: PlanDay) => d.sessions.some((s) => s.type === 'long');
    const longKept = old.days.some(
      (d) => longDays(d) && keptDays.includes(planDayDate(plan, old, d)),
    );
    const marked = longKept ? old.extraLongRun : fresh.extraLongRun;
    const week = {
      ...freshWeek,
      weekNumber: old.weekNumber,
      ...(marked ? { extraLongRun: true } : {}),
      days,
    };
    return anyKept ? danielsWeekTotals(week) : week;
  });

  const {
    replanReason: _previousReason,
    raceBuiltFor: _builtFor,
    longRunsNotUntil: _previousWait,
    ...rest
  } = plan;
  const builtFor = stillBuiltFor(plan, asOf);
  const reason = opts.reason?.trim();
  let joined: TrainingPlan = {
    ...rest,
    methodology: 'daniels',
    endDate: addDays(start, total * 7 - 1),
    summary: remaining > 0 ? rebuilt.summary : plan.summary,
    revision: (plan.revision ?? 1) + 1,
    replannedFrom: asOf < start ? start : asOf,
    ...(reason ? { replanReason: reason.slice(0, REPLAN_REASON_MAX) } : {}),
    ...(builtFor ? { raceBuiltFor: builtFor } : {}),
    ...waitOf(plan, notUntil, asOf),
    weeks: joinedWeeks,
  };

  const built = [...regenerated].filter((d) => d >= fromStart);
  // With every day ahead kept as planned, those are the ones to hold to the limit. Not when nothing changed.
  const rebuiltDays = new Set(built.length > 0 || unchanged ? built : regenerated);
  const ends = joinEnds(regenerated, rebuiltDays, asOf);
  // A week whose days already over are too much alone gets no more running than it had, from no step (#1219).
  joined = kit.noMoreInFullWeeks(joined, opts.before ?? plan, asOf, ran);
  const first = joined;
  const eased7 = (p: TrainingPlan) =>
    easeJoin(kit.noMoreInFullWeeks(p, first, asOf, ran), rebuiltDays, regenerated, asOf, ran, load);
  const join = (p: TrainingPlan) =>
    how.trim ? trimFirstDays(eased7(p), how.trim, regenerated, asOf, load) : eased7(p);
  const jump = (p: TrainingPlan) => joinJump(p, regenerated, ends, opts.before ?? plan, load);
  const runsAhead = (p: TrainingPlan) =>
    p.weeks.some((w) =>
      w.days.some(
        (d) =>
          planDayDate(p, w, d) >= asOf &&
          d.sessions.some((s) => kit.isRun(s) && (s.targetDistanceM ?? 0) >= REPLAN_GONE_RUN_M),
      ),
    );
  const hadRuns = runsAhead(joined);
  let eased = false;
  const ease = () => {
    const before = joined.weeks;
    joined = join(joined);
    eased ||= joined.weeks.some((w, i) => w !== before[i]);
    if (taper) joined = takeRegenerated(easeTaper(slice(joined, from, 'season')));
    // The week after a longer long run stays the easier one (#1219).
    joined = takeRegenerated(
      easeWeeksAfterLongRuns(joined, (w, d) => regenerated.has(planDayDate(joined, w, d))).plan,
    );
  };
  // (1) The joined plan as stored, against the real runs: validatePlan's rules.
  const joinedCtx: PlanGuardrailContext = {
    recentRuns: realRuns,
    ...(opts.athleteContext?.experienceLevel
      ? { experienceLevel: opts.athleteContext.experienceLevel }
      : {}),
  };
  // (2) The weeks from `from` as stored: the rebuilt season, taper included.
  const tailCtx: PlanGuardrailContext = { recentRuns: realRuns };
  // (3) The weeks from the current one with past days as actually run: the
  // single-run spike rule and, when seeded, the CTL ramp.
  const seeded = opts.athleteContext?.seedCtl !== undefined;
  const viewCtx: PlanGuardrailContext = { ...(opts.athleteContext ?? {}), recentRuns: realRuns };

  const builtByDate = new Map<string, PlanDay>();
  for (const wk of newWeeks) {
    for (const d of wk.days) builtByDate.set(planDayDate(rebuilt, wk, d), d);
  }
  /**
   * The weeks from `at` as their own plan. `real`: past days as actually run
   * (the real-history checks). `season`: kept days replaced by the rebuilt
   * plan's own days, i.e. the rebuilt season with its repairs (the taper check).
   */
  const slice = (p: TrainingPlan, at: number, mode: 'real' | 'season'): TrainingPlan => {
    const ws = [...p.weeks].sort((a, b) => a.weekNumber - b.weekNumber).slice(at);
    return {
      ...p,
      startDate: addDays(start, at * 7),
      weeks: ws.map((wk, i) => {
        const days = wk.days.map((d) => {
          const date = planDayDate(p, wk, d);
          if (regenerated.has(date)) return { ...d, date };
          if (mode === 'season') return { ...(builtByDate.get(date) ?? d), date };
          if (date >= asOf) return { ...d, date };
          const threshold = d.sessions.map(thresholdFromSession).find((t) => t > 0) ?? 3;
          return { ...realizedDay(date, d, ran, threshold), date };
        });
        return danielsWeekTotals({ ...wk, weekNumber: i + 1, days });
      }),
    };
  };
  /** Copy the regenerated days of `src` (the joined plan or a slice of it) into `joined`. */
  const takeRegenerated = (src: TrainingPlan): TrainingPlan => {
    const byDate = new Map<string, PlanDay>();
    const marked = new Set<string>();
    for (const wk of src.weeks) {
      for (const d of wk.days) {
        const date = planDayDate(src, wk, d);
        if (wk.extraLongRun) marked.add(date);
        if (regenerated.has(date)) byDate.set(date, d);
      }
    }
    // A repair can take a longer long run back to the normal limits (#1219): its mark goes with it.
    const unmarked = (wk: PlanWeek) =>
      wk.days.some((d) => byDate.has(planDayDate(joined, wk, d))) &&
      !wk.days.some((d) => marked.has(planDayDate(joined, wk, d)))
        ? kit.withoutLongRunMark(wk)
        : wk;
    return {
      ...joined,
      weeks: joined.weeks.map((wk) => {
        let changed = false;
        const days = wk.days.map((d) => {
          const date = planDayDate(joined, wk, d);
          const next = byDate.get(date);
          if (!next) return d;
          const withDate = d.date === undefined ? next : { ...next, date: d.date };
          if (JSON.stringify(withDate) === JSON.stringify(d)) return d;
          changed = true;
          return withDate;
        });
        return unmarked(changed ? danielsWeekTotals({ ...wk, days }) : wk);
      }),
    };
  };
  /**
   * True when a finding is about kept history only, which no re-plan can
   * change: anything in a past week, a week after a longer long run whose days
   * already over are too much alone, a session finding ("Week n day d: ...")
   * on a kept day, or a long-run share whose longest run is on a kept day.
   * `offset` maps a slice's week numbers back to the joined plan's.
   */
  const onHistory = (v: GuardrailViolation, offset: number): boolean => {
    if (v.weekNumber === undefined) return false;
    const wi = v.weekNumber - 1 + offset;
    if (wi < c) return true;
    const week = joined.weeks[wi];
    if (!week) return false;
    const isKept = (d: PlanDay) => !regenerated.has(planDayDate(joined, week, d));
    if (v.rule === CAP_RULES.longRecovery) {
      const done = (d: PlanDay) => !kit.editable(planDayDate(joined, week, d), d, asOf, ran);
      return recoveryWeekOver(joined, week, done);
    }
    const at = /^Week \d+ day (\d)\b/.exec(v.message);
    if (at) {
      const day = week.days.find((d) => d.day === Number(at[1]));
      return day !== undefined && isKept(day);
    }
    if (v.rule === 'long_run_cap') {
      let longest: { sec: number; day: PlanDay } | undefined;
      for (const d of week.days) {
        for (const s of d.sessions) {
          // The cap leaves the race out, so it is not the long run.
          const sec = s.type === 'rest' || s.type === 'race' ? 0 : (s.targetDurationSec ?? 0);
          if (!longest || sec > longest.sec) longest = { sec, day: d };
        }
      }
      // A long run already done must not hide one still ahead: the plan could not be saved.
      const ahead = kit.longRunAhead(joined, week.weekNumber, asOf, ran);
      return longest !== undefined && isKept(longest.day) && !ahead;
    }
    return false;
  };
  const actionable = (vs: readonly GuardrailViolation[], offset: number) =>
    vs.filter((v) => v.severity === 'error' && !onHistory(v, offset));
  const overHistory = (p: TrainingPlan) =>
    actionable(realHistoryErrors(validatePlan(slice(p, c, 'real'), viewCtx), seeded), c);
  const check = () => {
    const whole = validatePlan(joined, joinedCtx).violations;
    const tail = validateDanielsPlan(slice(joined, from, 'season'), tailCtx).violations;
    return {
      whole,
      tail,
      errors: {
        whole: actionable(whole, 0),
        tail: actionable(tail, from),
        real: overHistory(joined),
      },
    };
  };

  const repairs: GuardrailViolation[] = [];
  /** The days of `p` that are rebuilt. */
  const freeIn = (p: TrainingPlan) => (w: PlanWeek, d: PlanDay) =>
    regenerated.has(planDayDate(p, w, d));
  ease();
  let state = check();
  for (let pass = 0; pass < REPLAN_REPAIR_PASSES; pass++) {
    const e = state.errors;
    if (e.whole.length + e.tail.length + e.real.length === 0) break;
    const was = JSON.stringify(joined.weeks);
    if (e.whole.length > 0) {
      const r = repairPlan(joined, joinedCtx, freeIn(joined));
      repairs.push(...r.fixed);
      joined = takeRegenerated(r.plan);
    }
    const tail = slice(joined, from, 'season');
    if (actionable(validateDanielsPlan(tail, tailCtx).violations, from).length > 0) {
      const r = repairPlan(tail, tailCtx, freeIn(tail));
      repairs.push(...r.fixed);
      joined = takeRegenerated(r.plan);
    }
    // The real view only owns spikes and the seeded ramp, so only those are
    // repaired there: its realized week is light by design (missed days are
    // rest), and the week-shape repairs would shrink the rest of it.
    const view = slice(joined, c, 'real');
    const real = actionable(realHistoryErrors(validatePlan(view, viewCtx), seeded), c);
    if (real.some((v) => v.rule === LOAD_RULES.singleRunSpike)) {
      const r = repairDanielsLoad(view, viewCtx, undefined, freeIn(view));
      repairs.push(...r.fixed);
      joined = takeRegenerated(r.plan);
    } else if (real.length > 0) {
      const r = repairPlan(view, viewCtx, freeIn(view));
      repairs.push(...r.fixed);
      joined = takeRegenerated(r.plan);
    }
    // A repair may move distance to another day.
    ease();
    // Nothing left to repair: another pass would do the same.
    if (JSON.stringify(joined.weeks) === was) break;
    state = check();
  }
  // The repairs aim at a limit itself, and easing can tip a week back over it. These aim just under it.
  const repaired = { joined, state };
  for (let pass = 0; fit && pass < FIT_PASSES; pass++) {
    const e = state.errors;
    if (e.whole.length + e.tail.length === 0) break;
    joined = takeRegenerated(kit.fitPass(joined, e.whole, asOf, ran, joinedCtx));
    joined = takeRegenerated(
      kit.fitPass(slice(joined, from, 'season'), e.tail, asOf, ran, tailCtx),
    );
    ease();
    state = check();
  }
  // It is there for a small excess: one ramp finding after another could leave almost no running.
  if (tooLight(repaired.joined, joined)) ({ joined, state } = repaired);
  const seen = new Set<string>();
  const errors = [
    ...state.errors.whole,
    ...state.errors.tail,
    ...state.errors.real,
    ...jump(joined),
  ].filter((v) => {
    const k = `${v.rule}|${v.message}`;
    if (seen.has(k)) return false;
    seen.add(k);
    return true;
  });
  // The reported validation: the joined plan's findings plus the rebuilt
  // season's taper; findings on kept history are kept as warnings.
  const asReported = (v: GuardrailViolation, offset: number): GuardrailViolation =>
    v.severity === 'error' && onHistory(v, offset)
      ? { ...v, severity: 'warning', message: `${v.message} (kept history, not re-planned)` }
      : v;
  const validation: PlanValidation = {
    valid: errors.length === 0,
    violations: [
      ...state.whole.map((v) => asReported(v, 0)),
      ...state.tail
        .filter((v) => v.rule.startsWith('daniels.taper'))
        .map((v) => asReported(v, from)),
    ],
    repaired: false,
  };
  return {
    how,
    plan: joined,
    validation,
    errors,
    keptDays,
    regenerated,
    repairs,
    inputs,
    join,
    jump,
    overHistory,
    eased,
    ...(extraLongRuns && extraLongRuns.refusal !== 'race_too_close' ? { extraLongRuns } : {}),
    emptied: hadRuns && !runsAhead(joined),
    fromWeek: from + 1,
    historyFindings: state.whole.filter(
      (v) => v.severity === 'error' && (v.weekNumber ?? 0) > c && onHistory(v, 0),
    ).length,
  };
}

/** True when a week of `after` holds less than {@link REPLAN_FIT_SHARE} of its running in `before`. */
function tooLight(before: TrainingPlan, after: TrainingPlan): boolean {
  const km = new Map(plannedWeekLoads(after).map((l) => [l.weekNumber, l.km]));
  return plannedWeekLoads(before).some(
    (l) => (km.get(l.weekNumber) ?? 0) < l.km * REPLAN_FIT_SHARE,
  );
}

/**
 * The progress of a re-planned plan: entries and overrides of kept days stay
 * byte for byte; those keyed to a regenerated day are dropped (they described
 * a session that no longer exists).
 */
export function replanProgress(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  regenerated: ReadonlySet<string>,
): PlanProgress | null {
  if (!progress || progress.planId !== plan.id) return progress;
  const keep = (key: string) => !regenerated.has(key.slice(0, 10));
  return {
    ...progress,
    entries: progress.entries.filter((e) => keep(e.key)),
    overrides: progress.overrides.filter((o) => keep(o.key)),
  };
}
