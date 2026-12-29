/**
 * Missed days, illness, breaks and low readiness (PLAN-033): defer or reduce
 * the plan, never add load.
 *
 * - {@link detectGap} finds the break the athlete is returning from (days with
 *   no training that held a missed session), and its band.
 * - {@link adaptForGap} carries on (1-2 days), resumes at 80% (3-6 days), or
 *   re-plans through `replan` (PLAN-031) with the DRF4 Table 9.1 VDOT factor
 *   and the Table 9.2 return loads (7+ days).
 * - {@link adaptForIllness} applies the "neck check" after the safety layer:
 *   a cardiac red flag halts with no plan.
 * - {@link applyReadinessToPlan} swaps a quality session for easy running on a
 *   low-readiness day and defers it 1-2 days when spacing allows; never in the
 *   taper, never an upgrade.
 *
 * Every function returns the adapted plan with its `reasons` and the per-day
 * `changes`. Days before `asOf`, and days with a session the athlete ran, are
 * history and are never changed. Missed load is never added back: no week
 * holds more distance, load (TSS) or quality sessions than the plan it
 * replaces planned for it, counting past days as actually run
 * ({@link effectiveWeekLoads}). Pure and deterministic.
 */
import type {
  DailyLoad,
  GuardrailViolation,
  PlanDay,
  PlanProgress,
  PlanProgressEntry,
  PlanValidation,
  PlanWeek,
  Readiness,
  TrainingPlan,
  WorkoutSuggestion,
} from '@stride/schemas';
import { detrainingFactor, returnToRunPlan } from '../science/daniels-adjust';
import { addDays, daysBetween, isoWeekday, toDateKey } from '../science/dates';
import { predictRaceTimeSec } from '../science/vdot';
import type { VdotResolution } from '../science/vdot-resolver';
import {
  type CheckpointEvaluation,
  type CheckpointFlag,
  type CheckpointResolution,
  checkpointVdot,
  evaluateCheckpoint,
} from './checkpoints';
import { danielsWeekTotals } from './daniels-plan';
import {
  countedRuns,
  EXTRA_LONG_RUN_BREAK_DAYS,
  EXTRA_LONG_RUN_BREAK_RUNS,
  EXTRA_LONG_RUN_CHECK_DAYS,
  EXTRA_LONG_RUN_FRACTION,
  EXTRA_LONG_RUN_HISTORY_WEEKS,
  EXTRA_LONG_RUN_KEEP_MIN_M,
  EXTRA_LONG_RUN_MIN_DAYS_OUT,
  EXTRA_LONG_RUN_MIN_WEEKLY_KM,
  EXTRA_LONG_RUN_MISSED_SHARE,
  EXTRA_LONG_RUN_NEAR_RACE,
  EXTRA_LONG_RUN_REAL_SHARE,
  EXTRA_LONG_RUN_SHARE_DAYS,
  EXTRA_LONG_RUN_STOP,
  EXTRA_LONG_RUN_SYNC_DAYS,
  EXTRA_LONG_RUNS_PAUSED,
  lastDaysOff,
  waitAfterDaysOff,
} from './extra-long-runs';
import {
  type AcceptedFinding,
  cappedDurationSec,
  findingDay,
  isCappedSession,
  KEPT_HISTORY,
  LONG_RUN_MAX_FRACTION,
  MAX_WEEKLY_RAMP,
  type PlanGuardrailContext,
  repairPlan,
  validatePlan,
} from './guardrail';
import {
  CAP_RULES,
  CAP_TOLERANCE_M,
  capSessionDistance,
  easeWeeksAfterLongRuns,
  isExtraLongRunDay,
  isExtraLongRunWeek,
  LOAD_RULES,
  longRunLimits,
  type RecentRun,
  recoveryWeekOver,
  SINGLE_RUN_SPIKE_WINDOW_DAYS,
  sessionWorkVolume,
  singleRunLimitM,
  singleRunSpikes,
} from './guardrail-daniels';
import { EASY_FOR_NOW, NO_RUNNING_FOR_NOW } from './hold-words';
import { plannedIntensityLevel, planSessions, sessionKey, TYPE_LEVEL } from './matching';
import type { PlanHistoryRun } from './plan-inputs';
import { planAsShown } from './plan-shown';
import {
  carryPaceAnchors,
  makeSession,
  resolveRaceDistanceM,
  thresholdFromSession,
} from './planner';
import {
  planDayDate,
  REPLAN_JOIN_LOOKBACK_DAYS,
  REPLAN_REASON_MAX,
  ReplanError,
  type ReplanGap,
  type ReplanOptions,
  replan,
  TRIMMED_NOTE,
  untrimmedFor,
} from './replan';
import {
  classifyIllness,
  describesInjury,
  detectRedFlags,
  type IllnessKind,
  INJURY_REST_REASON,
} from './safety';

// ---------------------------------------------------------------------------
// Constants
// ---------------------------------------------------------------------------

/**
 * Engineering default: a break of up to this many days is "carry on" (no
 * make-up volume; one missed Q may be rescheduled). Bands anchored on Feely et
 * al. 2023 (Front Sports Act Living 4:1096124, n = 509,979 marathons) and
 * DRF4 ch. 9, Tables 9.1/9.2 (PLAN-002).
 */
export const GAP_CARRY_ON_MAX_DAYS = 2;
/** Engineering default (Feely et al. 2023; DRF4 ch. 9): up to this many days, resume at {@link GAP_RESUME_FRACTION}. */
export const GAP_RESUME_MAX_DAYS = 6;
/** Engineering default (Feely et al. 2023: 7-13-day disruptions cost about 4.25%): the short return band's last day. */
export const GAP_SHORT_RETURN_MAX_DAYS = 13;
/** Engineering default (Feely et al. 2023; DRF4 Table 9.2 halves to 28 days): the long return band's last day. */
export const GAP_LONG_RETURN_MAX_DAYS = 27;
/** Engineering default (Feely et al. 2023): after 3-6 days off, the return week runs at about 80% of the plan. */
export const GAP_RESUME_FRACTION = 0.8;
/** Engineering default (Feely et al. 2023): after 3-6 days off, the first days back are E only. */
export const GAP_RESUME_EASY_DAYS = 2;
/** Engineering default (Feely et al. 2023: about 4.25% for 7-13 days, rounded down): widen the race prediction by this many percent after 7+ days off. */
export const GAP_PREDICTION_WIDEN_PCT = 4;
/** Engineering default: after 28+ days off, recommend moving a race fewer than this many weeks away. */
export const GAP_MOVE_RACE_WEEKS = 8;
/** DRF4 ch. 9, Table 9.2: the longest break that returns in thirds (8 weeks); breaks are looked for this far back. */
export const GAP_LOOKBACK_DAYS = 56;
/** Engineering default (Daniels' 48 h between quality days, DRF4 ch. 10): a rescheduled Q keeps this many days from any other Q. */
export const Q_SPACING_DAYS = 2;
/** Engineering default: a session cut below this many minutes becomes rest rather than a token run. */
export const DISRUPTION_MIN_SESSION_MIN = 10;
/** Engineering default: targeted fix passes over an adapted plan (each only shrinks or eases a session). */
export const DISRUPTION_FIT_PASSES = 24;
/** Engineering default: a loading week made at least this much lighter (TSS) by a disruption becomes a recovery week. */
export const DISRUPTION_RECOVERY_WEEK_CUT = 0.1;
/** Engineering default: validate-and-repair passes over an adapted plan. */
export const DISRUPTION_REPAIR_PASSES = 4;

/** Clinical rule of thumb (the "neck check"; engineering default): a head cold runs E only, at most this many minutes. */
export const ILLNESS_ABOVE_NECK_MAX_MIN = 45;
/** Clinical rule of thumb (engineering default): a head cold keeps E only until symptom-free for this many days (24 h). */
export const ILLNESS_ABOVE_NECK_CLEAR_DAYS = 1;
/** Clinical rule of thumb (engineering default: the cautious end of 24-48 h): no running until symptom-free this many days. */
export const ILLNESS_SYSTEMIC_CLEAR_DAYS = 2;
/** Engineering default (cautious, not a clinical rule): each run on the easy days after a systemic illness is at most this many minutes. */
export const ILLNESS_SYSTEMIC_EASY_MAX_MIN = 45;
/** Clinical rule of thumb (engineering default): at least this many easy days after a systemic illness before any quality. */
export const ILLNESS_MIN_EASY_DAYS = 2;
/** Engineering default: without a symptom-free date, the illness rules cover this many days from today; check in again. */
export const ILLNESS_RECHECK_DAYS = 2;

/** Engineering default (Vesterinen et al. 2016, Med Sci Sports Exerc 48:1347-54): one session is deferred at most this many times. */
export const READINESS_MAX_DEFERRALS = 2;
/** Engineering default (Vesterinen et al. 2016): a deferred session moves at most this many days forward. */
export const READINESS_DEFER_MAX_DAYS = 2;
/** Engineering default: this many low-readiness days in {@link READINESS_WINDOW_DAYS} turn the week into a deload. */
export const READINESS_OUT_OF_BAND_DAYS = 5;
/** Engineering default: the window {@link READINESS_OUT_OF_BAND_DAYS} counts over. */
export const READINESS_WINDOW_DAYS = 7;
/** Engineering default (cf. the planner's recovery-week factor): a readiness deload keeps this share of each remaining session. */
export const READINESS_DELOAD_FACTOR = 0.7;
/** Engineering default (as `enforceNextWorkoutReadiness`): a low-readiness swap is E of at most this many minutes. */
export const READINESS_EASY_MAX_MIN = 40;

// ---------------------------------------------------------------------------
// Types
// ---------------------------------------------------------------------------

/** What changed on one day, for the UI and the coach. */
export interface DisruptionChange {
  date: string;
  /** The day as planned, in short words (e.g. "Threshold session (60 min), 12.0 km"). */
  before: string;
  /** The day now. */
  after: string;
  reason: string;
}

/** The result every disruption function returns. */
export interface DisruptionResult {
  /** The adapted plan; null only when the safety layer halted (no plan). */
  plan: TrainingPlan | null;
  /** Why, in plain sentences, most important first. */
  reasons: string[];
  /** Per-day changes from `asOf` on. */
  changes: DisruptionChange[];
  /** True when the plan differs from the one given. */
  changed: boolean;
  /** True when a safety STOP halted coaching. */
  halted: boolean;
  /** Safety messages (the STOP referral when halted). */
  flags: string[];
  /** The adapted plan's guardrail result (null when halted). */
  validation: PlanValidation | null;
}

/** A break's band (PLAN-033). */
export type GapBand =
  'none' | 'carry_on' | 'resume' | 'return_short' | 'return_long' | 'regenerate';

/** The break the athlete is returning from. */
export interface TrainingGap {
  /** Whole days with no training, or no running ({@link detectRunningGap}); 0 = none. */
  days: number;
  band: GapBand;
  /** First and last day of the break (YYYY-MM-DD), null without one. */
  firstDay: string | null;
  lastDay: string | null;
  /** The break runs up to yesterday and there is no training today. */
  ongoing: boolean;
  /** Keys of the planned sessions missed (or skipped) in the break. */
  missedKeys: string[];
}

// ---------------------------------------------------------------------------
// Shared helpers
// ---------------------------------------------------------------------------

const RAN: ReadonlySet<PlanProgressEntry['status']> = new Set(['completed', 'partial']);
const MISSED: ReadonlySet<PlanProgressEntry['status']> = new Set(['missed', 'skipped']);

/** Entries of sessions the athlete ran, by key (only for this plan's progress). */
function ranEntries(plan: TrainingPlan, progress: PlanProgress | null) {
  const out = new Map<string, PlanProgressEntry>();
  if (!progress || progress.planId !== plan.id) return out;
  for (const e of progress.entries) if (RAN.has(e.status)) out.set(e.key, e);
  return out;
}

function sortedWeeks(plan: TrainingPlan): PlanWeek[] {
  return [...plan.weeks].sort((a, b) => a.weekNumber - b.weekNumber);
}

/** A running session that is not the race (the only sessions a disruption changes). */
function isRun(s: WorkoutSuggestion): boolean {
  return s.type !== 'rest' && s.type !== 'race' && s.type !== 'cross_training';
}

/** A planned Z2/Z3 session (M/T/I/R work), never the race. */
export function isQualitySession(s: WorkoutSuggestion): boolean {
  return isRun(s) && plannedIntensityLevel(s) >= 1;
}

/**
 * Any hard work, however little: a hard type, or M, T, I or R steps, which a long
 * warm-up and cool-down can hide from {@link isQualitySession}. A held day has
 * none of it. Strides do not count, in an easy run they stay.
 */
export function hasHardWork(s: WorkoutSuggestion): boolean {
  if (!isRun(s)) return false;
  if (isQualitySession(s) || TYPE_LEVEL[s.type] > 0) return true;
  return Object.values(sessionWorkVolume(s.steps ?? [])).some((w) => w.bouts > 0);
}

function minutesOf(s: WorkoutSuggestion): number {
  if (s.targetDurationSec !== undefined) return s.targetDurationSec / 60;
  if (s.targetDistanceM && s.targetPaceSecPerKm) {
    return ((s.targetDistanceM / 1000) * s.targetPaceSecPerKm) / 60;
  }
  return 0;
}

const ratio = (cap: number | undefined, value: number | undefined): number =>
  cap === undefined || value === undefined || value <= 0 ? 1 : cap / value;

/**
 * A `type` session of about `minutes`, paced from `prev`'s anchor, never more
 * distance, load or time than `fraction` of `prev`. Below
 * {@link DISRUPTION_MIN_SESSION_MIN} it is rest.
 */
function boundedSession(
  prev: WorkoutSuggestion,
  type: WorkoutSuggestion['type'],
  minutes: number,
  fraction: number,
  rationale: string,
): WorkoutSuggestion {
  const threshold = thresholdFromSession(prev);
  const date = prev.date;
  const make = (m: number) =>
    m < DISRUPTION_MIN_SESSION_MIN
      ? makeSession('rest', 0, threshold, { date, rationale })
      : carryPaceAnchors(
          prev,
          makeSession(type, m, threshold, {
            date,
            rationale,
            // A Daniels session's easy or recovery run takes the E pace (PLAN-028).
            ...(prev.vdot !== undefined ? { vdot: prev.vdot } : {}),
          }),
        );
  const maxDist = prev.targetDistanceM !== undefined ? prev.targetDistanceM * fraction : undefined;
  const maxTss = prev.targetTss !== undefined ? prev.targetTss * fraction : undefined;
  const maxSec =
    prev.targetDurationSec !== undefined ? prev.targetDurationSec * fraction : undefined;
  let m = Math.min(minutes, maxSec !== undefined ? maxSec / 60 : minutes);
  let s = make(m);
  for (let i = 0; i < 6 && s.type !== 'rest'; i++) {
    const r = Math.min(
      1,
      ratio(maxDist, s.targetDistanceM),
      ratio(maxTss, s.targetTss),
      ratio(maxSec, s.targetDurationSec),
    );
    if (r >= 1) return s;
    m = m * r - 0.05;
    s = make(m);
  }
  return s;
}

/** E running instead of `s`, at most `maxMin` minutes and `fraction` of its load. */
export function easyInstead(
  s: WorkoutSuggestion,
  rationale: string,
  maxMin = Number.POSITIVE_INFINITY,
  fraction = 1,
): WorkoutSuggestion {
  if (!isRun(s)) return s;
  return boundedSession(s, 'easy', Math.min(minutesOf(s), maxMin) * fraction, fraction, rationale);
}

/** {@link easyInstead} at `share`, no further than that share of `s`: easy running covers more than standing rests. */
function easyWithin(s: WorkoutSuggestion, rationale: string, share: number): WorkoutSuggestion {
  const easy = easyInstead(s, rationale, Number.POSITIVE_INFINITY, share);
  const most = (s.targetDistanceM ?? 0) * share;
  const far = easy.targetDistanceM ?? 0;
  return most > 0 && far > most * 1.01
    ? easyInstead(s, rationale, Number.POSITIVE_INFINITY, (share * most) / far)
    : easy;
}

/** `s` at `fraction` of its duration and load (structure dropped); unchanged at 1. */
function scaledSession(
  s: WorkoutSuggestion,
  fraction: number,
  rationale: string,
): WorkoutSuggestion {
  if (!isRun(s) || fraction >= 1) return s;
  // The rebuilt session has no steps, so its type alone sets its intensity: a
  // session easy by its steps (e.g. E with strides) stays easy.
  const type = isQualitySession(s) || TYPE_LEVEL[s.type] === 0 ? s.type : 'easy';
  return boundedSession(s, type, minutesOf(s) * fraction, fraction, rationale);
}

function restInstead(s: WorkoutSuggestion, rationale: string): WorkoutSuggestion {
  if (!isRun(s)) return s;
  return makeSession('rest', 0, thresholdFromSession(s), { date: s.date, rationale });
}

/** Short words for a day's sessions, e.g. "Threshold session (60 min), 12.0 km". */
export function describeDay(day: PlanDay | undefined): string {
  if (!day || day.sessions.length === 0) return 'Rest';
  return day.sessions
    .map((s) => {
      if (s.type === 'rest') return 'Rest';
      const km = s.targetDistanceM ? `, ${(s.targetDistanceM / 1000).toFixed(1)} km` : '';
      return `${s.title}${km}`;
    })
    .join(' + ');
}

/** The plan's days by date. */
function daysByDate(plan: TrainingPlan): Map<string, { week: PlanWeek; day: PlanDay }> {
  const out = new Map<string, { week: PlanWeek; day: PlanDay }>();
  for (const week of plan.weeks) {
    for (const day of week.days) out.set(planDayDate(plan, week, day), { week, day });
  }
  return out;
}

/** True when a day may change: on or after `asOf` and holding no session the athlete ran. */
function editable(
  date: string,
  day: PlanDay,
  asOf: string,
  ran: Map<string, PlanProgressEntry>,
): boolean {
  return date >= asOf && !day.sessions.some((_, i) => ran.has(sessionKey(date, i)));
}

/** Per-date session edits, with the reason for each. */
type Edits = Map<string, { sessions: WorkoutSuggestion[]; reason: string }>;

/** Apply `edits` to editable days; recompute the totals of every changed week. */
function applyEdits(
  plan: TrainingPlan,
  edits: Edits,
  asOf: string,
  ran: Map<string, PlanProgressEntry>,
  phaseOverride?: Map<number, PlanWeek['phase']>,
): TrainingPlan {
  return {
    ...plan,
    weeks: plan.weeks.map((week) => {
      let changed = false;
      const days = week.days.map((day) => {
        const date = planDayDate(plan, week, day);
        const e = edits.get(date);
        if (!e || !editable(date, day, asOf, ran)) return day;
        if (JSON.stringify(e.sessions) === JSON.stringify(day.sessions)) return day;
        changed = true;
        return { ...day, sessions: e.sessions };
      });
      const phase = phaseOverride?.get(week.weekNumber);
      if (!changed && phase === undefined) return week;
      const next = changed ? danielsWeekTotals({ ...week, days }) : week;
      return phase !== undefined ? { ...next, phase } : next;
    }),
  };
}

// ---------------------------------------------------------------------------
// Load accounting (the never-add-load property)
// ---------------------------------------------------------------------------

/** One week's load: distance, TSS and quality sessions (the race excluded). */
export interface WeekLoad {
  weekNumber: number;
  km: number;
  tss: number;
  quality: number;
}

function sessionLoad(s: WorkoutSuggestion, f: number) {
  if (!isRun(s)) return { km: 0, tss: 0, quality: 0 };
  return {
    km: ((s.targetDistanceM ?? 0) / 1000) * f,
    tss: (s.targetTss ?? 0) * f,
    quality: isQualitySession(s) ? 1 : 0,
  };
}

/** Each week's load as planned (every day counted as planned). */
export function plannedWeekLoads(plan: TrainingPlan): WeekLoad[] {
  return sortedWeeks(plan).map((w) => {
    const load = { weekNumber: w.weekNumber, km: 0, tss: 0, quality: 0 };
    for (const d of w.days) {
      for (const s of d.sessions) {
        const l = sessionLoad(s, 1);
        load.km += l.km;
        load.tss += l.tss;
        load.quality += l.quality;
      }
    }
    return load;
  });
}

/**
 * Each week's load with past days as actually run: a session before `asOf`
 * counts only when the athlete ran it, at most at its planned size (a partial
 * run at its actual share); days from `asOf` on count as planned. A missed
 * session is 0, so it can never be "made up" without showing here.
 */
export function effectiveWeekLoads(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
): WeekLoad[] {
  const at = toDateKey(asOf);
  const ran = ranEntries(plan, progress);
  return sortedWeeks(plan).map((w) => {
    const load = { weekNumber: w.weekNumber, km: 0, tss: 0, quality: 0 };
    for (const d of w.days) {
      const date = planDayDate(plan, w, d);
      d.sessions.forEach((s, i) => {
        let f = 1;
        if (date < at || ran.has(sessionKey(date, i))) {
          const e = ran.get(sessionKey(date, i));
          if (!e) return;
          const planned = s.targetDistanceM ?? 0;
          f =
            e.actualDistanceM !== undefined && planned > 0
              ? Math.min(1, e.actualDistanceM / planned)
              : 1;
        }
        const l = sessionLoad(s, f);
        load.km += l.km;
        load.tss += l.tss;
        load.quality += l.quality;
      });
    }
    return load;
  });
}

/** Tolerance for rounding in the load comparison (km, TSS). */
const LOAD_EPS = 0.01;

/**
 * Scale (and, past the planned quality count, ease) the editable days of any
 * week whose effective load is above `baseline`'s plan for it, so no week
 * ends up with more distance, TSS or quality than the plan it replaces.
 */
function capToBaseline(
  baseline: TrainingPlan,
  plan: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
): TrainingPlan {
  const ran = ranEntries(plan, progress);
  const before = new Map(plannedWeekLoads(baseline).map((l) => [l.weekNumber, l]));
  let out = plan;
  for (let pass = 0; pass < 3; pass++) {
    const after = effectiveWeekLoads(out, progress, asOf);
    const edits: Edits = new Map();
    for (const a of after) {
      const b = before.get(a.weekNumber);
      if (!b) continue;
      const week = out.weeks.find((w) => w.weekNumber === a.weekNumber) as PlanWeek;
      const free = week.days
        .map((day) => ({ day, date: planDayDate(out, week, day) }))
        .filter(({ day, date }) => editable(date, day, asOf, ran))
        .sort((x, y) => y.date.localeCompare(x.date));
      let extraQ = a.quality - b.quality;
      const sessionsOf = new Map(free.map(({ day, date }) => [date, [...day.sessions]]));
      for (const { date } of free) {
        const ss = sessionsOf.get(date) as WorkoutSuggestion[];
        for (let i = 0; i < ss.length && extraQ > 0; i++) {
          if (!isQualitySession(ss[i] as WorkoutSuggestion)) continue;
          ss[i] = easyInstead(
            ss[i] as WorkoutSuggestion,
            'Eased: the week keeps no more quality sessions than planned.',
          );
          extraQ--;
        }
      }
      let freeKm = 0;
      let freeTss = 0;
      for (const ss of sessionsOf.values()) {
        for (const s of ss) {
          const l = sessionLoad(s, 1);
          freeKm += l.km;
          freeTss += l.tss;
        }
      }
      const fixedKm = a.km - free.reduce((t, { day }) => t + dayKm(day), 0);
      const fixedTss = a.tss - free.reduce((t, { day }) => t + dayTss(day), 0);
      const f = Math.min(
        1,
        freeKm > 0 ? (b.km - fixedKm) / freeKm : 1,
        freeTss > 0 ? (b.tss - fixedTss) / freeTss : 1,
      );
      const scale = f < 1 - 1e-9 ? Math.max(0, f * 0.995) : 1;
      for (const [date, ss] of sessionsOf) {
        const next = ss.map((s) =>
          scale < 1
            ? scaledSession(s, scale, 'Reduced: the week keeps no more load than planned.')
            : s,
        );
        edits.set(date, { sessions: next, reason: 'capped to the planned week' });
      }
    }
    const next = applyEdits(out, edits, asOf, ran);
    if (next === out || JSON.stringify(next) === JSON.stringify(out)) break;
    out = next;
  }
  return out;
}

/** The running of `days`, metres. */
function runMetres(days: readonly PlanDay[]): number {
  return days.reduce((t, d) => t + dayKm(d) * 1000, 0);
}

function dayKm(day: PlanDay): number {
  return day.sessions.reduce((t, s) => t + sessionLoad(s, 1).km, 0);
}
function dayTss(day: PlanDay): number {
  return day.sessions.reduce((t, s) => t + sessionLoad(s, 1).tss, 0);
}
function dayQuality(day: PlanDay): number {
  return day.sessions.reduce((t, s) => t + sessionLoad(s, 1).quality, 0);
}

/** True when `after` carries no more load than `before` in any week (the property). */
export function neverAddsLoad(
  before: TrainingPlan,
  after: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
): boolean {
  const b = new Map(plannedWeekLoads(before).map((l) => [l.weekNumber, l]));
  return effectiveWeekLoads(after, progress, asOf).every((a) => {
    const p = b.get(a.weekNumber);
    if (!p) return false;
    return a.km <= p.km + LOAD_EPS && a.tss <= p.tss + LOAD_EPS && a.quality <= p.quality;
  });
}

// ---------------------------------------------------------------------------
// Validation and repair (guardrails on the adapted plan)
// ---------------------------------------------------------------------------

/** Every real run before `asOf`, the spike rule's baseline. */
function realRuns(runs: readonly PlanHistoryRun[] | undefined, asOf: string): RecentRun[] {
  const sports = new Set(['run', 'trail_run', 'treadmill_run']);
  return (runs ?? [])
    .filter((r) => r.distanceM > 0 && sports.has(r.sportType) && toDateKey(r.date) < asOf)
    .map((r) => ({
      date: toDateKey(r.date),
      distanceM: Math.round(r.distanceM),
      ...(r.race ? { race: true } : {}),
    }))
    .sort((a, b) => a.date.localeCompare(b.date) || a.distanceM - b.distanceM);
}

/** Margin under a share cap a fitted session aims for, so rounding cannot tip it back over. */
const FIT_MARGIN = 0.98;

/**
 * One round of targeted fixes for the errors an adaptation caused, each on an
 * editable day and each only shrinking or easing a session:
 * - a single-run spike: the run shrinks to its limit;
 * - a long run over its share of a lighter week (Daniels or the 45% rule):
 *   the longest run shrinks until it fits;
 * - a Daniels session cap, or Q spacing: the session becomes E;
 * - a ramp into a week after a lighter one: the week's editable runs scale
 *   down to the ramp cap (so the return rebuilds gradually);
 * - no rest day: the shortest editable run becomes rest.
 */
function fitPass(
  plan: TrainingPlan,
  errors: GuardrailViolation[],
  asOf: string,
  ran: Map<string, PlanProgressEntry>,
  ctx: PlanGuardrailContext,
): TrainingPlan {
  const weeks = sortedWeeks(plan);
  const edits: Edits = new Map();
  const free = (week: PlanWeek) =>
    week.days
      .map((day) => ({ day, date: planDayDate(plan, week, day) }))
      .filter(({ day, date }) => editable(date, day, asOf, ran));
  const sessionsAt = (date: string, day: PlanDay) => edits.get(date)?.sessions ?? day.sessions;
  const put = (date: string, sessions: WorkoutSuggestion[], reason: string) =>
    edits.set(date, { sessions, reason });
  const spikes = errors.some((e) => e.rule === LOAD_RULES.singleRunSpike)
    ? singleRunSpikes(plan, ctx)
    : [];

  for (const e of errors) {
    const week = weeks.find((w) => w.weekNumber === e.weekNumber);
    if (!week) continue;
    const at = /^Week \d+ day (\d)\b/.exec(e.message);
    const target = at ? week.days.find((d) => d.day === Number(at[1])) : undefined;
    const tDate = target ? planDayDate(plan, week, target) : undefined;
    const tFree = target && tDate !== undefined && editable(tDate, target, asOf, ran);

    if (e.rule === LOAD_RULES.singleRunSpike && target && tFree) {
      const spike = spikes.find((s) => s.weekNumber === week.weekNumber && s.day === target.day);
      if (!spike) continue;
      const ss = sessionsAt(tDate as string, target);
      put(
        tDate as string,
        ss.map((s) =>
          isRun(s) && (s.targetDistanceM ?? 0) > spike.limitM
            ? scaledSession(
                s,
                (spike.limitM / (s.targetDistanceM as number)) * FIT_MARGIN,
                'Shortened: within +10% of your longest run in the last 30 days.',
              )
            : s,
        ),
        'single-run spike',
      );
    } else if (e.rule === CAP_RULES.longCap && target && tFree) {
      const weekM = week.days.reduce((t, d) => t + dayKm(d) * 1000, 0);
      const ss = sessionsAt(tDate as string, target);
      put(
        tDate as string,
        ss.map((s) => {
          if (s.type !== 'long') return s;
          const d = s.targetDistanceM ?? 0;
          // L' <= p * (W - L + L'), p the cap share of the lighter week.
          const p =
            longRunLimits(weekM, isExtraLongRunDay(plan, week, target)).maxM / Math.max(1, weekM);
          const fit = ((p * (weekM - d)) / (1 - p)) * FIT_MARGIN;
          return d > 0 && fit < d
            ? scaledSession(s, fit / d, "Shortened: the long run's share of a lighter week.")
            : s;
        }),
        'long-run share',
      );
    } else if (e.rule === 'long_run_cap') {
      const days = free(week);
      let longest: { date: string; day: PlanDay; i: number; sec: number } | undefined;
      for (const { day, date } of days) {
        sessionsAt(date, day).forEach((s, i) => {
          const sec = isRun(s) ? (s.targetDurationSec ?? 0) : 0;
          if (!longest || sec > longest.sec) longest = { date, day, i, sec };
        });
      }
      if (!longest || longest.sec <= 0) continue;
      const total = week.days.reduce(
        (t, d) =>
          t +
          d.sessions
            .filter((s) => s.type !== 'race')
            .reduce((a, s) => a + (s.targetDurationSec ?? 0), 0),
        0,
      );
      const fit =
        ((LONG_RUN_MAX_FRACTION * (total - longest.sec)) / (1 - LONG_RUN_MAX_FRACTION)) *
        FIT_MARGIN;
      if (fit >= longest.sec) continue;
      const pick = longest;
      put(
        pick.date,
        sessionsAt(pick.date, pick.day).map((s, i) =>
          i === pick.i
            ? scaledSession(s, fit / pick.sec, "Shortened: the long run's share of a lighter week.")
            : s,
        ),
        'long-run share',
      );
    } else if (e.rule === 'ramp') {
      const idx = weeks.indexOf(week);
      const prev = weeks
        .slice(0, idx)
        .reverse()
        .find((w) => w.phase !== 'recovery' && w.phase !== 'taper');
      if (!prev) continue;
      const tss = (w: PlanWeek) => w.days.reduce((t, d) => t + dayTss(d), 0);
      const days = free(week);
      const freeTss = days.reduce((t, { day }) => t + dayTss(day), 0);
      const fixed = tss(week) - freeTss;
      const allowed = tss(prev) * MAX_WEEKLY_RAMP * FIT_MARGIN - fixed;
      if (freeTss <= 0 || allowed >= freeTss) continue;
      const f = Math.max(0, allowed / freeTss);
      for (const { day, date } of days) {
        put(
          date,
          sessionsAt(date, day).map((s) =>
            scaledSession(s, f, 'Reduced: the return to full training ramps up gradually.'),
          ),
          'ramp',
        );
      }
    } else if (e.rule === 'rest_minimum') {
      const runs = free(week)
        .filter(({ day }) => day.sessions.every((s) => s.type !== 'race'))
        .sort((a, b) => dayKm(a.day) - dayKm(b.day));
      const pick = runs[0];
      if (!pick) continue;
      put(
        pick.date,
        sessionsAt(pick.date, pick.day).map((s) => restInstead(s, 'Rest: at least one a week.')),
        'rest day',
      );
    } else if (target && tFree && (e.rule.startsWith('daniels.') || e.rule.startsWith('load.'))) {
      put(
        tDate as string,
        sessionsAt(tDate as string, target).map((s) =>
          isQualitySession(s) || s.type === 'long'
            ? easyInstead(s, 'Eased: within the guardrails of a lighter week.')
            : s,
        ),
        'guardrail',
      );
    }
  }
  const next = applyEdits(plan, edits, asOf, ran);
  return errors.some((e) => e.rule === CAP_RULES.longRecovery)
    ? easeAfterLongRuns(next, asOf, ran)
    : next;
}

/** `plan` with the easier week after each longer long run put back ({@link easeWeeksAfterLongRuns}), on the days still ahead. */
function easeAfterLongRuns(
  plan: TrainingPlan,
  asOf: string,
  ran: Map<string, PlanProgressEntry>,
): TrainingPlan {
  const { plan: eased, fixed } = easeWeeksAfterLongRuns(plan, (week, day) =>
    editable(planDayDate(plan, week, day), day, asOf, ran),
  );
  if (fixed.length === 0) return plan;
  const edits: Edits = new Map();
  for (const w of eased.weeks) {
    for (const d of w.days) {
      edits.set(planDayDate(eased, w, d), { sessions: d.sessions, reason: 'recovery week' });
    }
  }
  const marked = new Set(eased.weeks.filter((w) => w.extraLongRun).map((w) => w.weekNumber));
  const next = applyEdits(plan, edits, asOf, ran);
  return {
    ...next,
    weeks: next.weeks.map((w) => (marked.has(w.weekNumber) ? w : withoutLongRunMark(w))),
  };
}

/** `week` without its mark for a longer long run; the same object when it has none. */
function withoutLongRunMark(week: PlanWeek): PlanWeek {
  if (!week.extraLongRun) return week;
  const { extraLongRun: _mark, ...rest } = week;
  return rest;
}

/** Why a longer long run ahead goes back to the normal limits (#1219). */
export const EXTRA_LONG_RUN_MISSED =
  'Back to the normal limits: your last long runs were too short for a step to a longer one.';

/** Why a longer long run ahead goes back to the normal limits: too little real running (#1219). */
export const EXTRA_LONG_RUN_LOW_WEEKS =
  'Back to the normal limits: you ran less in the last 4 weeks than a longer long run needs.';

/** Why a longer long run ahead gets a little shorter (#1219). */
export const EXTRA_LONG_RUN_TRIMMED =
  'A little shorter, so the step from what you really ran lately stays small.';

/** The longest run of the 30 days before `date`: as really run before `asOf`, as planned after. */
function longestBefore(
  plan: TrainingPlan,
  real: readonly RecentRun[],
  asOf: string,
  date: string,
): number {
  const from = addDays(date, -SINGLE_RUN_SPIKE_WINDOW_DAYS);
  const planned = [...daysByDate(plan)]
    .filter(([d]) => d >= asOf)
    .flatMap(([d, { day }]) =>
      day.sessions.filter(isRun).map((s) => ({ date: d, distanceM: s.targetDistanceM ?? 0 })),
    );
  const seen = [...real, ...planned].filter((r) => r.date >= from && r.date < date);
  return Math.max(0, ...seen.map((r) => r.distanceM));
}

/** The day of `week` with its long run, when that is still ahead. */
function longAhead(
  plan: TrainingPlan,
  week: PlanWeek,
  asOf: string,
  ran: Map<string, PlanProgressEntry>,
): { day: PlanDay; date: string } | undefined {
  return week.days
    .map((day) => ({ day, date: planDayDate(plan, week, day) }))
    .find(
      ({ day, date }) =>
        day.sessions.some((s) => s.type === 'long') && editable(date, day, asOf, ran),
    );
}

/** The real runs before `asOf` that count for the option for longer long runs (#1219). */
function countedBefore(runs: readonly PlanHistoryRun[], asOf: string): RecentRun[] {
  return countedRuns(realRuns(runs, asOf), asOf);
}

/** The marked weeks of `plan` with their long run and its date, in order. */
function markedLongRuns(plan: TrainingPlan): { week: PlanWeek; day: PlanDay; date: string }[] {
  return sortedWeeks(plan).flatMap((week) => {
    const day = isExtraLongRunWeek(plan, week)
      ? week.days.find((d) => d.sessions.some((s) => s.type === 'long'))
      : undefined;
    return day ? [{ week, day, date: planDayDate(plan, week, day) }] : [];
  });
}

/** Whether the marked long run `long` was really missed: no run of its week came near it. */
function missedLongRun(
  plan: TrainingPlan,
  long: { week: PlanWeek; day: PlanDay },
  real: readonly RecentRun[],
): boolean {
  const dates = new Set(long.week.days.map((d) => planDayDate(plan, long.week, d)));
  const did = Math.max(0, ...real.filter((r) => dates.has(r.date)).map((r) => r.distanceM));
  return did < runMetres([long.day]) * EXTRA_LONG_RUN_MISSED_SHARE;
}

/** The mean real week of the 4 weeks before `asOf`, metres (#1219). `real` are the runs that count. */
function realWeekM(real: readonly RecentRun[], asOf: string): number {
  const from = addDays(asOf, -EXTRA_LONG_RUN_HISTORY_WEEKS * 7);
  const metres = real.filter((r) => r.date >= from).reduce((t, r) => t + r.distanceM, 0);
  return metres / EXTRA_LONG_RUN_HISTORY_WEEKS;
}

/** Whether `weekM` a week is enough real running to keep the longer long runs (#1219). */
const enoughForLongRuns = (weekM: number): boolean =>
  weekM >= EXTRA_LONG_RUN_MIN_WEEKLY_KM * 1000 * EXTRA_LONG_RUN_REAL_SHARE;

/** The same for a re-plan, from every run of the runner. */
function runsEnoughNow(runs: readonly PlanHistoryRun[], asOf: string): boolean {
  return enoughForLongRuns(realWeekM(countedBefore(runs, asOf), asOf));
}

/** Whether `missed` planned runs in `days` days off count as a break for the longer long runs (#1219). */
const isLongRunBreak = (missed: number, days: number): boolean =>
  missed >= EXTRA_LONG_RUN_BREAK_RUNS || days >= EXTRA_LONG_RUN_BREAK_DAYS;

/** The breaks that count ({@link isLongRunBreak}) and ended on `since` or later, from the history alone. */
function breaksOf(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  runs: readonly PlanHistoryRun[],
  asOf: string,
  since: string,
): TrainingGap[] {
  const loads = realRuns(runs, asOf).map((r) => ({ date: r.date, durationSec: 1 }));
  return gapsSince(progress, loads, asOf, toDateKey(plan.startDate)).filter(
    (g) => isLongRunBreak(g.missedKeys.length, g.days) && (g.lastDay ?? '') >= since,
  );
}

/**
 * Holds the longer long runs (#1219) still ahead to what the runner really did.
 *
 * - None stays less than {@link EXTRA_LONG_RUN_MIN_DAYS_OUT} days before the race.
 * - None stays up to the day the plan waits for (`longRunsNotUntil`), or 14 days
 *   after {@link EXTRA_LONG_RUN_BREAK_DAYS} days without a run. The runs of days
 *   off that are not over yet may still be on the watch: they count from
 *   {@link EXTRA_LONG_RUN_CHECK_DAYS} days before the next one, and take all away.
 * - A break ({@link isLongRunBreak}) since the last re-plan takes them away, also
 *   where nothing of it was saved.
 * - From {@link EXTRA_LONG_RUN_CHECK_DAYS} days before the next one, the real
 *   last 4 weeks must be enough ({@link enoughForLongRuns}). From the day before,
 *   the run is at most {@link EXTRA_LONG_RUN_FRACTION} of their mean week.
 * - A run more than 10% over what was really run is shortened to that and keeps
 *   its mark, and the ones after it are worked out from there. When the runner
 *   really missed the last marked run, or none ahead is still
 *   {@link EXTRA_LONG_RUN_KEEP_MIN_M} long, they go back to the normal limits.
 *
 * Only shortens; `plan` itself when nothing changes.
 */
function fitExtraLongRuns(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
  runs: readonly PlanHistoryRun[],
): { plan: TrainingPlan; reasons: Map<string, string>; why: string } {
  const far = dropLongRunsNearRace(plan, progress, asOf, runs);
  if (far.plan === plan) return fitFarLongRuns(plan, progress, asOf, runs);
  const rest = fitFarLongRuns(far.plan, progress, asOf, runs);
  return {
    plan: rest.plan,
    reasons: new Map([...far.reasons, ...rest.reasons]),
    why: rest.plan === far.plan ? EXTRA_LONG_RUN_NEAR_RACE : rest.why,
  };
}

/**
 * The longer long runs (#1219) still ahead that are too near the race go back to
 * the normal limits and lose their mark: the race moved, or the plan is from
 * before this rule. As {@link dropExtraLongRuns}.
 */
function dropLongRunsNearRace(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
  runs?: readonly PlanHistoryRun[],
): { plan: TrainingPlan; reasons: Map<string, string> } {
  const race = plan.goal.date ?? plan.endDate;
  const near = markedLongRuns(plan).some(
    (l) => l.date >= asOf && !isExtraLongRunDay(plan, l.week, l.day),
  );
  if (!race || !near) return { plan, reasons: new Map() };
  const from = addDays(toDateKey(race), 1 - EXTRA_LONG_RUN_MIN_DAYS_OUT);
  // Without any run known there is nothing to measure.
  const real = runs?.length ? runs : undefined;
  return dropExtraLongRuns(plan, progress, asOf, EXTRA_LONG_RUN_NEAR_RACE, real, from);
}

/** {@link fitExtraLongRuns} without the rule about the race. */
function fitFarLongRuns(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
  runs: readonly PlanHistoryRun[],
): { plan: TrainingPlan; reasons: Map<string, string>; why: string } {
  const yesterday = addDays(asOf, -1);
  const real = realRuns(runs, asOf);
  const ongoing = lastDaysOff(real, yesterday) === yesterday;
  const ran = ranEntries(plan, progress);
  const next = markedLongRuns(plan).find((l) => editable(l.date, l.day, asOf, ran));
  if (ongoing && next && daysBetween(asOf, next.date) <= EXTRA_LONG_RUN_CHECK_DAYS) {
    return {
      ...dropExtraLongRuns(plan, progress, asOf, EXTRA_LONG_RUNS_PAUSED, runs),
      why: EXTRA_LONG_RUNS_PAUSED,
    };
  }
  const daysOff = ongoing ? undefined : waitAfterDaysOff({ runs: real, to: yesterday });
  const until = [toDateKey(plan.longRunsNotUntil ?? ''), daysOff ?? ''].sort().at(-1) as string;
  const waited =
    until >= asOf
      ? dropExtraLongRuns(plan, progress, asOf, EXTRA_LONG_RUNS_PAUSED, runs, '', until)
      : { plan, reasons: new Map<string, string>() };
  // Without any run known there is nothing to measure.
  const fitted = runs.length > 0 ? fitToRuns(waited.plan, progress, asOf, runs) : null;
  if (waited.plan === plan) {
    return fitted ?? { ...waited, why: EXTRA_LONG_RUN_TRIMMED };
  }
  return {
    plan: fitted?.plan ?? waited.plan,
    reasons: new Map([...waited.reasons, ...(fitted?.reasons ?? [])]),
    why: EXTRA_LONG_RUNS_PAUSED,
  };
}

/** {@link fitExtraLongRuns} against the real runs. */
function fitToRuns(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
  runs: readonly PlanHistoryRun[],
): { plan: TrainingPlan; reasons: Map<string, string>; why: string } {
  const why = EXTRA_LONG_RUN_TRIMMED;
  const reasons = new Map<string, string>();
  const kept = { plan, reasons, why };
  const marked = markedLongRuns(plan);
  const ran = ranEntries(plan, progress);
  const ahead = marked.filter((l) => editable(l.date, l.day, asOf, ran));
  const next = ahead[0];
  if (!next) return kept;
  const drop = (reason: string, from?: string) => ({
    ...dropExtraLongRuns(plan, progress, asOf, reason, runs, from),
    why: reason,
  });
  const near = daysBetween(asOf, next.date) <= EXTRA_LONG_RUN_CHECK_DAYS;
  // The last days still change the mean, so it is taken as late as that.
  const close = daysBetween(asOf, next.date) <= EXTRA_LONG_RUN_SHARE_DAYS;
  const breaks = breaksOf(plan, progress, runs, asOf, toDateKey(plan.replannedFrom ?? ''));
  if (breaks.some((g) => near || !g.ongoing)) return drop(EXTRA_LONG_RUNS_PAUSED);

  const real = countedBefore(runs, asOf);
  const last = marked.filter((l) => l.date < asOf).at(-1);
  const missed = last !== undefined && missedLongRun(plan, last, real);
  // The run may still be on the watch.
  if (missed && !near && daysBetween(last.date, asOf) <= EXTRA_LONG_RUN_SYNC_DAYS) return kept;
  const weekM = realWeekM(real, asOf);
  if (near && !enoughForLongRuns(weekM)) return drop(EXTRA_LONG_RUN_LOW_WEEKS);

  let out = plan;
  let longestM = 0;
  for (const long of ahead) {
    const longM = runMetres([long.day]);
    const spikeM = singleRunLimitM(longestBefore(out, real, asOf, long.date));
    const limitM =
      close && long === next ? Math.min(spikeM, weekM * EXTRA_LONG_RUN_FRACTION) : spikeM;
    longestM = Math.max(longestM, Math.min(longM, limitM));
    if (longM <= limitM + CAP_TOLERANCE_M) continue;
    const sessions = long.day.sessions.map((s) =>
      s.type === 'long'
        ? { ...capSessionDistance(s, limitM), rationale: `${why} ${EXTRA_LONG_RUN_STOP}` }
        : s,
    );
    reasons.set(long.date, why);
    out = applyEdits(out, new Map([[long.date, { sessions, reason: why }]]), asOf, ran);
  }
  const [first] = reasons.keys();
  if (first === undefined) return kept;
  if (longestM < EXTRA_LONG_RUN_KEEP_MIN_M || missed) return drop(EXTRA_LONG_RUN_MISSED, first);
  return { plan: out, reasons, why };
}

/**
 * Takes the extra distance out of the longer long runs (#1219) still ahead:
 * each from the day `from` to `to` goes back to the normal limits of its week and
 * loses its mark. With `runs` it is also at most 10% longer than every run of
 * the 30 days before it, as really run and as still planned. Only shortens. Returns `plan`
 * itself when nothing changes, and the new reason of each changed day.
 */
function dropExtraLongRuns(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
  why: string = EXTRA_LONG_RUNS_PAUSED,
  runs?: readonly PlanHistoryRun[],
  from = '',
  to = '9999-12-31',
): { plan: TrainingPlan; reasons: Map<string, string> } {
  const reasons = new Map<string, string>();
  if (!plan.weeks.some((w) => isExtraLongRunWeek(plan, w))) return { plan, reasons };
  const ran = ranEntries(plan, progress);
  const real = realRuns(runs, asOf);
  let out = plan;
  for (const { weekNumber } of sortedWeeks(plan)) {
    const week = out.weeks.find((w) => w.weekNumber === weekNumber) as PlanWeek;
    if (!isExtraLongRunWeek(out, week)) continue;
    const unmark = (p: TrainingPlan): TrainingPlan => ({
      ...p,
      weeks: p.weeks.map((w) => (w.weekNumber === weekNumber ? withoutLongRunMark(w) : w)),
    });
    // Its long run is gone already, held back by pain for one.
    const gone = !week.days.some((d) => d.sessions.some((s) => s.type === 'long'));
    if (gone && week.days.some((d) => planDayDate(plan, week, d) >= asOf)) out = unmark(out);
    const long = longAhead(out, week, asOf, ran);
    if (!long || long.date < from || long.date > to) continue;
    const longM = runMetres([long.day]);
    const spikeM = runs
      ? singleRunLimitM(longestBefore(out, real, asOf, long.date))
      : Number.POSITIVE_INFINITY;
    const weekM = runMetres(week.days);
    const normal = longRunLimits(weekM);
    // L' <= p * (W - L + L'), as in fitPass.
    const p = normal.maxM / Math.max(1, weekM);
    const shareM = ((p * (weekM - longM)) / (1 - p)) * FIT_MARGIN;
    const shorter = (s: WorkoutSuggestion) => {
      const f = Math.min(
        shareM / Math.max(1, longM),
        (spikeM * FIT_MARGIN) / Math.max(1, longM),
        normal.maxSec / Math.max(1, s.targetDurationSec ?? 0),
      );
      return s.type === 'long' ? scaledSession(s, f, why) : s;
    };
    const sessions = long.day.sessions.map(shorter);
    if (sessions.some((s, i) => s !== long.day.sessions[i])) reasons.set(long.date, why);
    out = unmark(applyEdits(out, new Map([[long.date, { sessions, reason: why }]]), asOf, ran));
  }
  return { plan: out, reasons };
}

/**
 * Holds the longer long runs (#1219) to what was really run: a little shorter
 * after runs a little short, and back to the normal limits when the runner missed
 * long runs, without a break the other rules see.
 */
export function adaptForMissedLongRuns(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  opts: DisruptionOptions,
): DisruptionResult {
  const asOf = toDateKey(opts.asOf);
  if (!opts.runs?.length) return unchanged(plan);
  const less = fitExtraLongRuns(plan, progress, asOf, opts.runs);
  if (less.plan === plan) return unchanged(plan);
  return finish(plan, less.plan, progress, asOf, opts, [less.why], less.reasons);
}

/**
 * A loading week the adaptation made at least {@link DISRUPTION_RECOVERY_WEEK_CUT}
 * lighter becomes a `recovery` week (it is one: the athlete was off, ill or
 * not ready), so the next week's ramp is measured from the last full week
 * rather than from the lighter one. Taper weeks are left alone.
 */
function markLighterWeeks(baseline: TrainingPlan, plan: TrainingPlan): TrainingPlan {
  const tss = (w: PlanWeek) => w.days.reduce((t, d) => t + dayTss(d), 0);
  const before = new Map(baseline.weeks.map((w) => [w.weekNumber, tss(w)]));
  return {
    ...plan,
    weeks: plan.weeks.map((w) => {
      const b = before.get(w.weekNumber) ?? 0;
      if (w.phase === 'recovery' || w.phase === 'taper' || b <= 0) return w;
      return tss(w) < b * (1 - DISRUPTION_RECOVERY_WEEK_CUT) ? { ...w, phase: 'recovery' } : w;
    }),
  };
}

/** Whether a finding is only about days that are over or already run. */
function aboutHistory(
  p: TrainingPlan,
  v: GuardrailViolation,
  asOf: string,
  ran: ReturnType<typeof ranEntries>,
): boolean {
  if (v.weekNumber === undefined) return false;
  const week = p.weeks.find((w) => w.weekNumber === v.weekNumber);
  if (!week) return false;
  const kept = (d: PlanDay) => !editable(planDayDate(p, week, d), d, asOf, ran);
  if (week.days.every(kept)) return true;
  if (v.rule === CAP_RULES.longRecovery) return recoveryWeekOver(p, week, kept);
  const at = findingDay(v.message);
  if (at !== undefined) {
    const day = week.days.find((d) => d.day === at);
    return day !== undefined && kept(day);
  }
  if (v.rule === 'long_run_cap') {
    let longest: { sec: number; day: PlanDay } | undefined;
    for (const d of week.days) {
      for (const s of d.sessions) {
        const sec = s.type === 'rest' || s.type === 'race' ? 0 : (s.targetDurationSec ?? 0);
        if (!longest || sec > longest.sec) longest = { sec, day: d };
      }
    }
    return longest !== undefined && kept(longest.day);
  }
  return false;
}

/** The days a finding names, as `week.day`; empty for one about a whole week. */
function findingDays(v: GuardrailViolation): string[] {
  const named = [...v.message.matchAll(/week (\d+) day (\d)/gi)].map((m) => `${m[1]}.${m[2]}`);
  const pair = named.length === 0 ? /\((\d) & (\d)\)/.exec(v.message) : null;
  return pair ? [`${v.weekNumber}.${pair[1]}`, `${v.weekNumber}.${pair[2]}`] : named;
}

/** Which finding it is: its rule, week and days, not its numbers. */
export function findingKey(v: GuardrailViolation): string {
  return `${v.rule}|${v.weekNumber ?? ''}|${findingDays(v).join(',')}`;
}

/** The longest run (s) of a week among the days still ahead. */
function longestAheadSec(
  p: TrainingPlan,
  weekNumber: number,
  asOf: string,
  ran: ReturnType<typeof ranEntries>,
): number {
  const week = p.weeks.find((w) => w.weekNumber === weekNumber);
  const ahead = week?.days.filter((d) => editable(planDayDate(p, week, d), d, asOf, ran)) ?? [];
  return Math.max(
    0,
    ...ahead.flatMap((d) =>
      d.sessions.filter(isCappedSession).map((s) => s.targetDurationSec ?? 0),
    ),
  );
}

/** Whether a run still ahead is over the long-run share of its week by itself. */
function longRunAhead(
  p: TrainingPlan,
  weekNumber: number,
  asOf: string,
  ran: ReturnType<typeof ranEntries>,
): boolean {
  const week = p.weeks.find((w) => w.weekNumber === weekNumber);
  const total = week ? cappedDurationSec(week.days) : 0;
  return longestAheadSec(p, weekNumber, asOf, ran) > total * LONG_RUN_MAX_FRACTION;
}

/** Engineering default: the days before a moved race whose runs an easy run after it is held to. */
const SHARE_LAST_DAYS = 14;

const isEasyRun = (s: WorkoutSuggestion) => s.type === 'easy' || s.type === 'recovery';

/**
 * True when a finding is only that a run still ahead is too big a share of its
 * week, and that run is no longer than `saved`, the plan the athlete has, had it
 * on that day: the share broke because other days became rest, not by more running.
 * From the race day of `saved` on there is no such day. There an easy run counts that is
 * no longer than the longest one of its last {@link SHARE_LAST_DAYS} days before the race.
 */
function shareOfLess(
  saved: TrainingPlan,
  p: TrainingPlan,
  v: GuardrailViolation,
  asOf: string,
  ran: ReturnType<typeof ranEntries>,
): boolean {
  const week = p.weeks.find((w) => w.weekNumber === v.weekNumber);
  if (!week || (v.rule !== 'long_run_cap' && v.rule !== CAP_RULES.longCap)) return false;
  const at = findingDay(v.message);
  const longest = (d: PlanDay | undefined) =>
    Math.max(0, ...(d?.sessions ?? []).filter(isRun).map((s) => s.targetDurationSec ?? 0));
  const ahead = week.days
    .filter((d) => editable(planDayDate(p, week, d), d, asOf, ran))
    .filter((d) => at === undefined || d.day === at)
    .sort((a, b) => longest(b) - longest(a))[0];
  if (!ahead) return false;
  const date = planDayDate(p, week, ahead);
  const days = daysByDate(saved);
  const race = saved.goal.date === undefined ? undefined : toDateKey(saved.goal.date);
  if (race === undefined || date < race) {
    return longest(ahead) <= longest(days.get(date)?.day) + LOAD_EPS;
  }
  const easy = ahead.sessions.every((s) => !isRun(s) || (isEasyRun(s) && !hasHardWork(s)));
  const last = Array.from({ length: SHARE_LAST_DAYS }, (_, k) => addDays(race, -k - 1));
  return (
    easy && longest(ahead) <= Math.max(...last.map((d) => longest(days.get(d)?.day))) + LOAD_EPS
  );
}

/** Whether the days a finding is about carry no more than in `before`. */
function noHeavier(before: TrainingPlan, after: TrainingPlan, v: GuardrailViolation): boolean {
  const days = findingDays(v);
  const load = (p: TrainingPlan, weekNumber: number, day?: number) => {
    const found = (p.weeks.find((w) => w.weekNumber === weekNumber)?.days ?? []).filter(
      (d) => day === undefined || d.day === day,
    );
    const sum = (f: (d: PlanDay) => number) => found.reduce((t, d) => t + f(d), 0);
    return [sum(dayKm), sum(dayTss), sum(dayQuality)];
  };
  const spots =
    days.length > 0 ? days.map((d) => d.split('.').map(Number)) : [[v.weekNumber as number]];
  return spots.every(([week, day]) => {
    const was = load(before, week, day);
    return load(after, week, day).every((x, i) => x <= was[i] + LOAD_EPS);
  });
}

/**
 * What a store must accept to keep `plan` under `ctx`: findings about running
 * already done, and those `before` (the plan it was edited from) already had on
 * the same days, which now carry no more than they did. After a rebuild of
 * `rebuiltFrom`, also a share of the week broken by a run no longer than it was
 * there. Null when it breaks a limit in days still ahead, so it must not be saved.
 */
export function acceptedFindings(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
  ctx: PlanGuardrailContext,
  before?: TrainingPlan,
  rebuiltFrom?: TrainingPlan,
): AcceptedFinding[] | null {
  const today = toDateKey(asOf);
  const ran = ranEntries(plan, progress);
  // What an earlier edit had accepted never excuses this one.
  const fresh = { ...ctx, accepted: undefined };
  const errors = (p: TrainingPlan) =>
    validatePlan(p, fresh).violations.filter((v) => v.severity === 'error');
  const had = new Set(before ? errors(before).map(findingKey) : []);
  const excused = (v: GuardrailViolation, week: number): boolean => {
    if (rebuiltFrom && shareOfLess(rebuiltFrom, plan, v, today, ran)) return true;
    const known = before !== undefined && had.has(findingKey(v)) && noHeavier(before, plan, v);
    if (!known && !aboutHistory(plan, v, today, ran)) return false;
    // A long run already done must not hide one still ahead.
    if (v.rule !== 'long_run_cap' || !longRunAhead(plan, week, today, ran)) return true;
    return (
      before !== undefined &&
      longestAheadSec(plan, week, today, ran) <=
        longestAheadSec(before, week, today, ran) + LOAD_EPS
    );
  };
  const out: AcceptedFinding[] = [];
  for (const v of errors(plan)) {
    if (v.weekNumber === undefined || !excused(v, v.weekNumber)) return null;
    const day = findingDay(v.message);
    out.push({
      rule: v.rule,
      weekNumber: v.weekNumber,
      ...(day !== undefined ? { day } : {}),
    });
  }
  return out;
}

/**
 * Validate the adapted plan and repair what the adaptation caused. Repairs
 * only touch editable days and are only taken when they do not add load to
 * the day. A finding only about history (a week with no editable day, a
 * session finding on a kept day, a long-run share whose longest run is kept)
 * or one the plan (`known`) already had is reported as a warning: no
 * adaptation can change it. So is a share of the week broken by a run no longer
 * than it was in `saved`, when that is given.
 */
function finalize(
  baseline: TrainingPlan,
  adapted: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
  ctx: PlanGuardrailContext,
  known: TrainingPlan = baseline,
  saved?: TrainingPlan,
): { plan: TrainingPlan; validation: PlanValidation } {
  const ran = ranEntries(adapted, progress);
  let plan = markLighterWeeks(known, capToBaseline(baseline, adapted, progress, asOf));
  const already = new Set(
    validatePlan(known, ctx)
      .violations.filter((v) => v.severity === 'error')
      .map(findingKey),
  );
  const onHistory = (p: TrainingPlan, v: GuardrailViolation): boolean =>
    already.has(findingKey(v)) ||
    (saved !== undefined && shareOfLess(saved, p, v, asOf, ran)) ||
    (aboutHistory(p, v, asOf, ran) &&
      // A long run already done must not hide one still ahead: that one can be shortened.
      !(v.rule === 'long_run_cap' && longRunAhead(p, v.weekNumber as number, asOf, ran)));
  const actionable = (p: TrainingPlan) =>
    validatePlan(p, ctx).violations.filter((v) => v.severity === 'error' && !onHistory(p, v));

  // Targeted fixes first: each only shrinks or eases one editable session.
  for (let pass = 0; pass < DISRUPTION_FIT_PASSES; pass++) {
    const errors = actionable(plan);
    if (errors.length === 0) break;
    const next = fitPass(plan, errors, asOf, ran, ctx);
    if (JSON.stringify(next) === JSON.stringify(plan)) break;
    plan = next;
  }
  for (let pass = 0; pass < DISRUPTION_REPAIR_PASSES; pass++) {
    if (actionable(plan).length === 0) break;
    const current = plan;
    const repaired = repairPlan(plan, ctx, (w, d) =>
      editable(planDayDate(current, w, d), d, asOf, ran),
    ).plan;
    const fixed = new Map<string, PlanDay>();
    for (const w of repaired.weeks) {
      for (const d of w.days) fixed.set(planDayDate(repaired, w, d), d);
    }
    const edits: Edits = new Map();
    for (const w of plan.weeks) {
      for (const d of w.days) {
        const date = planDayDate(plan, w, d);
        const r = fixed.get(date);
        if (!r || !editable(date, d, asOf, ran)) continue;
        if (
          dayKm(r) <= dayKm(d) + 1e-9 &&
          dayTss(r) <= dayTss(d) + 1e-9 &&
          dayQuality(r) <= dayQuality(d)
        ) {
          edits.set(date, {
            sessions: r.sessions.map((s) => ({ ...s, date: s.date ?? date })),
            reason: 'guardrail repair',
          });
        }
      }
    }
    const next = applyEdits(plan, edits, asOf, ran);
    if (JSON.stringify(next) === JSON.stringify(plan)) break;
    plan = next;
  }
  const violations = validatePlan(plan, ctx).violations.map((v) =>
    v.severity === 'error' && onHistory(plan, v)
      ? { ...v, severity: 'warning' as const, message: `${v.message} ${KEPT_HISTORY}` }
      : v,
  );
  return {
    plan,
    validation: {
      valid: !violations.some((v) => v.severity === 'error'),
      violations,
      repaired: false,
    },
  };
}

/** The per-day changes between `before` and `after` from `asOf` on. */
function diffChanges(
  before: TrainingPlan,
  after: TrainingPlan,
  asOf: string,
  reasons: Map<string, string>,
  fallback: string,
): DisruptionChange[] {
  const b = daysByDate(before);
  // The names only: what counts as a change is read from the plans themselves.
  const [was, now] = [before, after].map((p) => daysByDate(planAsShown(p)));
  const out: DisruptionChange[] = [];
  for (const [date, { day }] of [...daysByDate(after).entries()].sort(([x], [y]) =>
    x.localeCompare(y),
  )) {
    if (date < asOf) continue;
    const old = b.get(date)?.day;
    if (JSON.stringify(old?.sessions) === JSON.stringify(day.sessions)) continue;
    out.push({
      date,
      before: describeDay(was.get(date)?.day),
      after: describeDay(now.get(date)?.day),
      reason: reasons.get(date) ?? fallback,
    });
  }
  return out;
}

/** Stamp a changed plan as a new revision (as `replan` does), unless `replan` already did. */
function stampRevision(
  original: TrainingPlan,
  plan: TrainingPlan,
  asOf: string,
  reason: string,
): TrainingPlan {
  if ((plan.revision ?? 1) > (original.revision ?? 1)) return plan;
  const start = toDateKey(plan.startDate);
  return {
    ...plan,
    revision: (original.revision ?? 1) + 1,
    replannedFrom: asOf < start ? start : asOf,
    replanReason: reason.slice(0, REPLAN_REASON_MAX),
  };
}

/** Common options: the reference day and, for the guardrails, the athlete's real runs. */
export interface DisruptionOptions {
  /** The reference instant (ISO or YYYY-MM-DD): days before its date are history. */
  asOf: string;
  /** Every real run (the single-run spike baseline of the guardrails). */
  runs?: readonly PlanHistoryRun[];
  /** The athlete's experience level, for the guardrails. */
  experienceLevel?: PlanGuardrailContext['experienceLevel'];
}

function guardCtx(opts: DisruptionOptions, asOf: string): PlanGuardrailContext {
  return {
    recentRuns: realRuns(opts.runs, asOf),
    ...(opts.experienceLevel ? { experienceLevel: opts.experienceLevel } : {}),
  };
}

function unchanged(plan: TrainingPlan, reasons: string[] = []): DisruptionResult {
  return {
    plan,
    reasons,
    changes: [],
    changed: false,
    halted: false,
    flags: [],
    validation: null,
  };
}

/**
 * Finish an adaptation: cap, validate, stamp, diff. With `backFrom`, one for a
 * break, an illness or an injury: the longer long runs still ahead go first (#1219).
 */
function finish(
  original: TrainingPlan,
  adapted: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
  opts: DisruptionOptions,
  reasons: string[],
  dayReasons: Map<string, string>,
  backFrom = false,
): DisruptionResult {
  if (backFrom) {
    const less = dropExtraLongRuns(adapted, progress, asOf);
    adapted = less.plan;
    for (const [date, why] of less.reasons) if (!dayReasons.has(date)) dayReasons.set(date, why);
    if (less.reasons.size > 0) reasons.push(EXTRA_LONG_RUNS_PAUSED);
  }
  const { plan, validation } = finalize(original, adapted, progress, asOf, guardCtx(opts, asOf));
  const changes = diffChanges(original, plan, asOf, dayReasons, reasons[0] ?? 'Adapted.');
  const phaseChanged = plan.weeks.some(
    (w, i) => w.phase !== (original.weeks[i] as PlanWeek | undefined)?.phase,
  );
  const changed = changes.length > 0 || phaseChanged || plan.revision !== original.revision;
  return {
    plan: changed ? stampRevision(original, plan, asOf, reasons[0] ?? 'Adapted.') : original,
    reasons,
    changes,
    changed,
    halted: false,
    flags: [],
    validation,
  };
}

// ---------------------------------------------------------------------------
// Gaps: missed consecutive days and breaks
// ---------------------------------------------------------------------------

/** The band of a break of `days` days. */
export function gapBand(days: number): GapBand {
  if (days <= 0) return 'none';
  if (days <= GAP_CARRY_ON_MAX_DAYS) return 'carry_on';
  if (days <= GAP_RESUME_MAX_DAYS) return 'resume';
  if (days <= GAP_SHORT_RETURN_MAX_DAYS) return 'return_short';
  if (days <= GAP_LONG_RETURN_MAX_DAYS) return 'return_long';
  return 'regenerate';
}

/**
 * How many days from the first day back a break still shapes the plan: a
 * week for up to 6 days off, else the DRF4 Table 9.2 return period.
 */
export function gapReturnDays(days: number): number {
  if (days <= GAP_RESUME_MAX_DAYS) return 7;
  return returnToRunPlan(days, 0).returnDays;
}

const NO_GAP: TrainingGap = {
  days: 0,
  band: 'none',
  firstDay: null,
  lastDay: null,
  ongoing: false,
  missedKeys: [],
};

/**
 * The break the athlete is returning from as of `asOf` (PLAN-033): a run of
 * whole days with no logged training (`dailyLoads` with time, or a session
 * marked done in `progress`) that held at least one missed or skipped planned
 * session. Today is not over, so it is never part of a break. Of the breaks
 * in the last {@link GAP_LOOKBACK_DAYS} days whose return period
 * ({@link gapReturnDays}) still covers `asOf`, the longest wins (the latest on
 * a tie). Planned rest days alone are never a break.
 */
export function detectGap(
  progress: PlanProgress | null,
  dailyLoads: ReadonlyArray<Pick<DailyLoad, 'date' | 'durationSec'>>,
  asOf: string,
): TrainingGap {
  return relevantGaps(progress, dailyLoads, asOf)[0] ?? NO_GAP;
}

/** Every break since `since`, the longest first (the latest on a tie). */
function gapsSince(
  progress: PlanProgress | null,
  dailyLoads: ReadonlyArray<Pick<DailyLoad, 'date' | 'durationSec'>>,
  asOf: string,
  since: string,
): TrainingGap[] {
  const today = toDateKey(asOf);
  const active = new Set<string>();
  for (const d of dailyLoads) if (d.durationSec > 0) active.add(toDateKey(d.date));
  const missed = new Map<string, string[]>();
  for (const e of progress?.entries ?? []) {
    const date = toDateKey(e.date);
    if (RAN.has(e.status)) active.add(date);
    else if (MISSED.has(e.status) && date < today) {
      missed.set(date, [...(missed.get(date) ?? []), e.key]);
    }
  }
  const known = [...active, ...missed.keys()].sort();
  if (known.length === 0) return [];
  const first = [known[0] as string, since].sort().at(-1) as string;

  const gaps: TrainingGap[] = [];
  let runStart: string | null = null;
  const close = (lastDay: string) => {
    if (runStart === null) return;
    const keys: string[] = [];
    for (let k = runStart; k <= lastDay; k = addDays(k, 1)) keys.push(...(missed.get(k) ?? []));
    const days = daysBetween(runStart, lastDay) + 1;
    if (keys.length > 0) {
      gaps.push({
        days,
        band: gapBand(days),
        firstDay: runStart,
        lastDay,
        ongoing: lastDay === addDays(today, -1) && !active.has(today),
        missedKeys: keys.sort(),
      });
    }
    runStart = null;
  };
  for (let k = first; k < today; k = addDays(k, 1)) {
    if (active.has(k)) close(addDays(k, -1));
    else if (runStart === null) runStart = k;
  }
  close(addDays(today, -1));

  return gaps.sort(
    (a, b) => b.days - a.days || (b.lastDay as string).localeCompare(a.lastDay as string),
  );
}

/** The breaks whose return period still covers `asOf`, in the same order. */
function relevantGaps(
  progress: PlanProgress | null,
  dailyLoads: ReadonlyArray<Pick<DailyLoad, 'date' | 'durationSec'>>,
  asOf: string,
  since: string = addDays(toDateKey(asOf), -GAP_LOOKBACK_DAYS),
): TrainingGap[] {
  return gapsSince(progress, dailyLoads, asOf, since).filter(
    (g) => daysBetween(g.lastDay as string, toDateKey(asOf)) <= gapReturnDays(g.days),
  );
}

/** The sports that end a break from running. */
const RUNNING: ReadonlySet<string> = new Set(['run', 'trail_run', 'treadmill_run']);

/**
 * True while the return days of a break from running still cover `asOf`, or the break is still going on. A re-plan close to
 * the race asks this itself, so that no caller has to say so. Read as {@link detectGap} reads a break, from the runs alone,
 * and a planned run that `progress` says nothing about counts as missed. Up to {@link GAP_CARRY_ON_MAX_DAYS} days off carry
 * on with the plan. Without runs, or without the progress of `plan`, nobody knows, and that counts as a break.
 */
export function onReturnFromBreak(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  runs: readonly PlanHistoryRun[],
  asOf: string,
): boolean {
  const today = toDateKey(asOf);
  const loads = runs
    .filter((r) => r.distanceM > 0 && RUNNING.has(r.sportType) && toDateKey(r.date) <= today)
    .map((r) => ({ date: r.date, durationSec: 1 }));
  if (!progress || progress.planId !== plan.id || loads.length === 0) return true;
  const told = new Set(progress.entries.map((e) => e.key));
  const untold = planSessions(plan)
    .filter((s) => s.date < today && isRun(s.session) && !told.has(s.key))
    .map(({ key, date, index }) => ({
      key,
      date,
      index,
      status: 'missed' as const,
      source: 'matcher' as const,
    }));
  const known = { ...progress, entries: [...progress.entries, ...untold] };
  // The whole plan: the return from a very long break is longer than the lookback.
  return relevantGaps(known, loads, today, '').some((g) => g.days > GAP_CARRY_ON_MAX_DAYS);
}

/** True when two breaks share a day. */
function overlaps(a: TrainingGap, b: TrainingGap): boolean {
  if (a.firstDay === null || a.lastDay === null || b.firstDay === null || b.lastDay === null)
    return false;
  return a.firstDay <= b.lastDay && b.firstDay <= a.lastDay;
}

/**
 * {@link detectGap} for the plan's return rules: rides and other sports in place of runs are a break from running
 * (RVP-051), because legs get used to running by running. `runningLoads` are the days with a run; without them every
 * training day counts.
 *
 * It may only ease the plan. So a break that only shows without the other sports has to be long enough to cut running
 * back (over {@link GAP_CARRY_ON_MAX_DAYS} days): the shorter "carry on" can move a missed quality session, and the
 * athlete did train.
 *
 * A ride does not end the break: while the athlete has not run since, the break is `ongoing`, so whoever saves the
 * adapted plan waits for the first run and eases one break once.
 */
export function detectRunningGap(
  progress: PlanProgress | null,
  dailyLoads: ReadonlyArray<Pick<DailyLoad, 'date' | 'durationSec'>>,
  runningLoads: ReadonlyArray<Pick<DailyLoad, 'date' | 'durationSec'>> | undefined,
  asOf: string,
): TrainingGap {
  const any = detectGap(progress, dailyLoads, asOf);
  if (!runningLoads) return any;
  const breaks = relevantGaps(progress, runningLoads, asOf);
  const running = breaks[0] ?? NO_GAP;
  if (running.days > Math.max(any.days, GAP_CARRY_ON_MAX_DAYS)) return running;
  return breaks.some((g) => g.ongoing && overlaps(g, any)) ? { ...any, ongoing: true } : any;
}

/**
 * True while the easy-only days after a break of 3 days or more ({@link heldAfterGap}) are not over, or the break
 * itself is not. After 3-6 days off those are 2 days, not the whole lighter week: a runner who misses the same days
 * every week would never get a raise, not even from a race. A VDOT raise rebuilds the rest of the plan, so it waits
 * until the easier days are done. Nothing is dropped, a raise is worked out again at the next sync. The whole plan is
 * looked at, not only {@link GAP_LOOKBACK_DAYS} days: the return from a very long break is longer than that.
 * `runningLoads` are the days with a run.
 */
export function raiseWaitsForReturn(
  progress: PlanProgress | null,
  runningLoads: ReadonlyArray<Pick<DailyLoad, 'date' | 'durationSec'>>,
  asOf: string,
): boolean {
  const today = toDateKey(asOf);
  return relevantGaps(progress, runningLoads, asOf, '').some(
    (g) => (heldAfterGap(g)?.to ?? '') >= today,
  );
}

/**
 * A break of 7 days or more in the last {@link REPLAN_JOIN_LOOKBACK_DAYS} days, for the re-plan of a raise: the rebuilt
 * days then start from what was run lately, never from the floor of a new plan, as the re-plan for the break itself did.
 * The VDOT of the raise is taken as it is, and the runner is no longer returning (`raise`).
 */
export function breakBeforeRaise(
  progress: PlanProgress | null,
  runningLoads: ReadonlyArray<Pick<DailyLoad, 'date' | 'durationSec'>>,
  asOf: string,
): ReplanGap | undefined {
  const since = addDays(toDateKey(asOf), -REPLAN_JOIN_LOOKBACK_DAYS);
  const days = gapsSince(progress, runningLoads, asOf, since)[0]?.days ?? 0;
  return days > GAP_RESUME_MAX_DAYS ? { days, vdotFactor: 1, raise: true } : undefined;
}

/** What {@link adaptForGap} needs beyond the plan: the `replan` inputs for 7+ days off. */
export interface GapOptions extends DisruptionOptions {
  /** The athlete's profile (the VDOT fallbacks of the re-plan). */
  profile: ReplanOptions['profile'];
  /**
   * The resolved current VDOT. When its `adjustments` already hold an applied
   * detraining factor (`resolveCurrentVdot`), it is not applied twice: for a
   * break at least this long nothing is left to apply, and for a shorter one
   * (a ride ended the rest, not the break from running) only the difference is.
   */
  currentVdot?:
    | (Pick<VdotResolution, 'vdot' | 'source'> & Partial<Pick<VdotResolution, 'adjustments'>>)
    | null;
  trainingVdot?: number | null;
  /** The re-plan's guardrail context (CTL seed on the day before the current week). */
  athleteContext?: ReplanOptions['athleteContext'];
  /** Leg-based aerobic cross-training during the break (DRF4 Table 9.1 FVDOT-2). */
  crossTraining?: boolean;
  /** The weekly km before the break; default: the mean of the 4 weeks before it. */
  preBreakWeeklyKm?: number;
  /** As `ReplanOptions.easedUntil` (#1219). */
  easedUntil?: string;
  /**
   * Days an illness rests or eases ({@link illnessHeld}): a missed session never
   * moves onto them, and a re-plan gives none of them more than the plan had.
   */
  held?: readonly HeldDays[];
}

/** {@link adaptForGap}'s result: the adapted plan plus what the break did to fitness. */
export interface GapAdaptation extends DisruptionResult {
  gap: TrainingGap;
  /** The DRF4 Table 9.1 VDOT factor (7+ days off), else null. */
  vdot: {
    /** For the whole break, from the VDOT before it. */
    factor: number;
    /** The current VDOT: part of the factor may already be taken off it (`adjustments`), and only the rest is applied. */
    before: number | null;
    after: number | null;
    /** The resolver had already applied it (so the re-plan did not again). */
    alreadyApplied: boolean;
  } | null;
  /** How much to widen the race prediction band, % (7+ days off), else 0. */
  predictionWidenPct: number;
  /** A slower goal time to offer (14+ days off, when the goal is now out of reach). */
  suggestedGoalSec?: number;
  /** 28+ days off: recommend moving the race when it is fewer than 8 weeks away. */
  moveRace?: { daysToRace: number; recommended: boolean };
  /** The DRF4 Table 9.2 weekly km limits of the return (7+ days off). */
  returnPlan?: ReturnType<typeof returnToRunPlan>;
  /** The plan with its first days as rebuilt, before they were cut (#1323); see `ReplanResult.untrimmed`. */
  untrimmed?: TrainingPlan;
}

function preBreakKm(gap: TrainingGap, opts: GapOptions, plan: TrainingPlan): number {
  if (opts.preBreakWeeklyKm !== undefined && opts.preBreakWeeklyKm >= 0)
    return opts.preBreakWeeklyKm;
  const start = gap.firstDay as string;
  const from = addDays(start, -28);
  const km =
    (opts.runs ?? [])
      .filter((r) => {
        const d = toDateKey(r.date);
        return d >= from && d < start;
      })
      .reduce((t, r) => t + r.distanceM, 0) / 4000;
  if (km > 0) return km;
  const loads = plannedWeekLoads(plan);
  return loads.length ? Math.max(...loads.map((l) => l.km)) : 0;
}

/**
 * Adapt the plan for a break (PLAN-033). Never moves missed volume forward.
 *
 * - **1-2 days:** carry on. One missed Z2/Z3 session is rescheduled onto a
 *   later E day of the same week when 48 h spacing to every other Q holds
 *   and no hold covers the day; it replaces that E day, so the week runs less
 *   than planned.
 * - **3-6 days:** the first week back runs at {@link GAP_RESUME_FRACTION} of
 *   the plan, E only for the first {@link GAP_RESUME_EASY_DAYS} days.
 * - **7-27 days:** re-plan (`replan`) at VDOT x `detrainingFactor` (DRF4 Table
 *   9.1), then hold the return period to the Table 9.2 loads, E only; widen
 *   the race prediction by {@link GAP_PREDICTION_WIDEN_PCT}%; from 14 days,
 *   offer a slower goal when it is out of reach.
 * - **28+ days:** the same from current fitness, and recommend moving a race
 *   fewer than {@link GAP_MOVE_RACE_WEEKS} weeks away.
 *
 * The single-run spike rule (PLAN-013) governs every returning long run through
 * the guardrails. A failing re-plan falls back to capping the existing plan.
 * On a day an illness holds (`opts.held`) the re-plan keeps at most what the
 * plan had: rest stays rest, and no run gets longer or harder.
 */
export function adaptForGap(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  gap: TrainingGap,
  opts: GapOptions,
): GapAdaptation {
  const asOf = toDateKey(opts.asOf);
  const base = { gap, vdot: null, predictionWidenPct: 0 };
  if (gap.band === 'none' || gap.lastDay === null) return { ...unchanged(plan), ...base };
  const ran = ranEntries(plan, progress);
  const back = addDays(gap.lastDay, 1);
  const days = new Map(daysByDate(plan));
  const edits: Edits = new Map();
  const dayReasons = new Map<string, string>();
  const missedWords = `${gap.days} day${gap.days === 1 ? '' : 's'} without running (${gap.firstDay} to ${gap.lastDay})`;
  const reasons: string[] = [];
  const counts = isLongRunBreak(gap.missedKeys.length, gap.days);
  // An app saves one change a day, so the longer long runs (#1219) are fitted here too, or go after a break that counts.
  const finishFitted = (eased: TrainingPlan) => {
    if (counts || !opts.runs?.length) {
      return finish(plan, eased, progress, asOf, opts, reasons, dayReasons, counts);
    }
    const less = fitExtraLongRuns(eased, progress, asOf, opts.runs);
    if (less.plan !== eased) reasons.push(less.why);
    for (const [date, why] of less.reasons) dayReasons.set(date, why);
    return finish(plan, less.plan, progress, asOf, opts, reasons, dayReasons);
  };

  if (gap.band === 'carry_on') {
    reasons.push(`${missedWords}: carry on with the plan. Missed volume is not made up.`);
    const moved = rescheduleMissedQ(plan, gap, asOf, ran, opts.held);
    if (moved) {
      edits.set(moved.to, { sessions: moved.sessions, reason: moved.reason });
      dayReasons.set(moved.to, moved.reason);
      reasons.push(moved.reason);
    }
    const adapted = applyEdits(plan, edits, asOf, ran);
    return { ...finishFitted(adapted), ...base };
  }

  if (gap.band === 'resume') {
    reasons.push(
      `${missedWords}: the first week back runs at about ${Math.round(GAP_RESUME_FRACTION * 100)}% of the plan, easy only for the first ${GAP_RESUME_EASY_DAYS} days. Missed volume is not made up.`,
    );
    const end = addDays(back, 6);
    for (const [date, { day }] of days) {
      if (date < back || date > end || !editable(date, day, asOf, ran)) continue;
      const easyOnly = date < addDays(back, GAP_RESUME_EASY_DAYS);
      const why = easyOnly
        ? `Back after ${gap.days} days off: easy running only for the first ${GAP_RESUME_EASY_DAYS} days.`
        : `Back after ${gap.days} days off: ${Math.round(GAP_RESUME_FRACTION * 100)}% of the planned session.`;
      edits.set(date, {
        sessions: day.sessions.map((s) =>
          easyOnly
            ? easyInstead(s, why, Number.POSITIVE_INFINITY, GAP_RESUME_FRACTION)
            : scaledSession(s, GAP_RESUME_FRACTION, why),
        ),
        reason: why,
      });
      dayReasons.set(date, why);
    }
    const adapted = applyEdits(plan, edits, asOf, ran);
    return { ...finishFitted(adapted), ...base };
  }

  // 7+ days: the DRF4 Table 9.1 factor and a re-plan from current fitness.
  const factor = detrainingFactor(gap.days, { crossTraining: opts.crossTraining });
  const before = opts.currentVdot?.vdot ?? null;
  const applied = (opts.currentVdot?.adjustments ?? []).find(
    (a) => a.kind === 'detraining' && a.applied,
  );
  const alreadyApplied = applied !== undefined && (applied.gapDays ?? 0) >= gap.days;
  const remaining = alreadyApplied ? 1 : Math.min(1, factor / (applied?.factor ?? 1));
  const after =
    before === null ? null : alreadyApplied ? before : Number((before * remaining).toFixed(1));
  reasons.push(
    `${missedWords}: re-planned from your current fitness${
      after !== null && !alreadyApplied && factor < 1
        ? ` at VDOT ${after} (x ${factor}${remaining === factor ? '' : ' from your VDOT before the break'}, DRF4 Table 9.1)`
        : ''
    }. Missed volume is not made up.`,
  );
  let rebuilt = plan;
  let uncut: TrainingPlan | undefined;
  const notRebuilt = (why: string) =>
    reasons.push(
      `The rest of the plan could not be rebuilt${why}, so the existing plan is held to the return loads instead.`,
    );
  const easedUntil = [opts.easedUntil ?? '', ...(opts.held ?? []).map((h) => h.to)].sort().at(-1);
  try {
    const r = replan(plan, progress, {
      asOf,
      reason: reasons[0],
      profile: opts.profile,
      runs: opts.runs ?? [],
      currentVdot: opts.currentVdot ?? null,
      trainingVdot: opts.trainingVdot ?? null,
      ...(opts.athleteContext ? { athleteContext: opts.athleteContext } : {}),
      gap: { days: gap.days, vdotFactor: remaining },
      ...(easedUntil ? { easedUntil } : {}),
    });
    rebuilt = r.plan;
    uncut = r.untrimmed;
    if (r.savedPlanEased) notRebuilt('');
  } catch (err) {
    if (!(err instanceof ReplanError)) throw err;
    notRebuilt(` (${err.code})`);
  }

  // DRF4 Table 9.2: the return period, E only, at a share of the pre-break week.
  const pre = preBreakKm(gap, opts, plan);
  const rtr = returnToRunPlan(gap.days, pre);
  reasons.push(
    `Return (DRF4 Table 9.2): ${rtr.phases
      .map(
        (p) =>
          `${p.days} days at ${Math.round(p.loadFraction * 100)}% (about ${p.weeklyKm.toFixed(0)} km/week)`,
      )
      .join(', then ')}, easy running only.`,
  );
  const rebuiltDays = daysByDate(rebuilt);
  // The share is of the rebuilt 7 days, not of the saved week: those are already lighter.
  const kmOf7 = (first: string) =>
    [0, 1, 2, 3, 4, 5, 6].reduce((t, k) => {
      const at = rebuiltDays.get(addDays(first, k));
      return t + (at ? dayKm(at.day) : 0);
    }, 0);
  for (let i = 0; i < rtr.returnDays; i++) {
    const date = addDays(back, i);
    const at = rebuiltDays.get(date);
    if (!at || !editable(date, at.day, asOf, ran)) continue;
    const frac = rtr.dailyLoadFractions[i] as number;
    const weekKm = kmOf7(addDays(asOf, Math.floor(daysBetween(asOf, date) / 7) * 7));
    const phase = rtr.phases.find((p) => i + 1 >= p.startDay && i + 1 < p.startDay + p.days);
    const allowed = phase ? phase.weeklyKm : frac * pre;
    const share = weekKm > 0 ? Math.min(1, allowed / weekKm) : 1;
    const why = `Day ${i + 1} of the return from ${gap.days} days off: easy running at ${Math.round(frac * 100)}% of your pre-break volume (DRF4 Table 9.2).`;
    edits.set(date, {
      sessions: at.day.sessions.map((s) => easyWithin(s, why, share)),
      reason: why,
    });
    dayReasons.set(date, why);
  }
  for (const [date, { day }] of rebuiltDays) {
    if (!isIn(opts.held, date) || !editable(date, day, asOf, ran)) continue;
    const sessions = edits.get(date)?.sessions ?? day.sessions;
    const kept = atMostPlanned(sessions, days.get(date)?.day.sessions ?? []);
    if (kept === sessions) continue;
    edits.set(date, { sessions: kept, reason: NO_MORE_THAN_PLANNED });
    dayReasons.set(date, NO_MORE_THAN_PLANNED);
  }
  const ranRebuilt = ranEntries(rebuilt, progress);
  let adapted = applyEdits(rebuilt, edits, asOf, ranRebuilt);
  // Keep the replan's own reasons on the regenerated days.
  for (const c of diffChanges(plan, adapted, asOf, new Map(), '')) {
    if (!dayReasons.has(c.date)) dayReasons.set(c.date, reasons[0] as string);
  }

  const out: GapAdaptation = {
    ...finish(plan, adapted, progress, asOf, opts, reasons, dayReasons, true),
    gap,
    vdot: { factor, before, after, alreadyApplied },
    predictionWidenPct: GAP_PREDICTION_WIDEN_PCT,
    returnPlan: rtr,
  };
  // The return already holds its own days: only the others that were cut are told.
  const untrimmed = out.plan && untrimmedFor(out.plan, { plan: rebuilt, untrimmed: uncut });
  if (untrimmed) {
    out.untrimmed = untrimmed;
    out.reasons.push(TRIMMED_NOTE);
  }
  out.reasons.push(
    `Race predictions are about ${GAP_PREDICTION_WIDEN_PCT}% less certain after a break this long (Feely et al. 2023).`,
  );
  if (gap.band !== 'return_short' && after !== null && plan.goal.goalTimeSec !== undefined) {
    const predicted = Math.round(predictRaceTimeSec(after, resolveRaceDistanceM(plan.goal)));
    if (predicted > plan.goal.goalTimeSec) {
      out.suggestedGoalSec = predicted;
      out.reasons.push(
        `Your goal time now looks out of reach; consider ${formatTime(predicted)} instead.`,
      );
    }
  }
  if (gap.band === 'regenerate' && plan.goal.date && plan.kind !== 'build') {
    const daysToRace = daysBetween(asOf, toDateKey(plan.goal.date));
    const recommended = daysToRace >= 0 && daysToRace < GAP_MOVE_RACE_WEEKS * 7;
    out.moveRace = { daysToRace, recommended };
    if (recommended) {
      out.reasons.push(
        `The race is ${daysToRace} days away, under ${GAP_MOVE_RACE_WEEKS} weeks after a month or more off: consider moving to a later race.`,
      );
    }
  }
  adapted = out.plan as TrainingPlan;
  if (adapted.replanReason !== undefined) {
    out.plan = { ...adapted, replanReason: (out.reasons[0] as string).slice(0, REPLAN_REASON_MAX) };
  }
  return out;
}

function formatTime(sec: number): string {
  const h = Math.floor(sec / 3600);
  const m = Math.floor((sec % 3600) / 60);
  const s = sec % 60;
  const mm = String(m).padStart(h > 0 ? 2 : 1, '0');
  return `${h > 0 ? `${h}:` : ''}${mm}:${String(s).padStart(2, '0')}`;
}

/**
 * A plan day is hard for spacing when it holds a planned Q, run or not: the
 * guardrails see the plan as stored, so a missed Q still counts.
 */
function hardOn(at: { day: PlanDay } | undefined): boolean {
  return at?.day.sessions.some(isQualitySession) ?? false;
}

/** A run of days that must stay as easy as they are (an illness, a return from a break or a plan hold), first and last day included. */
export interface HeldDays {
  from: string;
  to: string;
  /**
   * Fever or severe pain today: no running for now, so a changed plan puts no run back on any day either.
   * Everyone who holds days has to say it: leaving it out must never read as "may run".
   */
  stop: boolean;
}

/** Any run of days, first and last included: held ones, or a hold saved in the plan. */
type Days = Pick<HeldDays, 'from' | 'to'>;

/** Engineering default: a week of a sore or recovering runner gets a run back only while it has fewer running days than this. */
export const FEW_RUNS_PER_WEEK = 3;
/** Engineering default: such a run is at most this long, as an easy run after an illness ({@link ILLNESS_SYSTEMIC_EASY_MAX_MIN}). */
export const FEW_RUNS_MAX_MIN = 45;

/**
 * True when no step may add work to `date` or move a session onto it: it lies in
 * one of `held` (the days an illness check-in rests or eases, or the easy days
 * after a break) or in one of the plan's own holds (time off, pain).
 */
function isHeld(plan: TrainingPlan, held: readonly HeldDays[] | undefined, date: string): boolean {
  return isIn(plan.holds, date) || isIn(held, date);
}

function isIn(held: readonly Days[] | undefined, date: string): boolean {
  return (held ?? []).some((h) => date >= h.from && date <= h.to);
}

/** Why a re-planned day is shorter. It is saved with the plan, so it does not name the illness. */
const NO_MORE_THAN_PLANNED = 'No more than was planned for this day before the break.';

/**
 * `sessions` of a re-planned day, with no more running than `planned` had: rest
 * when that day had no run, else easy running within its time and distance.
 * `sessions` itself when it already is.
 */
function atMostPlanned(
  sessions: WorkoutSuggestion[],
  planned: readonly WorkoutSuggestion[],
  why = NO_MORE_THAN_PLANNED,
): WorkoutSuggestion[] {
  const runs = sessions.filter(isRun);
  if (runs.length === 0) return sessions;
  const before = planned.filter(isRun);
  if (before.length === 0) return sessions.map((s) => restInstead(s, why));
  const minutes = (ss: readonly WorkoutSuggestion[]) => ss.reduce((t, s) => t + minutesOf(s), 0);
  const metres = (ss: readonly WorkoutSuggestion[]) =>
    ss.reduce((t, s) => t + (s.targetDistanceM ?? 0), 0);
  // A plan without a time or a distance sets no limit by it.
  const share = Math.min(
    1,
    ratio(minutes(before) || undefined, minutes(runs)),
    ratio(metres(before) || undefined, metres(runs)),
  );
  const harder = [isQualitySession, hasHardWork].some((f) => runs.some(f) && !before.some(f));
  if (share >= 1 && !harder) return sessions;
  return sessions.map((s) => easyInstead(s, why, Number.POSITIVE_INFINITY, share));
}

/** Why a day of a rebuilt plan is easier. It is saved with the plan, so it does not name the reason for the hold. */
const HELD_DAY = 'No more than was planned for this day, and nothing hard for now.';

/** True when a day of `plan` from `asOf` on, before the race of `before`, asks more of the legs than it did there. */
export function asksMore(before: TrainingPlan, plan: TrainingPlan, asOf: string): boolean {
  const old = daysByDate(before);
  const end = before.goal.date ?? before.endDate;
  const race = end === undefined ? undefined : toDateKey(end);
  return [...daysByDate(plan)].some(([date, { day }]) => {
    const raced = race !== undefined && date >= race;
    if (date < asOf || raced || day.sessions.some((s) => s.type === 'race')) return false;
    const was = dayWork(old.get(date)?.day.sessions ?? []);
    return dayWork(day.sessions).some((x, i) => x > (was[i] as number) + 1e-6);
  });
}

/** What a day asks of the legs: distance (m), time (min), load and how hard its hardest run is. */
function dayWork(sessions: readonly WorkoutSuggestion[]): number[] {
  const runs = sessions.filter(isRun);
  const sum = (f: (s: WorkoutSuggestion) => number) => runs.reduce((t, s) => t + f(s), 0);
  return [
    sum((s) => s.targetDistanceM ?? 0),
    sum(minutesOf),
    sum((s) => s.targetTss ?? 0),
    Math.max(0, ...runs.map((s) => Math.max(plannedIntensityLevel(s), hasHardWork(s) ? 1 : 0))),
  ];
}

/**
 * What {@link easeHeldDays} holds a day to: no longer than it was (`length`), or no more of anything: easy running when
 * it would be (`work`), or the day as it was (`planned`, only for a day under nothing but a light hold).
 */
export type DayLimit = 'length' | 'work' | 'planned';

/**
 * `sessions` of a re-planned day when they ask no more of the legs than `planned`, the day as it was. Else that day
 * itself with `keep`, unless it was built for faster paces than the rebuilt one, or easy running within it.
 * With `whole` a run that cutting would leave too short to be one is the planned run, easy and at the rebuilt paces.
 */
function noMoreThanPlanned(
  sessions: WorkoutSuggestion[],
  planned: WorkoutSuggestion[],
  keep: boolean,
  whole: boolean,
): WorkoutSuggestion[] {
  const now = dayWork(sessions);
  const was = dayWork(planned);
  if (now.every((x, i) => x <= (was[i] as number) + 1e-6)) return sessions;
  const fitness = (ss: readonly WorkoutSuggestion[]) =>
    Math.max(0, ...ss.filter(isRun).map(thresholdFromSession));
  if (keep && fitness(planned) <= fitness(sessions) + 1e-6) return planned;
  if (!planned.some(isRun)) return sessions.map((s) => restInstead(s, HELD_DAY));
  const share = Math.min(1, ratio(was[0], now[0]), ratio(was[1], now[1]), ratio(was[2], now[2]));
  const cut = sessions.map((s) => easyInstead(s, HELD_DAY, Number.POSITIVE_INFINITY, share));
  const pace = sessions.find(isRun);
  if (!whole || !pace || cut.some(isRun)) return cut;
  const run = planned.map((s) => easyAtPaceOf(s, pace, 1));
  return dayWork(run).every((x, i) => x <= (was[i] as number) + 1e-6) ? run : cut;
}

/**
 * `plan` with the days left in a week that holds too much already
 * ({@link recoveryWeekOver}) no longer and no harder than in `most`: rest when
 * they were rest there. Easing them more would mend nothing, but no step of a
 * re-plan may put running on them. A race stays. `plan` itself when they already are.
 */
function noMoreInFullWeeks(
  plan: TrainingPlan,
  most: TrainingPlan,
  asOf: string,
  ran: Map<string, PlanProgressEntry>,
): TrainingPlan {
  const old = daysByDate(most);
  const edits: Edits = new Map();
  for (const week of plan.weeks) {
    const kept = (d: PlanDay) => !editable(planDayDate(plan, week, d), d, asOf, ran);
    if (week.days.every(kept) || !recoveryWeekOver(plan, week, kept)) continue;
    for (const day of week.days) {
      if (kept(day) || day.sessions.some((s) => s.type === 'race')) continue;
      const date = planDayDate(plan, week, day);
      const had = old.get(date)?.day.sessions ?? [];
      const planned = had.some((s) => s.type === 'race') ? [] : had;
      const sessions = noMoreThanPlanned(day.sessions, planned, planned.length > 0, false);
      if (sessions !== day.sessions) edits.set(date, { sessions, reason: HELD_DAY });
    }
  }
  return edits.size === 0 ? plan : applyEdits(plan, edits, asOf, ran);
}

/**
 * `plan`, rebuilt or brought back in place of `before`, with the `held` days no
 * longer than `before` had them and without a hard session. A day `before` did
 * not have, or had a race on, only loses its hard session; a race stays. The holds saved in
 * `before` (pain, time off) are held days too: what it has on them is already
 * eased, so it is the most they get. Only a light one keeps a hard session it
 * had. When that would empty a week (the runs of a moved race fall on the old
 * rest days), its held days keep the runs `before` had instead, all easy. `most`
 * is the limit of each day. With `refill` (a healthy athlete close to the race)
 * every run lost that way goes to a day the athlete ran on instead, see
 * {@link withOwnDays}, and a run that would be lost to its share of so small a week
 * stays. `join` eases the first days to the ones already run. Null when nothing changes.
 */
export function easeHeldDays(
  plan: TrainingPlan,
  before: TrainingPlan | null,
  held: readonly HeldDays[] | undefined,
  progress: PlanProgress | null,
  asOf: string,
  ctx: PlanGuardrailContext,
  most: DayLimit = 'length',
  refill = false,
  join: (p: TrainingPlan) => TrainingPlan = (p) => p,
): { plan: TrainingPlan; validation: PlanValidation } | null {
  const today = toDateKey(asOf);
  const ran = ranEntries(plan, progress);
  const old = before ? daysByDate(before) : null;
  const saved = before?.holds ?? [];
  const easy = [...(held ?? []), ...saved.filter((h) => h.kind !== 'light')];
  const edits: Edits = new Map();
  const own: Edits = new Map();
  for (const [date, { day }] of daysByDate(plan)) {
    if (!(isIn(easy, date) || isIn(saved, date)) || !editable(date, day, today, ran)) continue;
    if (day.sessions.some((s) => s.type === 'race')) continue;
    const planned = old?.get(date)?.day.sessions;
    const ceiling = planned?.every((s) => s.type !== 'race') ? planned : undefined;
    const kept = !ceiling
      ? day.sessions
      : most === 'length'
        ? atMostPlanned(day.sessions, ceiling, HELD_DAY)
        : noMoreThanPlanned(
            day.sessions,
            ceiling,
            most === 'planned' && !isIn(easy, date),
            easy.length === 0,
          );
    const sessions =
      isIn(easy, date) && kept.some(hasHardWork) ? kept.map((s) => easyInstead(s, HELD_DAY)) : kept;
    if (sessions !== day.sessions) edits.set(date, { sessions, reason: HELD_DAY });
    // Close to the race an emptied week gets back no run of a held day, and none after a break or at other paces.
    const free = !isIn(easy, date) && before?.raceBuiltFor !== undefined;
    if ((most === 'length' || free) && ceiling?.some(isRun)) {
      const run = ceiling.map((s) => (hasHardWork(s) ? easyInstead(s, HELD_DAY) : s));
      own.set(date, { sessions: atMostPlanned(run, ceiling, HELD_DAY), reason: HELD_DAY });
    }
  }
  if (edits.size === 0) return null;
  const limited = applyEdits(plan, edits, today, ran);
  if (refill && before) {
    const own = withOwnDays(plan, limited, before, easy, today, ran);
    const full = join(own.plan);
    // A run that found a day in another week makes that week longer than the rebuild had it, not than it was.
    const base = own.moved ? full : plan;
    const strict = finalize(base, full, progress, today, ctx, plan);
    if (strict.validation.valid && !losesRuns(full, strict.plan)) return strict;
    const kept = finalize(base, full, progress, today, ctx, plan, before);
    return kept.validation.valid ? kept : strict;
  }
  const done = finalize(plan, join(limited), progress, today, ctx);

  const empty = emptiedWeeks(plan, done.plan);
  const off = plan.goal.preferences?.unavailableDays ?? [];
  const days = daysByDate(plan);
  const instead = [...own].filter(([date]) => {
    const at = days.get(date);
    return at !== undefined && empty.has(at.week.weekNumber) && !off.includes(isoWeekday(date));
  });
  if (instead.length === 0) return done;
  const swapped = join(applyEdits(plan, new Map([...edits, ...instead]), today, ran));
  const again = finalize(swapped, swapped, progress, today, ctx, plan);
  const fuller = emptiedWeeks(plan, again.plan).size < empty.size;
  return again.validation.valid && fuller ? again : done;
}

/**
 * `eased`, what {@link easeHeldDays} left of the rebuilt `plan` for a runner who is sore or was ill, with a few of the
 * lost runs on days of `before` that nothing holds any more: easy, short, and no longer than they were. Every other day
 * stays as eased, or gets shorter. Null when no run can go back within the guardrails.
 */
export function keepFewRuns(
  plan: TrainingPlan,
  eased: TrainingPlan,
  before: TrainingPlan,
  held: readonly HeldDays[] | undefined,
  progress: PlanProgress | null,
  asOf: string,
  ctx: PlanGuardrailContext,
  join: (p: TrainingPlan) => TrainingPlan,
): { plan: TrainingPlan; validation: PlanValidation } | null {
  const today = toDateKey(asOf);
  const easy = [...(held ?? []), ...(before.holds ?? []).filter((h) => h.kind !== 'light')];
  const own = withOwnDays(plan, eased, before, easy, today, ranEntries(plan, progress), true);
  const full = join(own.plan);
  const back = finalize(full, full, progress, today, ctx, plan, before);
  const runs = (p: TrainingPlan) =>
    p.weeks.reduce((t, w) => t + w.days.reduce((n, d) => n + runCount(d), 0), 0);
  return back.validation.valid && runs(back.plan) > runs(eased) ? back : null;
}

/**
 * `now`, a plan rebuilt close to the race for a healthy runner, with the running of `before` put back on its days until
 * the race: for a rebuild on other weekdays, where the smaller of the two on each day leaves less than either plan.
 * All of it is easy, no longer than it was and at the rebuilt paces, so no hard session comes back. A day that is hard
 * in `now` stays as it is, and so does a weekday the runner cannot run on. `join` eases the first days to the ones
 * already run, and a run too big a share of its week is cut to what that week holds. Null when no day goes back
 * within the guardrails. The caller checks the finished plan with {@link addsFindings}.
 */
export function keepSavedDays(
  now: TrainingPlan,
  before: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
  ctx: PlanGuardrailContext,
  join: (p: TrainingPlan) => TrainingPlan,
): { plan: TrainingPlan; validation: PlanValidation } | null {
  const today = toDateKey(asOf);
  const ran = ranEntries(now, progress);
  const old = daysByDate(before);
  const off = now.goal.preferences?.unavailableDays ?? [];
  const race = toDateKey(now.goal.date ?? now.endDate ?? today);
  const ahead = [...daysByDate(now)].filter(([date]) => date >= today && date <= race);
  // The race, or the last run before it, always has the paces of the rebuild.
  const pace = ahead
    .flatMap(([, { day }]) => day.sessions)
    .filter((s) => isRun(s) || s.type === 'race')
    .at(-1);
  if (!pace) return null;
  const hard = (s: WorkoutSuggestion) => s.type === 'race' || hasHardWork(s);
  const edits: Edits = new Map();
  for (const [date, { day }] of ahead) {
    const own = old.get(date)?.day.sessions;
    if (!own?.some(isRun) || own.some((s) => s.type === 'race') || day.sessions.some(hard))
      continue;
    if (off.includes(isoWeekday(date)) || !editable(date, day, today, ran)) continue;
    edits.set(date, { sessions: own.map((s) => easyAtPaceOf(s, pace, 1)), reason: OWN_DAY });
  }
  if (edits.size === 0) return null;
  const full = join(applyEdits(now, edits, today, ran));
  const back = finalize(full, full, progress, today, ctx, now);
  return back.validation.valid ? back : null;
}

/** True when `next` has a guardrail finding, an error or a warning, that `now` does not have. */
export function addsFindings(
  now: TrainingPlan,
  next: TrainingPlan,
  ctx: PlanGuardrailContext,
): boolean {
  const found = (p: TrainingPlan) =>
    validatePlan(p, ctx).violations.map((v) => `${v.severity} ${findingKey(v)}`);
  const had = new Set(found(now));
  return found(next).some((k) => !had.has(k));
}

/** Why a day keeps its run, now easy, when the rebuilt plan rests on it. */
export const OWN_DAY = 'Easy running on a day you already had, no more than was planned for it.';

/**
 * `limited`, the rebuilt `plan` held to the days of `before`, with the runs that took
 * away put on other days the athlete had a run on, earliest first. All of them are
 * easy and no longer than they were, at the paces of the rebuilt week, which gets no
 * more runs, distance or load than the rebuild gave it. Only what finds no day in its
 * own week goes to another one (`moved`). No day in `easy`, no day the athlete cannot
 * run on, not the day before a race that comes earlier, and none once the week has the
 * running days the athlete asked for (the race is not one of them), or, when they did
 * not change that number, as many as it had. With `few` that is at most
 * {@link FEW_RUNS_PER_WEEK}, no run is longer than {@link FEW_RUNS_MAX_MIN} minutes,
 * and a week gets back what it had in `before`, which the rebuild may have left out.
 */
function withOwnDays(
  plan: TrainingPlan,
  limited: TrainingPlan,
  before: TrainingPlan,
  easy: readonly Days[],
  today: string,
  ran: Map<string, PlanProgressEntry>,
  few = false,
): { plan: TrainingPlan; moved: boolean } {
  const old = daysByDate(before);
  const off = plan.goal.preferences?.unavailableDays ?? [];
  const asked = plan.goal.preferences?.runDaysPerWeek ?? 7;
  const same = asked === (before.goal.preferences?.runDaysPerWeek ?? 7);
  const race = toDateKey(plan.goal.date ?? plan.endDate ?? today);
  const eve = race < toDateKey(before.goal.date ?? race) ? addDays(race, -1) : null;
  const edits: Edits = new Map();
  /** Puts what `lost` holds on the free days of `week`, and takes it out of `lost`. */
  const fill = (week: PlanWeek, lost: DayAmounts, pace: WorkoutSuggestion | undefined): boolean => {
    let filled = false;
    const days = week.days.map((day) => ({ day, date: planDayDate(limited, week, day) }));
    let running = days.filter((d) => edits.has(d.date) || runCount(d.day) > 0).length;
    const had = days.filter((d) => old.get(d.date)?.day.sessions.some(isRun)).length;
    const most = Math.min(same ? Math.max(asked, had) : asked, few ? FEW_RUNS_PER_WEEK : 7);
    for (const { day, date } of days.sort((a, b) => a.date.localeCompare(b.date))) {
      const own = old.get(date)?.day;
      if (running >= most) break;
      if (!pace || lost.runs <= 0 || !own?.sessions.some(isRun) || edits.has(date)) continue;
      if (own.sessions.some((s) => s.type === 'race')) continue;
      if (day.sessions.some((s) => s.type !== 'rest') || !editable(date, day, today, ran)) continue;
      if (isIn(easy, date) || date === eve || off.includes(isoWeekday(date))) continue;
      const share = Math.min(1, ratio(lost.m, dayMetres(own)), ratio(lost.tss, dayTss(own)));
      const at = (part: number) =>
        own.sessions.map((s) => easyAtPaceOf(s, pace, Math.max(0, part)));
      const minutes = dayWork(at(share))[1] as number;
      // At slower paces the same distance takes longer than it did.
      const longest = Math.min(FEW_RUNS_MAX_MIN - 0.1, dayWork(own.sessions)[1] as number);
      const sessions = at(few ? share * Math.min(1, ratio(longest, minutes)) : share);
      if (!sessions.some(isRun)) continue;
      edits.set(date, { sessions, reason: OWN_DAY });
      add(lost, [{ ...day, sessions }], -1);
      running++;
      filled = true;
    }
    return filled;
  };
  const paceIn = (weeks: PlanWeek[]) =>
    weeks
      .flatMap((w) => w.days.filter((d) => planDayDate(plan, w, d) >= today))
      .flatMap((d) => d.sessions.filter(isRun))[0];
  const raceRun = plan.weeks
    .flatMap((w) => w.days.flatMap((d) => d.sessions))
    .find((s) => s.type === 'race');
  const left: DayAmounts = { runs: 0, m: 0, tss: 0 };
  for (const week of plan.weeks) {
    const now = limited.weeks.find((w) => w.weekNumber === week.weekNumber) as PlanWeek;
    const lost: DayAmounts = { runs: 0, m: 0, tss: 0 };
    const saved = week.days.flatMap((d) => old.get(planDayDate(plan, week, d))?.day ?? []);
    add(lost, few ? saved : week.days, 1);
    add(lost, now.days, -1);
    fill(now, lost, paceIn([week]) ?? (few ? (paceIn(plan.weeks) ?? raceRun) : undefined));
    if (few) continue;
    left.runs += Math.max(0, lost.runs);
    left.m += Math.max(0, lost.m);
    left.tss += Math.max(0, lost.tss);
  }
  const pace = paceIn(plan.weeks);
  const moved = limited.weeks.map((week) => fill(week, left, pace)).some(Boolean);
  return { plan: applyEdits(limited, edits, today, ran), moved };
}

interface DayAmounts {
  runs: number;
  m: number;
  tss: number;
}

/** Adds the running of `days` to `sum` (`sign` 1), or takes it off (-1). */
function add(sum: DayAmounts, days: readonly PlanDay[], sign: 1 | -1): void {
  for (const d of days) {
    sum.runs += sign * runCount(d);
    sum.m += sign * dayMetres(d);
    sum.tss += sign * dayTss(d);
  }
}

/** The metres of a day's runs. In whole metres the sums are exact, so a run that just fits is not cut. */
const dayMetres = (d: PlanDay): number =>
  d.sessions.filter(isRun).reduce((t, s) => t + (s.targetDistanceM ?? 0), 0);

/** The number of runs of a day, a race not counted. */
const runCount = (d: PlanDay): number => d.sessions.filter(isRun).length;

/** True when a week of `plan` has fewer runs in `after`. */
function losesRuns(plan: TrainingPlan, after: TrainingPlan): boolean {
  const runs = (w: PlanWeek | undefined) => (w?.days ?? []).reduce((t, d) => t + runCount(d), 0);
  return plan.weeks.some(
    (w) => runs(after.weeks.find((x) => x.weekNumber === w.weekNumber)) < runs(w),
  );
}

/** `s` itself when it is an easy run at the fitness of `pace`, else easy running at it within `share` of `s`. */
function easyAtPaceOf(
  s: WorkoutSuggestion,
  pace: WorkoutSuggestion,
  share: number,
): WorkoutSuggestion {
  const same = Math.abs(thresholdFromSession(s) - thresholdFromSession(pace)) < 1e-9;
  if (!isRun(s) || (same && share >= 1 && !hasHardWork(s))) return s;
  const { vdot: _vdot, thresholdSpeedMps: _threshold, ...rest } = s;
  const at = carryPaceAnchors(pace, rest);
  return easyInstead(at, OWN_DAY, Number.POSITIVE_INFINITY, share);
}

/** The numbers of the weeks that have running in `plan` and none in `after`. */
function emptiedWeeks(plan: TrainingPlan, after: TrainingPlan): Set<number> {
  const km = new Map(plannedWeekLoads(after).map((l) => [l.weekNumber, l.km]));
  const runs = plannedWeekLoads(plan).filter((l) => l.km > 0 && km.get(l.weekNumber) === 0);
  return new Set(runs.map((l) => l.weekNumber));
}

/** The easy-only days after a break of 3 days or more; null when the break holds none. */
export function heldAfterGap(gap: TrainingGap): HeldDays | null {
  if (gap.lastDay === null || gap.band === 'none' || gap.band === 'carry_on') return null;
  const easyDays = gap.band === 'resume' ? GAP_RESUME_EASY_DAYS : gapReturnDays(gap.days);
  return { from: addDays(gap.lastDay, 1), to: addDays(gap.lastDay, easyDays), stop: false };
}

/** A day that can take a moved Q: editable, one E/recovery run, not the long run. */
function easySlot(day: PlanDay): boolean {
  return (
    day.sessions.length === 1 &&
    (day.sessions[0]?.type === 'easy' || day.sessions[0]?.type === 'recovery')
  );
}

/**
 * 1-2 days off: move the latest missed Q of the break onto a later E day of
 * the same week (from `asOf` on) that keeps {@link Q_SPACING_DAYS} from every
 * other Q, is not the day before the long run and is not held (`held`, or the
 * plan's own holds). Null when none fits.
 */
function rescheduleMissedQ(
  plan: TrainingPlan,
  gap: TrainingGap,
  asOf: string,
  ran: Map<string, PlanProgressEntry>,
  held: readonly HeldDays[] | undefined,
): { to: string; sessions: WorkoutSuggestion[]; reason: string } | null {
  const days = daysByDate(plan);
  const missedQ = gap.missedKeys
    .map((key) => {
      const [date, idx] = key.split('.') as [string, string];
      const at = days.get(date);
      const s = at?.day.sessions[Number(idx)];
      return s && at && isQualitySession(s) ? { date, s, week: at.week } : null;
    })
    .filter((x): x is { date: string; s: WorkoutSuggestion; week: PlanWeek } => x !== null)
    .sort((a, b) => b.date.localeCompare(a.date))[0];
  if (!missedQ) return null;
  for (const [date, at] of [...days.entries()].sort(([a], [b]) => a.localeCompare(b))) {
    if (date < asOf || at.week.weekNumber !== missedQ.week.weekNumber) continue;
    if (!editable(date, at.day, asOf, ran) || !easySlot(at.day)) continue;
    if (isHeld(plan, held, date)) continue;
    let spaced = true;
    for (let k = 1; k < Q_SPACING_DAYS && spaced; k++) {
      const prev = addDays(date, -k);
      const next = addDays(date, k);
      if (hardOn(days.get(prev)) || hardOn(days.get(next))) spaced = false;
      if (days.get(next)?.day.sessions.some((s) => s.type === 'long')) spaced = false;
    }
    if (!spaced) continue;
    const reason = `The missed ${missedQ.s.title} from ${missedQ.date} moves to ${date}, replacing an easy run; nothing else is added.`;
    return {
      to: date,
      sessions: [
        {
          ...missedQ.s,
          date,
          rationale: `Rescheduled from ${missedQ.date} (missed). ${missedQ.s.rationale}`,
        },
      ],
      reason,
    };
  }
  return null;
}

// ---------------------------------------------------------------------------
// Illness: the safety layer first, then the neck check
// ---------------------------------------------------------------------------

export interface IllnessOptions extends DisruptionOptions {
  /** The athlete's note; classified by `classifyIllness` unless `kind` is given. */
  note?: string;
  kind?: IllnessKind;
  /** First day of symptoms (YYYY-MM-DD). */
  sickSince?: string;
  /** First day without symptoms (YYYY-MM-DD); unknown while still ill. */
  symptomFreeSince?: string;
  /** #1279: a kept answer eases the days, so the reasons say what is left of them and not what was reported. */
  unnamed?: boolean;
}

export interface IllnessAdaptation extends DisruptionResult {
  kind: IllnessKind;
  /** First day quality (M/T/I/R) may come back, when known. */
  qualityFrom: string | null;
  /** The days this illness rests or eases: no later step may add work to them. Null when it holds none. */
  held: HeldDays | null;
}

/** Why a day is rest during a systemic illness, in the plan and in the suggested run. */
export const ILLNESS_REST_REASON = 'Rest while ill: no running until symptom-free.';
/** Why a day is easy with a head cold, in the plan and in the suggested run. */
export const HEAD_COLD_REASON = `Head cold: easy only, at most ${ILLNESS_ABOVE_NECK_MAX_MIN} min.`;

/** The "neck check" label every illness reason carries. */
export const NECK_CHECK_NOTE =
  'A clinical rule of thumb (the "neck check"), not medical advice; see a clinician if symptoms are severe or do not improve.';

/** The days an illness rests (to `restUntil`) and eases (`easyFrom` to `easyUntil`), whatever the plan. */
function illnessDays(kind: 'above_neck' | 'systemic', opts: IllnessOptions) {
  const asOf = toDateKey(opts.asOf);
  const free = opts.symptomFreeSince ? toDateKey(opts.symptomFreeSince) : null;
  const from = [toDateKey(opts.sickSince ?? free ?? asOf), asOf].sort()[0] as string;
  if (kind === 'above_neck') {
    const easyUntil = free
      ? addDays(free, ILLNESS_ABOVE_NECK_CLEAR_DAYS - 1)
      : addDays(asOf, ILLNESS_RECHECK_DAYS - 1);
    return { from, restUntil: null, easyFrom: asOf, easyUntil, easyDays: 0 };
  }
  const runFrom = free
    ? addDays(free, ILLNESS_SYSTEMIC_CLEAR_DAYS)
    : addDays(asOf, ILLNESS_RECHECK_DAYS);
  const sickDays =
    opts.sickSince !== undefined
      ? Math.max(0, daysBetween(toDateKey(opts.sickSince), free ?? asOf))
      : 0;
  const easyDays = Math.max(ILLNESS_MIN_EASY_DAYS, sickDays);
  return {
    from,
    restUntil: addDays(runFrom, -1),
    easyFrom: runFrom,
    easyUntil: addDays(runFrom, easyDays - 1),
    easyDays,
  };
}

/**
 * The days a reported illness holds, known before any plan is looked at: the
 * `held` of {@link adaptForIllness}. Null when it holds none (no illness, over,
 * or a cardiac stop, which leaves no plan at all).
 */
export function illnessHeld(opts: IllnessOptions): HeldDays | null {
  const kind = opts.kind ?? classifyIllness(opts.note);
  if (kind === 'none' || kind === 'cardiac') return null;
  const { from, restUntil, easyUntil } = illnessDays(kind, opts);
  const asOf = toDateKey(opts.asOf);
  if (asOf > easyUntil) return null;
  return { from, to: easyUntil, stop: restUntil !== null && asOf <= restUntil };
}

/**
 * Adapt the plan for a self-reported illness (PLAN-033). The safety layer
 * screens first:
 *
 * - **Cardiac red flag** (chest pain, palpitations, fainting, disproportionate
 *   breathlessness): halt with the safety message; no plan (`plan: null`).
 * - **Systemic** (fever, chest, body aches, GI): no running until
 *   {@link ILLNESS_SYSTEMIC_CLEAR_DAYS} days symptom-free, then easy days equal
 *   to the sick days (at least {@link ILLNESS_MIN_EASY_DAYS}) before any quality,
 *   each run at most {@link ILLNESS_SYSTEMIC_EASY_MAX_MIN} min.
 * - **Above the neck, no fever:** E only, at most
 *   {@link ILLNESS_ABOVE_NECK_MAX_MIN} min, until symptom-free for 24 h.
 *
 * Without a symptom-free date the rules cover the next
 * {@link ILLNESS_RECHECK_DAYS} days (rest, then easy for a systemic illness).
 */
export function adaptForIllness(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  opts: IllnessOptions,
): IllnessAdaptation {
  const asOf = toDateKey(opts.asOf);
  const kind = opts.kind ?? classifyIllness(opts.note);
  if (kind === 'cardiac') {
    const stop =
      detectRedFlags({ text: opts.note }).find((f) => f.severity === 'stop')?.message ??
      'Symptoms you described can be serious. Stop exercising and seek advice from a medical professional before continuing.';
    return {
      plan: null,
      reasons: [stop, 'No return-to-running plan is made until a clinician has cleared you.'],
      changes: [],
      changed: true,
      halted: true,
      flags: [stop],
      validation: null,
      kind,
      qualityFrom: null,
      held: null,
    };
  }
  if (kind === 'none') return { ...unchanged(plan), kind, qualityFrom: null, held: null };

  const ran = ranEntries(plan, progress);
  const days = daysByDate(plan);
  const edits: Edits = new Map();
  const dayReasons = new Map<string, string>();
  const reasons: string[] = [];
  const { restUntil, easyFrom, easyUntil, easyDays } = illnessDays(kind, opts);
  let maxMin = ILLNESS_SYSTEMIC_EASY_MAX_MIN;
  if (kind === 'above_neck') maxMin = ILLNESS_ABOVE_NECK_MAX_MIN;
  if (opts.unnamed) {
    if (restUntil !== null && asOf <= restUntil) {
      reasons.push(`${NO_RUNNING_FOR_NOW} Rest until the end of ${restUntil}.`);
    }
    if (asOf <= easyUntil) {
      reasons.push(
        `Easy runs only until the end of ${easyUntil}, up to ${maxMin} minutes. Hard sessions wait until this ends.`,
      );
    }
  } else if (kind === 'above_neck') {
    reasons.push(
      `Head cold (above the neck, no fever): easy running only, at most ${ILLNESS_ABOVE_NECK_MAX_MIN} min, and no M, T, I or R work until you have been symptom-free for 24 hours. ${NECK_CHECK_NOTE}`,
    );
  } else {
    reasons.push(
      `Fever, chest, body aches or stomach symptoms (below the neck): no running until you have been symptom-free for ${ILLNESS_SYSTEMIC_CLEAR_DAYS * 24} hours, then ${easyDays} easy days of at most ${ILLNESS_SYSTEMIC_EASY_MAX_MIN} min before any quality. ${NECK_CHECK_NOTE}`,
    );
  }
  if (!opts.symptomFreeSince) {
    reasons.push(
      `Check in again when you are symptom-free; until then the next ${ILLNESS_RECHECK_DAYS} days follow these rules.`,
    );
  }
  for (const [date, { day }] of days) {
    if (!editable(date, day, asOf, ran)) continue;
    if (restUntil !== null && date <= restUntil) {
      const why = opts.unnamed ? NO_RUNNING_FOR_NOW : ILLNESS_REST_REASON;
      edits.set(date, { sessions: day.sessions.map((s) => restInstead(s, why)), reason: why });
      dayReasons.set(date, why);
    } else if (date >= easyFrom && date <= easyUntil) {
      const why = opts.unnamed
        ? EASY_FOR_NOW
        : kind === 'above_neck'
          ? HEAD_COLD_REASON
          : `Easy days after illness, at most ${ILLNESS_SYSTEMIC_EASY_MAX_MIN} min, before any quality.`;
      edits.set(date, {
        sessions: day.sessions.map((s) => easyInstead(s, why, maxMin)),
        reason: why,
      });
      dayReasons.set(date, why);
    }
  }
  const qualityFrom = addDays(easyUntil, 1);
  const held = illnessHeld({ ...opts, kind });
  if (!held) {
    return {
      ...unchanged(plan, ['Symptom-free long enough: back to the plan.']),
      kind,
      qualityFrom,
      held: null,
    };
  }
  const adapted = applyEdits(plan, edits, asOf, ran);
  return {
    ...finish(plan, adapted, progress, asOf, opts, reasons, dayReasons, true),
    kind,
    qualityFrom,
    held,
  };
}

/**
 * Rest today when the note describes an injury ({@link describesInjury}). Only
 * today changes: the athlete says each day how it is. A session already run
 * and a race are left alone. A STOP red flag is handled by `adaptForIllness`.
 */
export function adaptForInjury(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  opts: DisruptionOptions & { note?: string },
): DisruptionResult {
  const asOf = toDateKey(opts.asOf);
  const ran = ranEntries(plan, progress);
  const day = daysByDate(plan).get(asOf)?.day;
  if (
    !day ||
    !describesInjury(opts.note) ||
    !editable(asOf, day, asOf, ran) ||
    !day.sessions.some(isRun)
  ) {
    return unchanged(plan);
  }
  const why = 'Rest: you mentioned an injury.';
  const edits: Edits = new Map([
    [asOf, { sessions: day.sessions.map((s) => restInstead(s, INJURY_REST_REASON)), reason: why }],
  ]);
  const adapted = applyEdits(plan, edits, asOf, ran);
  const dayReasons = new Map([[asOf, why]]);
  return finish(plan, adapted, progress, asOf, opts, [INJURY_REST_REASON], dayReasons, true);
}

// ---------------------------------------------------------------------------
// Readiness: defer, never add
// ---------------------------------------------------------------------------

/** A day's readiness: only the level and score are used. */
export type DayReadiness = Pick<Readiness, 'level' | 'score'> | null | undefined;

export interface ReadinessPlanOptions extends DisruptionOptions {
  /**
   * Readiness by date (YYYY-MM-DD) for the days of the current week up to
   * `asOf` (today included). Days without one count as not low.
   */
  readiness: Readonly<Record<string, DayReadiness>>;
  /**
   * Turn the rest of the week into a deload for this reason whatever the
   * readiness says: a VDOT checkpoint's `deload` (PLAN-032, a slower race with
   * low readiness or illness around it). Still suspended in the taper.
   */
  deload?: string;
  /**
   * Days an illness rests or eases (`IllnessAdaptation.held`): a deferred session
   * never lands on them. It goes to a later day that fits, or is dropped.
   */
  held?: readonly HeldDays[];
}

export interface ReadinessAdaptation extends DisruptionResult {
  /** The deferral the readiness rules made today, if any. */
  deferred: { from: string; to: string | null; title: string; count: number } | null;
  /** True when the rest of the week became a deload. */
  deload: boolean;
}

/**
 * Apply readiness to the plan (PLAN-033; Vesterinen et al. 2016): readiness
 * defers, never adds.
 *
 * Replays the current week up to `asOf` (so the result needs no stored state):
 * on each low-readiness day holding a planned Z2/Z3 session that was not run,
 * the session moves 1-{@link READINESS_DEFER_MAX_DAYS} days forward onto an E
 * day of the same week when 48 h spacing allows (the two days swap, the easy
 * run no longer than the session), else today's session becomes E of at most
 * {@link READINESS_EASY_MAX_MIN} min and the session is dropped. A session
 * deferred {@link READINESS_MAX_DEFERRALS} times that meets low readiness
 * again, or {@link READINESS_OUT_OF_BAND_DAYS} low days in
 * {@link READINESS_WINDOW_DAYS}, turns the rest of the week into a deload and
 * asks about illness. Suspended in a taper week; good readiness never
 * upgrades anything. Only days from `asOf` on change.
 */
export function applyReadinessToPlan(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  opts: ReadinessPlanOptions,
): ReadinessAdaptation {
  const asOf = toDateKey(opts.asOf);
  const none = { deferred: null, deload: false };
  const weeks = sortedWeeks(plan);
  const idx = Math.floor(daysBetween(toDateKey(plan.startDate), asOf) / 7);
  const week = weeks[idx];
  const low = (d: string) => opts.readiness[d]?.level === 'low';
  if (!week || idx < 0) return { ...unchanged(plan), ...none };
  if (week.phase === 'taper') {
    return {
      ...unchanged(
        plan,
        low(asOf) ? ['Readiness is low, but readiness swaps are suspended during the taper.'] : [],
      ),
      ...none,
    };
  }
  const ran = ranEntries(plan, progress);
  const days = daysByDate(plan);
  const weekStart = addDays(toDateKey(plan.startDate), idx * 7);
  const weekEnd = addDays(weekStart, 6);
  // The working week: sessions by date, and how often the Q now on a date was deferred.
  const work = new Map<string, WorkoutSuggestion[]>();
  for (const d of week.days) work.set(planDayDate(plan, week, d), [...d.sessions]);
  const deferrals = new Map<string, number>();
  // Minutes of the easy run a deferred Q replaced: a deload never makes that day longer than its own.
  const easyMinutes = new Map<string, number>();
  const dayReasons = new Map<string, string>();
  const reasons: string[] = [];
  let deferred: ReadinessAdaptation['deferred'] = null;
  let deload = false;
  let deloadWhy = '';

  const hard = (d: string) =>
    (work.get(d) ?? []).some(
      (s, i) => isQualitySession(s) && (d >= asOf || ran.has(sessionKey(d, i))),
    );
  const ranDates = new Set([...ran.values()].map((e) => toDateKey(e.date)));
  const ranOn = (d: string) => ranDates.has(d);

  for (let d = weekStart; d <= asOf && d <= weekEnd; d = addDays(d, 1)) {
    if (!low(d)) continue;
    const ss = work.get(d) ?? [];
    const qi = ss.findIndex(isQualitySession);
    if (qi < 0) continue;
    if (ranOn(d)) continue;
    const q = ss[qi] as WorkoutSuggestion;
    const count = deferrals.get(d) ?? 0;
    if (count >= READINESS_MAX_DEFERRALS) {
      deload = true;
      deloadWhy = `${q.title} met low readiness a third time.`;
      break;
    }
    let to: string | null = null;
    for (let k = 1; k <= READINESS_DEFER_MAX_DAYS && !to; k++) {
      const t = addDays(d, k);
      if (t > weekEnd) continue;
      const tDay = week.days.find((x) => planDayDate(plan, week, x) === t);
      const tSessions = work.get(t);
      if (!tDay || !tSessions) continue;
      // A past target only carries the replay: the athlete must not have run there.
      if (t >= asOf ? !editable(t, tDay, asOf, ran) : ranOn(t)) continue;
      if (!easySlot({ ...tDay, sessions: tSessions })) continue;
      if (isHeld(plan, opts.held, t)) continue;
      const before = addDays(t, -1);
      const after = addDays(t, 1);
      // From today on, the guardrails see past days as planned (a missed Q counts).
      const hardBefore =
        t >= asOf && before < asOf ? hardOn(days.get(before)) : before !== d && hard(before);
      if (hardBefore) continue;
      if (hard(after) || (work.get(after) ?? []).some((s) => s.type === 'long')) continue;
      to = t;
    }
    const n = count + 1;
    if (to) {
      const easy = (work.get(to) as WorkoutSuggestion[])[0] as WorkoutSuggestion;
      const why = `Low readiness on ${d}: ${q.title} moved to ${to} (deferral ${n} of ${READINESS_MAX_DEFERRALS}).`;
      work.set(to, [
        { ...q, date: to, rationale: `Deferred from ${d}: low readiness. ${q.rationale}` },
      ]);
      deferrals.set(to, n);
      easyMinutes.set(to, minutesOf(easy));
      {
        const swapped = boundedSession(
          easy,
          'easy',
          Math.min(minutesOf(easy), minutesOf(q), READINESS_EASY_MAX_MIN),
          1,
          `Low readiness: easy instead of ${q.title}, which moved to ${to}.`,
        );
        work.set(
          d,
          ss.map((s, i) => (i === qi ? { ...swapped, date: d } : s)),
        );
        dayReasons.set(d, why);
      }
      dayReasons.set(to, why);
      if (d === asOf) deferred = { from: d, to, title: q.title, count: n };
    } else if (d >= asOf) {
      const why = `Low readiness on ${d}: ${q.title} became an easy run; with no room to move it 48 h from other quality, it is dropped, not made up.`;
      work.set(
        d,
        ss.map((s, i) =>
          i === qi ? { ...easyInstead(s, why, READINESS_EASY_MAX_MIN), date: d } : s,
        ),
      );
      dayReasons.set(d, why);
      deferred = { from: d, to: null, title: q.title, count: n };
    }
  }

  let lowDays = 0;
  for (let k = 0; k < READINESS_WINDOW_DAYS; k++) if (low(addDays(asOf, -k))) lowDays++;
  if (!deload && lowDays >= READINESS_OUT_OF_BAND_DAYS) {
    deload = true;
    deloadWhy = `Readiness was low on ${lowDays} of the last ${READINESS_WINDOW_DAYS} days.`;
  }
  if (!deload && opts.deload) {
    deload = true;
    deloadWhy = opts.deload;
  }
  if (deferred) reasons.push(dayReasons.get(asOf) ?? '');
  if (deload) {
    reasons.unshift(
      `${deloadWhy} The rest of this week is a deload: easy running at ${Math.round(READINESS_DELOAD_FACTOR * 100)}%. Are you unwell? If so, tell Stride (a note such as "fever" or "head cold") so the plan can follow the illness rules.`,
    );
    for (const [date, ss] of work) {
      if (date < asOf) continue;
      const why = 'Deload week after repeated low readiness.';
      work.set(
        date,
        ss.map((s) =>
          s.type === 'long' || isQualitySession(s)
            ? easyInstead(s, why, easyMinutes.get(date), READINESS_DELOAD_FACTOR)
            : scaledSession(s, READINESS_DELOAD_FACTOR, why),
        ),
      );
      dayReasons.set(date, why);
    }
  }
  const edits: Edits = new Map();
  for (const [date, sessions] of work) {
    if (date >= asOf) edits.set(date, { sessions, reason: dayReasons.get(date) ?? '' });
  }
  const phases = deload ? new Map([[week.weekNumber, 'recovery' as const]]) : undefined;
  const adapted = applyEdits(plan, edits, asOf, ran, phases);
  if (adapted === plan || JSON.stringify(adapted) === JSON.stringify(plan)) {
    return { ...unchanged(plan, reasons.filter(Boolean)), ...none };
  }
  return {
    ...finish(plan, adapted, progress, asOf, opts, reasons.filter(Boolean), dayReasons),
    deferred,
    deload,
  };
}

// ---------------------------------------------------------------------------
// Today's plan, adapted (what `stride next` and `GET /next` show)
// ---------------------------------------------------------------------------

export interface TodayAdaptationInput extends Omit<GapOptions, 'held'> {
  plan: TrainingPlan;
  progress: PlanProgress | null;
  /** The durable daily-load series (break detection). */
  dailyLoads: ReadonlyArray<Pick<DailyLoad, 'date' | 'durationSec'>>;
  /** The days with a run ({@link detectRunningGap}); without them every training day counts as one. */
  runningLoads?: ReadonlyArray<Pick<DailyLoad, 'date' | 'durationSec'>>;
  /** The athlete's note (illness via the safety layer). */
  note?: string;
  /** A kept check-in's spell (`checkInHold`): the illness days count from these dates, not from `asOf`. */
  sickSince?: string;
  symptomFreeSince?: string;
  /** #1279: the kept check-in's kind when it is not what `note` says, and `unnamed` as in {@link IllnessOptions}. */
  kind?: IllnessKind;
  unnamed?: boolean;
  /** Readiness by date for this week up to today. */
  readiness: Readonly<Record<string, DayReadiness>>;
  /**
   * The resolver's output (PLAN-003). With it the VDOT checkpoint (PLAN-032)
   * is evaluated: the re-plan VDOT is `checkpointVdot`, and a checkpoint
   * `deload` builds a deload week. Without it `currentVdot` is used as is.
   */
  resolved?: CheckpointResolution;
  /** Readiness flags for the checkpoint (`readinessFlags`); illness from the note is added. */
  flags?: readonly CheckpointFlag[];
}

/** The checkpoint flag a reported illness raises (PLAN-032 reads it for its deload rule). */
export function illnessFlags(kind: IllnessKind, date: string): CheckpointFlag[] {
  return kind === 'none' ? [] : [{ date: toDateKey(date), kind: 'illness' }];
}

/** Today's planned session after the disruption rules, with what changed and why. */
export interface TodayAdaptation {
  date: string;
  /** Today's sessions as planned (null when today is outside the plan). */
  planned: WorkoutSuggestion[] | null;
  /** Today's sessions after the rules (null when halted or outside the plan). */
  today: WorkoutSuggestion[] | null;
  /** The adapted plan (null when halted). */
  plan: TrainingPlan | null;
  gap: TrainingGap;
  illness: IllnessKind;
  /** The readiness deferral made today, if any. */
  deferred: ReadinessAdaptation['deferred'];
  deload: boolean;
  halted: boolean;
  reasons: string[];
  changes: DisruptionChange[];
  /** The gap adaptation's fitness notes (7+ days off). */
  vdot: GapAdaptation['vdot'];
  predictionWidenPct: number;
  suggestedGoalSec?: number;
  moveRace?: GapAdaptation['moveRace'];
  /** The VDOT checkpoint (PLAN-032) when `resolved` was given: its action and why. */
  checkpoint: Pick<CheckpointEvaluation, 'action' | 'reason'> | null;
}

function todaySessions(plan: TrainingPlan | null, date: string): WorkoutSuggestion[] | null {
  if (!plan) return null;
  return daysByDate(plan).get(date)?.day.sessions ?? null;
}

/**
 * The disruption rules in order, as the surfaces apply them for today: a
 * break first (it may re-plan), then illness (the safety layer can halt),
 * then readiness, then an injury (rest today). Each step only reduces or
 * defers. Read-only.
 */
export function adaptPlanForToday(input: TodayAdaptationInput): TodayAdaptation {
  const asOf = toDateKey(input.asOf);
  const planned = todaySessions(input.plan, asOf);
  const gap = detectRunningGap(input.progress, input.dailyLoads, input.runningLoads, asOf);
  // PLAN-032: the checkpoint sets the re-plan VDOT and may call for a deload.
  const flags = [
    ...(input.flags ?? []),
    ...illnessFlags(input.kind ?? classifyIllness(input.note), asOf),
  ];
  const cp = input.resolved
    ? evaluateCheckpoint(input.plan, input.progress, input.resolved, asOf, { flags })
    : null;
  // A raise does not come in with the days that ease a break.
  const waits =
    cp?.action === 'raise' &&
    raiseWaitsForReturn(input.progress, input.runningLoads ?? input.dailyLoads, asOf);
  const currentVdot =
    cp && input.resolved
      ? {
          ...checkpointVdot(input.plan, waits ? { ...cp, action: 'none' } : cp, input.resolved),
          adjustments: input.resolved.adjustments,
        }
      : input.currentVdot;
  const checkpoint = cp ? { action: cp.action, reason: cp.reason } : null;
  // Before the break: it must not put more on a day that the illness rule only eases later.
  const illHeld = illnessHeld({ ...input, asOf });
  const g = adaptForGap(input.plan, input.progress, gap, {
    ...input,
    currentVdot,
    held: illHeld ? [illHeld] : [],
  });
  let plan = g.plan as TrainingPlan;
  const reasons = [...g.reasons];
  const changes = new Map(g.changes.map((c) => [c.date, c]));
  const merge = (r: DisruptionResult) => {
    reasons.push(...r.reasons);
    for (const c of r.changes) {
      const prev = changes.get(c.date);
      changes.set(c.date, prev ? { ...c, before: prev.before, reason: c.reason } : c);
    }
  };
  const ill = adaptForIllness(plan, input.progress, { ...input, asOf });
  if (ill.halted) {
    return {
      date: asOf,
      planned,
      today: null,
      plan: null,
      gap,
      illness: ill.kind,
      deferred: null,
      deload: false,
      halted: true,
      reasons: ill.reasons,
      changes: [],
      vdot: g.vdot,
      predictionWidenPct: g.predictionWidenPct,
      checkpoint,
    };
  }
  merge(ill);
  plan = ill.plan as TrainingPlan;
  const r = applyReadinessToPlan(plan, input.progress, {
    ...input,
    asOf,
    ...(cp?.action === 'deload' ? { deload: cp.reason } : {}),
    held: [ill.held, heldAfterGap(gap)].filter((h) => h !== null),
  });
  merge(r);
  plan = r.plan as TrainingPlan;
  const missed = adaptForMissedLongRuns(plan, input.progress, { ...input, asOf });
  merge(missed);
  plan = missed.plan as TrainingPlan;
  // Last, so no earlier rule can put a run back on the day.
  const injury = adaptForInjury(plan, input.progress, { ...input, asOf });
  merge(injury);
  plan = injury.plan as TrainingPlan;
  return {
    date: asOf,
    planned,
    today: todaySessions(plan, asOf),
    plan,
    gap,
    illness: ill.kind,
    deferred: r.deferred,
    deload: r.deload,
    halted: false,
    reasons,
    changes: [...changes.values()].sort((a, b) => a.date.localeCompare(b.date)),
    vdot: g.vdot,
    predictionWidenPct: g.predictionWidenPct,
    ...(g.suggestedGoalSec !== undefined ? { suggestedGoalSec: g.suggestedGoalSec } : {}),
    ...(g.moveRace ? { moveRace: g.moveRace } : {}),
    checkpoint,
  };
}

/**
 * @internal The day-editing helpers the plan edits share (`plan-keep.ts`,
 * `plan-edit.ts`, `pain.ts`). One object, so none of these general names
 * joins the package's public exports.
 */
export const planEditKit = {
  ranEntries,
  isRun,
  easyInstead,
  scaledSession,
  restInstead,
  daysByDate,
  editable,
  applyEdits,
  dropExtraLongRuns,
  dropLongRunsNearRace,
  fitExtraLongRuns,
  runsEnoughNow,
  isLongRunBreak,
  realRuns,
  breaksOf,
  easeAfterLongRuns,
  withoutLongRunMark,
  runMetres,
  finalize,
  fitPass,
  diffChanges,
  stampRevision,
  guardCtx,
  boundedSession,
  asksMore,
  longRunAhead,
  easeHeldDays,
  noMoreInFullWeeks,
  keepFewRuns,
  keepSavedDays,
  addsFindings,
  onReturnFromBreak,
};
/** @internal Per-date session edits, with the reason for each. */
export type PlanDayEdits = Edits;
