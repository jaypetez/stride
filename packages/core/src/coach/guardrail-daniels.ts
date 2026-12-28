/**
 * Evidence-based load guardrails for `methodology: 'daniels'` plans (PLAN-013).
 *
 * Stride's legacy ramp guard is weekly (TSS ratio or CTL rise). The evidence
 * points at single sessions instead: in Garmin-RUNSAFE (Frandsen et al. 2025,
 * Br J Sports Med 59:1203-10; 588,071 sessions) weekly ratios and ACWR showed
 * no positive association with injury, while one run more than 10% longer than
 * the longest run of the previous 30 days raised the injury hazard (HRR 1.64
 * for +10-30%, 2.28 above +100%). The 10% weekly rule did not prevent injury
 * either (Buist et al. 2008, n = 532).
 *
 * Rules, each with its evidence rating in {@link LOAD_GUARDRAIL_POLICY}:
 * - single-run spike (moderate, error with repair),
 * - hard-day spacing (moderate, error with repair),
 * - two-week volume, deload cadence, Z1 time share (weak, warnings only).
 *
 * ACWR is deliberately NOT used to fail or repair a plan.
 *
 * Every number is computed here, deterministically. Legacy plans (no
 * `methodology`) never reach the load rules, so `guardrail.json` is unchanged.
 *
 * The second half of the module holds Daniels' per-session intensity caps
 * (PLAN-012, DRF4 ch. 4): T/I/R/M volume, I/R bouts and recoveries on sessions
 * with structured `steps`, and the long-run cap on Daniels plans, each with a
 * repair that trims the work.
 */
import type {
  EvidenceStrength,
  GuardrailViolation,
  PlanDay,
  PlanWeek,
  SimpleStep,
  TrainingPlan,
  Units,
  WorkoutStep,
  WorkoutSuggestion,
} from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from '../science/dates';
import {
  EXTRA_LONG_RUN_FRACTION,
  EXTRA_LONG_RUN_MAX_M,
  EXTRA_LONG_RUN_MAX_SEC,
  EXTRA_LONG_RUN_MIN_DAYS_OUT,
  EXTRA_LONG_RUN_NEXT_WEEK_FRACTION,
  EXTRA_LONG_RUN_NEXT_WEEK_TOLERANCE,
} from './extra-long-runs';
import {
  carryPaceAnchors,
  makeSession,
  rescaleSession,
  resolveRaceDistanceM,
  thresholdFromSession,
} from './planner';
import {
  describeSteps,
  planDisplayUnits,
  type StepAmount,
  sessionTotals,
  stepAmount,
  withSteps,
} from './steps';
import { I_BOUT_LIMIT_SEC, R_BOUT_LIMIT_SEC } from './workouts';

// --- Constants (each with its source and evidence) ---

/**
 * A planned run may be at most 1.10 x the longest run of the previous
 * {@link SINGLE_RUN_SPIKE_WINDOW_DAYS} days. Frandsen et al. 2025 (Garmin-RUNSAFE,
 * Br J Sports Med 59:1203-10): > +10% raised injury hazard (HRR 1.64). Moderate evidence.
 */
export const SINGLE_RUN_SPIKE_MAX_RATIO = 1.1;
/** Look-back window for the longest run (Frandsen et al. 2025: 30 days). */
export const SINGLE_RUN_SPIKE_WINDOW_DAYS = 30;
/**
 * Engineering default: when 10% of the longest run is under 1 km, +1 km is
 * still allowed (so 4.2 km may go to 5.2 km). Frandsen et al. 2025 give no
 * small-number guidance; this keeps short-run progressions practical.
 */
export const SINGLE_RUN_SPIKE_FLOOR_M = 1000;
/** Metres of rounding slack when comparing a run with its limit (engineering default). */
export const SINGLE_RUN_SPIKE_TOLERANCE_M = 1;

/**
 * Minimum hours between two Z3 (I/R) sessions. Stanley et al. 2013 (Sports Med
 * 43:1259-77): parasympathetic recovery takes ~48 h after high-intensity work.
 * Moderate evidence.
 */
export const Z3_MIN_GAP_HOURS = 48;
/**
 * Minimum hours after a Z2 (M/T) session before the next hard session.
 * Stanley et al. 2013: recovery is ~24 h after threshold work. Moderate evidence.
 */
export const Z2_MIN_GAP_HOURS = 24;
/**
 * Engineering default: a long run longer than 90 min counts as a hard session
 * (as does one with M/T work). Source: PLAN-013 backlog decision, after
 * Stanley et al. 2013 (prolonged Z1 work also delays recovery).
 */
export const HARD_LONG_RUN_MIN_SEC = 90 * 60;

/**
 * Two-week running volume may be at most 1.30 x the previous two weeks.
 * Nielsen et al. 2014 (J Orthop Sports Phys Ther 44:739-47): > 30% progression
 * over 2 weeks, HR 1.59, p = 0.07. Weak evidence, so a warning only.
 */
export const TWO_WEEK_VOLUME_MAX_RATIO = 1.3;
/**
 * Engineering default: a week counts as a deload when its volume is at least
 * 15% below the highest week of the current loading streak. Source: common
 * 3:1 periodisation practice; no trial evidence. Weak, a warning only.
 */
export const DELOAD_MIN_DROP = 0.15;
/**
 * Engineering default: at most 3 consecutive loading weeks before a deload
 * week. Source: common 3:1 periodisation practice. Weak, a warning only.
 */
export const MAX_CONSECUTIVE_LOADING_WEEKS = 3;
/**
 * Z1 (E, jog, walk) time should be at least 70% of a week's running time.
 * Seiler 2010 (Int J Sports Physiol Perform 5:276-91) and Rosenblat et al. 2025
 * (polarized ~ pyramidal). Weak evidence, a warning only.
 */
export const MIN_Z1_TIME_SHARE = 0.7;

// --- Policy ---

/** One rule of the load policy: how hard it bites, how good its evidence is, and where it comes from. */
export interface GuardrailPolicyEntry {
  severity: GuardrailViolation['severity'];
  evidence: EvidenceStrength;
  source: string;
}

/**
 * Every tunable number of the load guardrail, next to its strength rating, so
 * a later change can tune the weak warnings without touching the errors.
 */
export interface GuardrailPolicy {
  singleRunSpike: GuardrailPolicyEntry & { maxRatio: number; windowDays: number; floorM: number };
  hardDaySpacing: GuardrailPolicyEntry & {
    z3MinGapHours: number;
    z2MinGapHours: number;
    hardLongRunMinSec: number;
  };
  twoWeekVolume: GuardrailPolicyEntry & { maxRatio: number };
  deloadCadence: GuardrailPolicyEntry & { minDrop: number; maxConsecutiveLoadingWeeks: number };
  intensityDistribution: GuardrailPolicyEntry & { minZ1Share: number };
}

export const LOAD_GUARDRAIL_POLICY: GuardrailPolicy = {
  singleRunSpike: {
    severity: 'error',
    evidence: 'moderate',
    source: 'Frandsen et al. 2025, Br J Sports Med 59:1203-10 (Garmin-RUNSAFE)',
    maxRatio: SINGLE_RUN_SPIKE_MAX_RATIO,
    windowDays: SINGLE_RUN_SPIKE_WINDOW_DAYS,
    floorM: SINGLE_RUN_SPIKE_FLOOR_M,
  },
  hardDaySpacing: {
    severity: 'error',
    evidence: 'moderate',
    source: 'Stanley et al. 2013, Sports Med 43:1259-77',
    z3MinGapHours: Z3_MIN_GAP_HOURS,
    z2MinGapHours: Z2_MIN_GAP_HOURS,
    hardLongRunMinSec: HARD_LONG_RUN_MIN_SEC,
  },
  twoWeekVolume: {
    severity: 'warning',
    evidence: 'weak',
    source: 'Nielsen et al. 2014, J Orthop Sports Phys Ther 44:739-47',
    maxRatio: TWO_WEEK_VOLUME_MAX_RATIO,
  },
  deloadCadence: {
    severity: 'warning',
    evidence: 'weak',
    source: 'engineering default (3:1 periodisation practice)',
    minDrop: DELOAD_MIN_DROP,
    maxConsecutiveLoadingWeeks: MAX_CONSECUTIVE_LOADING_WEEKS,
  },
  intensityDistribution: {
    severity: 'warning',
    evidence: 'weak',
    source: 'Seiler 2010, Int J Sports Physiol Perform 5:276-91; Rosenblat et al. 2025',
    minZ1Share: MIN_Z1_TIME_SHARE,
  },
};

/** Stable rule codes of the load guardrail. */
export const LOAD_RULES = {
  singleRunSpike: 'load.single_run_spike',
  z3Spacing: 'load.z3_spacing',
  z2Spacing: 'load.z2_spacing',
  backToBackQ: 'load.back_to_back_q',
  longAfterQuality: 'load.long_after_quality',
  twoWeekVolume: 'load.two_week_volume',
  deloadCadence: 'load.deload_cadence',
  z1Share: 'load.z1_share',
} as const;

/** A completed run before (or during) the plan, e.g. a `DailyLoad` day. */
export interface RecentRun {
  /** YYYY-MM-DD. */
  date: string;
  distanceM: number;
  /** #1219: a race; it does not count for the option for longer long runs. */
  race?: boolean;
}

/** Athlete context for the load guardrail. */
export interface LoadGuardrailContext {
  /**
   * Completed runs (or daily totals, e.g. the `DailyLoad` series) used as the
   * spike baseline alongside the plan's own earlier sessions. A daily total
   * stands in for that day's longest run.
   */
  recentRuns?: readonly RecentRun[];
}

// --- Session classification ---

/** Hard-session zone: Z3 = I/R work, Z2 = M/T work (or a hard long run). */
export type HardZone = 'z2' | 'z3';

function hasAmount(a: StepAmount): boolean {
  return a.distanceM > 0 || a.durationSec > 0;
}

function isRun(s: WorkoutSuggestion): boolean {
  return s.type !== 'rest' && s.type !== 'cross_training';
}

/** A session's distance in metres: its target, else its step totals. */
export function sessionDistanceM(s: WorkoutSuggestion): number {
  if (s.targetDistanceM !== undefined) return s.targetDistanceM;
  return s.steps ? sessionTotals(s.steps).distanceM : 0;
}

/**
 * The hard zone of a session, if any. Structured sessions are classified by
 * their steps (any I/R -> Z3, else any M/T -> Z2); legacy sessions by type
 * (interval, repetition, race -> Z3; tempo, threshold -> Z2). A long run is
 * also hard (Z2) when it is longer than `hardLongRunMinSec`.
 */
export function sessionHardZone(
  s: WorkoutSuggestion,
  policy: GuardrailPolicy = LOAD_GUARDRAIL_POLICY,
): HardZone | undefined {
  if (!isRun(s)) return undefined;
  if (s.steps && s.steps.length > 0) {
    const b = sessionTotals(s.steps).byIntensity;
    if (hasAmount(b.I) || hasAmount(b.R)) return 'z3';
    if (hasAmount(b.M) || hasAmount(b.T)) return 'z2';
  } else if (s.type === 'interval' || s.type === 'repetition' || s.type === 'race') {
    return 'z3';
  } else if (s.type === 'tempo' || s.type === 'threshold') {
    return 'z2';
  }
  if (s.type === 'long' && (s.targetDurationSec ?? 0) > policy.hardDaySpacing.hardLongRunMinSec) {
    return 'z2';
  }
  return undefined;
}

/** A quality (Q) session: hard, and not a long run. */
function isQuality(s: WorkoutSuggestion, policy: GuardrailPolicy): boolean {
  return s.type !== 'long' && sessionHardZone(s, policy) !== undefined;
}

/** The days a repair may change. The others are over and count as they are (#1306). */
export type FreeDays = (week: PlanWeek, day: PlanDay) => boolean;

/** Whether a repair may change a day of `week`. */
export const hasFreeDay = (week: PlanWeek, free: FreeDays) => week.days.some((d) => free(week, d));

// --- Plan timeline ---

interface Slot {
  /** Index into the sorted weeks / days / sessions. */
  wi: number;
  di: number;
  si: number;
  week: PlanWeek;
  day: PlanDay;
  session: WorkoutSuggestion;
  /** Days from week 1 day 1 (= plan.startDate). */
  abs: number;
}

function sortedWeeks(plan: TrainingPlan): PlanWeek[] {
  return [...plan.weeks]
    .sort((a, b) => a.weekNumber - b.weekNumber)
    .map((w) => ({ ...w, days: [...w.days].sort((a, b) => a.day - b.day) }));
}

function timeline(weeks: PlanWeek[]): Slot[] {
  const slots: Slot[] = [];
  for (const [wi, week] of weeks.entries()) {
    for (const [di, day] of week.days.entries()) {
      for (const [si, session] of day.sessions.entries()) {
        slots.push({
          wi,
          di,
          si,
          week,
          day,
          session,
          abs: (week.weekNumber - 1) * 7 + (day.day - 1),
        });
      }
    }
  }
  return slots;
}

function where(slot: Slot): string {
  return `week ${slot.week.weekNumber} day ${slot.day.day}`;
}

function km(m: number): string {
  return (m / 1000).toFixed(1);
}

function violation(
  rule: string,
  entry: GuardrailPolicyEntry,
  message: string,
  weekNumber?: number,
): GuardrailViolation {
  return { rule, severity: entry.severity, evidence: entry.evidence, weekNumber, message };
}

// --- Single-run spike ---

/**
 * The longest a run may be given the longest run of the previous 30 days:
 * `prior + max((maxRatio - 1) * prior, floorM)`.
 */
export function singleRunLimitM(
  priorMaxM: number,
  policy: GuardrailPolicy = LOAD_GUARDRAIL_POLICY,
): number {
  const p = policy.singleRunSpike;
  return priorMaxM + Math.max((p.maxRatio - 1) * priorMaxM, p.floorM);
}

/** One run checked against its 30-day baseline. */
export interface SpikeCheck {
  weekNumber: number;
  day: number;
  distanceM: number;
  priorMaxM: number;
  limitM: number;
}

/**
 * Walk the plan's runs in calendar order and find each one's baseline: the
 * longest of `recentRuns` and earlier plan runs in the previous `windowDays`.
 * `cap` is called for every run over its limit and may return a replacement
 * distance (repair); later baselines then use it. Race sessions are never
 * capped but count towards later baselines. Runs with no baseline are skipped.
 */
function walkSpikes(
  weeks: PlanWeek[],
  plan: TrainingPlan,
  ctx: LoadGuardrailContext,
  policy: GuardrailPolicy,
  onSpike: (slot: Slot, check: SpikeCheck) => number,
): void {
  const window = policy.singleRunSpike.windowDays;
  const history: Array<{ abs: number; distanceM: number }> = (ctx.recentRuns ?? [])
    .filter((r) => r.distanceM > 0)
    .map((r) => ({ abs: daysBetween(plan.startDate, r.date), distanceM: r.distanceM }));
  const planRuns: Array<{ abs: number; distanceM: number }> = [];

  for (const slot of timeline(weeks)) {
    if (!isRun(slot.session)) continue;
    let distanceM = sessionDistanceM(slot.session);
    if (distanceM <= 0) continue;
    const inWindow = (r: { abs: number }) => r.abs < slot.abs && r.abs >= slot.abs - window;
    const prior = [...history, ...planRuns].filter(inWindow).map((r) => r.distanceM);
    if (prior.length > 0 && slot.session.type !== 'race') {
      const priorMaxM = Math.max(...prior);
      const limitM = singleRunLimitM(priorMaxM, policy);
      if (distanceM > limitM + SINGLE_RUN_SPIKE_TOLERANCE_M) {
        distanceM = onSpike(slot, {
          weekNumber: slot.week.weekNumber,
          day: slot.day.day,
          distanceM,
          priorMaxM,
          limitM,
        });
      }
    }
    planRuns.push({ abs: slot.abs, distanceM });
  }
}

/** Every run over its single-run spike limit (no repair). */
export function singleRunSpikes(
  plan: TrainingPlan,
  ctx: LoadGuardrailContext = {},
  policy: GuardrailPolicy = LOAD_GUARDRAIL_POLICY,
): SpikeCheck[] {
  const out: SpikeCheck[] = [];
  walkSpikes(sortedWeeks(plan), plan, ctx, policy, (_slot, check) => {
    out.push(check);
    return check.distanceM;
  });
  return out;
}

function spikeMessage(c: SpikeCheck, policy: GuardrailPolicy): string {
  const pct = ((c.distanceM / c.priorMaxM - 1) * 100).toFixed(1);
  const p = policy.singleRunSpike;
  return `Week ${c.weekNumber} day ${c.day}: a ${km(c.distanceM)} km run is ${pct}% longer than the longest run of the previous ${p.windowDays} days (${km(c.priorMaxM)} km); the limit is ${km(c.limitM)} km (+${Math.round((p.maxRatio - 1) * 100)}%, at least +${km(p.floorM)} km).`;
}

/**
 * Shrink a session so its distance is at most `limitM`, re-deriving it in code
 * (`rescaleSession`; steps are dropped because they no longer fit). A session
 * without a duration gets its distance set directly.
 */
export function capSessionDistance(
  s: WorkoutSuggestion,
  limitM: number,
  why = 'to stay within +10% of your longest run in the last 30 days',
): WorkoutSuggestion {
  const rationale = `${s.rationale} Capped at ${km(limitM)} km ${why}.`;
  const distanceM = sessionDistanceM(s);
  const durationSec = s.targetDurationSec ?? 0;
  // The speed the re-derived session will run at (its own pace may differ from
  // the step totals), so the cap lands just under the limit.
  const probe = durationSec > 0 ? rescaleSession(s, durationSec / 60) : undefined;
  const speed =
    probe && (probe.targetDurationSec ?? 0) > 0
      ? (probe.targetDistanceM ?? 0) / (probe.targetDurationSec ?? 1)
      : 0;
  if (speed > 0 && distanceM > 0) {
    let sec = Math.floor(limitM / speed);
    for (let iter = 0; iter < 50 && sec > 0; iter++) {
      const next = rescaleSession(s, sec / 60);
      const d = next.targetDistanceM ?? 0;
      if (d <= limitM + SINGLE_RUN_SPIKE_TOLERANCE_M) return { ...next, rationale };
      sec = Math.min(sec - 1, Math.floor((sec * limitM) / d));
    }
  }
  const { steps: _steps, ...rest } = s;
  return { ...rest, targetDistanceM: Math.floor(limitM), rationale };
}

// --- Hard-day spacing ---

interface SpacingIssue {
  rule: string;
  /** The session the repair downgrades to easy. */
  fix: Slot;
  message: string;
  weekNumber: number;
}

function isRaceWeek(week: PlanWeek): boolean {
  return week.days.some((d) => d.sessions.some((s) => s.type === 'race'));
}

/**
 * Daniels' explicit back-to-back Q pattern (DRF4 ch. 10): an I (Z3) quality
 * session then a T (Z2) quality session the next day, both in one race week
 * that sets `allowBackToBackQ`.
 */
function isAllowedBackToBackQ(prev: Slot, next: Slot, policy: GuardrailPolicy): boolean {
  return (
    prev.week === next.week &&
    next.week.allowBackToBackQ === true &&
    isRaceWeek(next.week) &&
    isQuality(prev.session, policy) &&
    isQuality(next.session, policy) &&
    sessionHardZone(prev.session, policy) === 'z3' &&
    sessionHardZone(next.session, policy) === 'z2'
  );
}

function spacingIssues(weeks: PlanWeek[], policy: GuardrailPolicy): SpacingIssue[] {
  const p = policy.hardDaySpacing;
  const z3GapDays = p.z3MinGapHours / 24;
  const z2GapDays = p.z2MinGapHours / 24;
  const slots = timeline(weeks);
  const issues: SpacingIssue[] = [];

  // No long run (hard or not) the day after a quality session: downgrade the quality one.
  const longAfter = new Set<Slot>();
  for (const next of slots) {
    if (next.session.type !== 'long') continue;
    const prev = slots.find((s) => s.abs === next.abs - 1 && isQuality(s.session, policy));
    if (!prev) continue;
    longAfter.add(next);
    issues.push({
      rule: LOAD_RULES.longAfterQuality,
      fix: prev.session.type === 'race' ? next : prev,
      weekNumber: next.week.weekNumber,
      message: `A long run on ${where(next)} follows a quality session on ${where(prev)}; put an easy day or rest between them.`,
    });
  }

  const hard = slots.filter((s) => sessionHardZone(s.session, policy) !== undefined);
  for (let i = 1; i < hard.length; i++) {
    const prev = hard[i - 1];
    const next = hard[i];
    if (longAfter.has(next) && next.abs - prev.abs === 1 && isQuality(prev.session, policy)) {
      continue;
    }
    const gap = next.abs - prev.abs;
    const prevZone = sessionHardZone(prev.session, policy);
    const nextZone = sessionHardZone(next.session, policy);
    // A race stays: the session before it gives way.
    const fix = next.session.type === 'race' ? prev : next;
    const base = { fix, weekNumber: next.week.weekNumber };
    if (prevZone === 'z3' && nextZone === 'z3' && gap < z3GapDays) {
      issues.push({
        ...base,
        rule: LOAD_RULES.z3Spacing,
        message: `Z3 (I/R) sessions on ${where(prev)} and ${where(next)} are ${gap * 24} h apart; allow at least ${p.z3MinGapHours} h.`,
      });
    } else if (gap < z2GapDays) {
      issues.push({
        ...base,
        rule: LOAD_RULES.z2Spacing,
        message: `Two hard sessions on ${where(next)}; allow at least ${p.z2MinGapHours} h after a hard session.`,
      });
    } else if (gap < 2 && !isAllowedBackToBackQ(prev, next, policy)) {
      issues.push({
        ...base,
        rule: LOAD_RULES.backToBackQ,
        message: `Hard sessions on consecutive days (${where(prev)} and ${where(next)}); back-to-back Q days are only allowed as Daniels' race-week I-then-T pattern.`,
      });
    }
  }
  return issues.sort((a, b) => a.fix.abs - b.fix.abs || a.fix.si - b.fix.si);
}

function downgradeToEasy(
  s: WorkoutSuggestion,
  rationale = 'Downgraded to easy to keep hard sessions spaced (48 h after I/R, no long run after a quality day).',
): WorkoutSuggestion {
  return carryPaceAnchors(
    s,
    makeSession('easy', (s.targetDurationSec ?? 2700) / 60, thresholdFromSession(s), {
      date: s.date,
      rationale,
      ...(s.vdot !== undefined ? { vdot: s.vdot } : {}),
    }),
  );
}

// --- Weekly warnings ---

function weekVolumeM(week: PlanWeek): number {
  return week.days.reduce(
    (a, d) => a + d.sessions.filter(isRun).reduce((b, s) => b + sessionDistanceM(s), 0),
    0,
  );
}

/**
 * A week's running time in Z1 (E, jog and walk steps; easy, long and recovery
 * runs without steps) and in Z2/Z3 (M, T, I, R steps; the whole duration of a
 * legacy quality or race session, warm-up included).
 */
export function weekZoneTimeSec(week: PlanWeek): { z1Sec: number; hardSec: number } {
  let z1Sec = 0;
  let hardSec = 0;
  for (const s of week.days.flatMap((d) => d.sessions).filter(isRun)) {
    if (s.steps && s.steps.length > 0) {
      const b = sessionTotals(s.steps).byIntensity;
      z1Sec += b.E.durationSec + b.jog.durationSec + b.walk.durationSec;
      hardSec += b.M.durationSec + b.T.durationSec + b.I.durationSec + b.R.durationSec;
    } else if (s.type === 'easy' || s.type === 'long' || s.type === 'recovery') {
      z1Sec += s.targetDurationSec ?? 0;
    } else {
      hardSec += s.targetDurationSec ?? 0;
    }
  }
  return { z1Sec, hardSec };
}

function isLoadingPhase(week: PlanWeek): boolean {
  return week.phase !== 'recovery' && week.phase !== 'taper';
}

function weeklyWarnings(weeks: PlanWeek[], policy: GuardrailPolicy): GuardrailViolation[] {
  const out: GuardrailViolation[] = [];
  const volume = new Map(weeks.map((w) => [w.weekNumber, weekVolumeM(w)]));

  // Two-week volume: weeks n-1..n vs n-3..n-2.
  const tw = policy.twoWeekVolume;
  for (const w of weeks) {
    const n = w.weekNumber;
    const vols = [n - 3, n - 2, n - 1, n].map((k) => volume.get(k));
    if (vols.some((v) => v === undefined)) continue;
    const [a, b, c, d] = vols as number[];
    const prior = a + b;
    const recent = c + d;
    if (prior > 0 && recent > prior * tw.maxRatio) {
      out.push(
        violation(
          LOAD_RULES.twoWeekVolume,
          tw,
          `Weeks ${n - 1}-${n} total ${km(recent)} km, ${Math.round((recent / prior - 1) * 100)}% over weeks ${n - 3}-${n - 2} (${km(prior)} km); keep 2-week growth within ${Math.round((tw.maxRatio - 1) * 100)}%.`,
          n,
        ),
      );
    }
  }

  // Deload cadence: a streak of loading weeks without a week >= minDrop below its peak.
  const dl = policy.deloadCadence;
  let streak = 0;
  let peak = 0;
  for (const w of weeks) {
    const v = volume.get(w.weekNumber) ?? 0;
    if (streak > 0 && v <= peak * (1 - dl.minDrop)) {
      streak = 0;
      peak = 0;
      continue;
    }
    if (!isLoadingPhase(w)) continue;
    streak++;
    peak = Math.max(peak, v);
    if (streak === dl.maxConsecutiveLoadingWeeks + 1) {
      out.push(
        violation(
          LOAD_RULES.deloadCadence,
          dl,
          `Week ${w.weekNumber} is the ${streak}th loading week in a row; plan a week at least ${Math.round(dl.minDrop * 100)}% lighter every ${dl.maxConsecutiveLoadingWeeks + 1} weeks.`,
          w.weekNumber,
        ),
      );
    }
  }

  // Intensity distribution: Z1 share of running time.
  const id = policy.intensityDistribution;
  for (const w of weeks) {
    const { z1Sec, hardSec } = weekZoneTimeSec(w);
    const total = z1Sec + hardSec;
    if (total <= 0) continue;
    const share = z1Sec / total;
    if (share < id.minZ1Share) {
      out.push(
        violation(
          LOAD_RULES.z1Share,
          id,
          `Week ${w.weekNumber} has ${Math.round(share * 100)}% of running time in Z1 (easy); aim for at least ${Math.round(id.minZ1Share * 100)}%.`,
          w.weekNumber,
        ),
      );
    }
  }
  return out;
}

// --- Public entry points ---

/**
 * All load-guardrail findings for a plan: single-run spikes and hard-day
 * spacing (errors) and the weekly warnings. Used by `validatePlan` for
 * `methodology: 'daniels'` plans.
 */
export function validateDanielsLoad(
  plan: TrainingPlan,
  ctx: LoadGuardrailContext = {},
  policy: GuardrailPolicy = LOAD_GUARDRAIL_POLICY,
): GuardrailViolation[] {
  const weeks = sortedWeeks(plan);
  const out: GuardrailViolation[] = [];
  for (const c of singleRunSpikes(plan, ctx, policy)) {
    out.push(
      violation(
        LOAD_RULES.singleRunSpike,
        policy.singleRunSpike,
        spikeMessage(c, policy),
        c.weekNumber,
      ),
    );
  }
  for (const issue of spacingIssues(weeks, policy)) {
    out.push(violation(issue.rule, policy.hardDaySpacing, issue.message, issue.weekNumber));
  }
  out.push(...weeklyWarnings(weeks, policy));
  return out;
}

function replaceSession(
  weeks: PlanWeek[],
  slot: Pick<Slot, 'wi' | 'di' | 'si'>,
  next: WorkoutSuggestion,
): void {
  const week = weeks[slot.wi];
  const days = week.days.map((d, di) =>
    di === slot.di ? { ...d, sessions: d.sessions.map((s, si) => (si === slot.si ? next : s)) } : d,
  );
  weeks[slot.wi] = { ...week, days };
}

/**
 * Repair the error-level load findings: (1) downgrade a session to easy (the
 * later of two hard sessions too close together; the quality session before a
 * long run), until spacing is clean; then (2) walk runs in calendar order and
 * cap each spike at its limit. Warnings are never repaired. Week totals are not
 * recomputed here (`repairPlan` does that). Only the `free` days change.
 */
export function repairDanielsLoad(
  plan: TrainingPlan,
  ctx: LoadGuardrailContext = {},
  policy: GuardrailPolicy = LOAD_GUARDRAIL_POLICY,
  free: FreeDays = () => true,
): { plan: TrainingPlan; fixed: GuardrailViolation[] } {
  const fixed: GuardrailViolation[] = [];
  const weeks = sortedWeeks(plan);

  if (policy.hardDaySpacing.severity === 'error') {
    const maxIters = timeline(weeks).length + 1;
    for (let iter = 0; iter < maxIters; iter++) {
      const issue = spacingIssues(weeks, policy).find(
        (x) => x.fix.session.type !== 'race' && free(x.fix.week, x.fix.day),
      );
      if (!issue) break;
      replaceSession(weeks, issue.fix, downgradeToEasy(issue.fix.session));
      fixed.push(
        violation(
          issue.rule,
          policy.hardDaySpacing,
          `Repaired: converted ${where(issue.fix)} to an easy run.`,
          issue.fix.week.weekNumber,
        ),
      );
    }
  }

  if (policy.singleRunSpike.severity === 'error') {
    const caps: Array<{ slot: Slot; session: WorkoutSuggestion; check: SpikeCheck }> = [];
    walkSpikes(weeks, plan, ctx, policy, (slot, check) => {
      if (!free(slot.week, slot.day)) return check.distanceM;
      const capped = capSessionDistance(slot.session, check.limitM);
      caps.push({ slot, session: capped, check });
      return sessionDistanceM(capped);
    });
    for (const { slot, session, check } of caps) {
      replaceSession(weeks, slot, session);
      fixed.push(
        violation(
          LOAD_RULES.singleRunSpike,
          policy.singleRunSpike,
          `Repaired: capped the ${where(slot)} run at ${km(sessionDistanceM(session))} km (limit ${km(check.limitM)} km).`,
          check.weekNumber,
        ),
      );
    }
  }

  return { plan: { ...plan, weeks }, fixed };
}

// ---------------------------------------------------------------------------
// Daniels per-session intensity caps (PLAN-012)
// ---------------------------------------------------------------------------
//
// J. Daniels, *Daniels' Running Formula* 4th ed. (DRF4) ch. 4 and 16. "Weekly"
// is the week's planned distance (the sum of its runs). Work volume comes from
// the session's structured `steps`, so the step caps only apply to sessions
// with steps; the long-run cap only applies to `methodology: 'daniels'` plans.
// Legacy plans (no steps, no methodology) never trigger any of them, so
// `guardrail.json` is unchanged.

const METERS_PER_MILE = 1609.344;

/** Below this weekly volume the long run may be 30% of the week (else 25%). DRF4 ch. 4. */
export const LONG_RUN_LOW_VOLUME_KM = 64;
/** Long-run share of the week when the week is under {@link LONG_RUN_LOW_VOLUME_KM}. */
export const LONG_RUN_FRACTION_LOW_VOLUME = 0.3;
/** Long-run share of the week from {@link LONG_RUN_LOW_VOLUME_KM} up. */
export const LONG_RUN_FRACTION = 0.25;
/** A long run never exceeds 150 min, "even if preparing for a marathon" (DRF4 ch. 4). */
export const LONG_RUN_MAX_SEC = 150 * 60;
/** One session's M running: at most 29 km, ... */
export const M_SESSION_MAX_M = 29_000;
/** ... 20% of the week (30% under {@link LONG_RUN_LOW_VOLUME_KM}) ... */
export const M_SESSION_FRACTION = 0.2;
export const M_SESSION_FRACTION_LOW_VOLUME = 0.3;
/** ... and 110 min. DRF4 ch. 4. */
export const M_SESSION_MAX_SEC = 110 * 60;
/** One session's T running: at most 10% of the week, ... */
export const T_SESSION_FRACTION = 0.1;
/** ... but anyone may run a steady 20 min of T ... */
export const T_STEADY_FLOOR_SEC = 20 * 60;
/** ... or 30 min as cruise intervals (two or more T bouts), ... */
export const T_CRUISE_FLOOR_SEC = 30 * 60;
/** ... and never more than 24 km. DRF4 ch. 4. */
export const T_SESSION_MAX_M = 24_000;
/** One session's I (and H) running: at most 10 km and 8% of the week. DRF4 ch. 4. */
export const I_SESSION_MAX_M = 10_000;
export const I_SESSION_FRACTION = 0.08;
/** H (hard by time) counts 5 min as 1 mile of I volume (DRF4 ch. 4). */
export const H_SEC_PER_MILE = 300;
/** At most two I sessions a week (DRF4 ch. 4). */
export const I_MAX_SESSIONS_PER_WEEK = 2;
/** One session's R running: at most 8 km and 5% of the week. DRF4 ch. 4. */
export const R_SESSION_MAX_M = 8000;
export const R_SESSION_FRACTION = 0.05;
/** R recovery: at least 2 x the rep's time, or the same distance jogged. DRF4 ch. 4. */
export const R_RECOVERY_MIN_RATIO = 2;
/** I and R in one session: each at most half its stand-alone cap. */
export const COMBINED_IR_FACTOR = 0.5;
/** An E run should last at least 30 min (DRF4 ch. 4); shorter is a warning. */
export const E_RUN_MIN_SEC = 30 * 60;
/**
 * "Perfectly fine to go a little outside the recommended ranges now and then"
 * (DRF4): bout lengths and I/R recoveries get 10% slack. Engineering default.
 */
export const BOUT_TOLERANCE = 0.1;
/**
 * Engineering default: an R step prescribed by time of at most 30 s is a stride
 * (DRF4: 15-20 s), part of a warm-up or an E run, not R work. Strides do not
 * count toward any cap.
 */
export const STRIDE_MAX_SEC = 30;
/** Metres of rounding slack when comparing a volume with its cap (engineering default). */
export const CAP_TOLERANCE_M = 1;

/** Every number of the session caps, for goldens and tuning. */
export const DANIELS_CAP_POLICY = {
  source: "J. Daniels, Daniels' Running Formula 4th ed., ch. 4 and 16",
  longRun: {
    lowVolumeKm: LONG_RUN_LOW_VOLUME_KM,
    fractionLowVolume: LONG_RUN_FRACTION_LOW_VOLUME,
    fraction: LONG_RUN_FRACTION,
    maxSec: LONG_RUN_MAX_SEC,
  },
  m: {
    maxM: M_SESSION_MAX_M,
    fraction: M_SESSION_FRACTION,
    fractionLowVolume: M_SESSION_FRACTION_LOW_VOLUME,
    maxSec: M_SESSION_MAX_SEC,
  },
  t: {
    fraction: T_SESSION_FRACTION,
    steadyFloorSec: T_STEADY_FLOOR_SEC,
    cruiseFloorSec: T_CRUISE_FLOOR_SEC,
    maxM: T_SESSION_MAX_M,
  },
  i: {
    maxM: I_SESSION_MAX_M,
    fraction: I_SESSION_FRACTION,
    boutMaxSec: I_BOUT_LIMIT_SEC,
    hSecPerMile: H_SEC_PER_MILE,
    maxSessionsPerWeek: I_MAX_SESSIONS_PER_WEEK,
  },
  r: {
    maxM: R_SESSION_MAX_M,
    fraction: R_SESSION_FRACTION,
    boutMaxSec: R_BOUT_LIMIT_SEC,
    recoveryMinRatio: R_RECOVERY_MIN_RATIO,
    strideMaxSec: STRIDE_MAX_SEC,
  },
  combinedIrFactor: COMBINED_IR_FACTOR,
  eRunMinSec: E_RUN_MIN_SEC,
  boutTolerance: BOUT_TOLERANCE,
  capToleranceM: CAP_TOLERANCE_M,
} as const;

/** Stable rule codes of the Daniels session caps. */
export const CAP_RULES = {
  longCap: 'daniels.long_cap',
  longTime: 'daniels.long_time',
  longRecovery: 'daniels.long_recovery',
  mCap: 'daniels.m_cap',
  mTime: 'daniels.m_time',
  tCap: 'daniels.t_cap',
  iCap: 'daniels.i_cap',
  iBout: 'daniels.i_bout',
  iRecovery: 'daniels.i_recovery',
  iSessions: 'daniels.i_sessions',
  rCap: 'daniels.r_cap',
  rBout: 'daniels.r_bout',
  rRecovery: 'daniels.r_recovery',
  irCombined: 'daniels.ir_combined',
  eMin: 'daniels.e_min',
} as const;

/** The volume caps for one week, in metres (the T time floor is per session). */
export interface DanielsVolumeCaps {
  weeklyM: number;
  longM: number;
  longSec: number;
  mM: number;
  mSec: number;
  tM: number;
  iM: number;
  rM: number;
}

/** Daniels' per-session volume caps for a week of `weeklyM` metres. */
export function danielsVolumeCaps(weeklyM: number): DanielsVolumeCaps {
  const low = weeklyM < LONG_RUN_LOW_VOLUME_KM * 1000;
  return {
    weeklyM,
    longM: weeklyM * (low ? LONG_RUN_FRACTION_LOW_VOLUME : LONG_RUN_FRACTION),
    longSec: LONG_RUN_MAX_SEC,
    mM: Math.min(
      M_SESSION_MAX_M,
      weeklyM * (low ? M_SESSION_FRACTION_LOW_VOLUME : M_SESSION_FRACTION),
    ),
    mSec: M_SESSION_MAX_SEC,
    tM: Math.min(T_SESSION_MAX_M, weeklyM * T_SESSION_FRACTION),
    iM: Math.min(I_SESSION_MAX_M, weeklyM * I_SESSION_FRACTION),
    rM: Math.min(R_SESSION_MAX_M, weeklyM * R_SESSION_FRACTION),
  };
}

/** The limits of one week's long run. */
export interface LongRunLimits {
  maxM: number;
  maxSec: number;
  /** What `maxM` comes from, as a violation names it: `30% of the 50.0 km week`. */
  over: string;
}

/**
 * A long run's limits in a week of `weeklyM` metres: Daniels' share and 150
 * min, or with `extra` (a week marked for a longer marathon long run, #1219)
 * 40% of the week, 32 km and 180 min.
 */
export function longRunLimits(weeklyM: number, extra = false): LongRunLimits {
  const share = extra ? weeklyM * EXTRA_LONG_RUN_FRACTION : danielsVolumeCaps(weeklyM).longM;
  const pct = extra ? Math.round(EXTRA_LONG_RUN_FRACTION * 100) : longPct(weeklyM);
  const byDistance = extra && EXTRA_LONG_RUN_MAX_M < share;
  return {
    maxM: byDistance ? EXTRA_LONG_RUN_MAX_M : share,
    maxSec: extra ? EXTRA_LONG_RUN_MAX_SEC : LONG_RUN_MAX_SEC,
    over: byDistance ? 'the limit for any week' : `${pct}% of the ${km(weeklyM)} km week`,
  };
}

/** Races longer than this get the marathon programme (`TAPER_CLASS_MAX_M.half`). */
const MARATHON_PLAN_FROM_M = 30_000;

/**
 * Whether the week's long run has the longer limits (#1219): the builder marked
 * it, in a Daniels plan for a marathon. A mark in any other plan counts for
 * nothing.
 */
export function isExtraLongRunWeek(
  plan: Pick<TrainingPlan, 'methodology' | 'kind' | 'goal'>,
  week: Pick<PlanWeek, 'extraLongRun'>,
): boolean {
  return (
    week.extraLongRun === true &&
    plan.methodology === 'daniels' &&
    plan.kind !== 'build' &&
    resolveRaceDistanceM(plan.goal) > MARATHON_PLAN_FROM_M
  );
}

/**
 * Whether the longer limits hold for a long run on `day` of `week`: the week is
 * marked ({@link isExtraLongRunWeek}) and the race is at least
 * {@link EXTRA_LONG_RUN_MIN_DAYS_OUT} days later (#1219).
 */
export function isExtraLongRunDay(plan: TrainingPlan, week: PlanWeek, day: PlanDay): boolean {
  if (!isExtraLongRunWeek(plan, week)) return false;
  const race = plan.goal.date ?? plan.endDate;
  if (!race) return true;
  const date = day.date ?? addDays(plan.startDate, (week.weekNumber - 1) * 7 + day.day - 1);
  return daysBetween(toDateKey(date), toDateKey(race)) >= EXTRA_LONG_RUN_MIN_DAYS_OUT;
}

type WorkIntensity = 'M' | 'T' | 'I' | 'R';
const WORK_INTENSITIES: readonly WorkIntensity[] = ['M', 'T', 'I', 'R'];

/** One intensity's work in a session: cap volume (m), time (s) and number of bouts. */
export interface WorkVolume {
  volumeM: number;
  durationSec: number;
  bouts: number;
}

/** Engineering default: the easy runs of a week after a longer long run keep at least this share of their distance. */
const RECOVERY_WEEK_MIN_EASY_SHARE = 0.5;
/** Bound the loop that eases such a week: its caps shrink with it. */
const RECOVERY_WEEK_ITERS = 12;
const RECOVERY_WEEK_WHY = 'Shortened: an easier week follows a longer long run.';

/** Whether a long run is over the normal limits of its week of `weeklyM` metres. */
function overNormalLong(s: WorkoutSuggestion, weeklyM: number): boolean {
  const normal = longRunLimits(weeklyM);
  return (
    s.type === 'long' &&
    (sessionDistanceM(s) > normal.maxM + CAP_TOLERANCE_M || sessionDurationSec(s) > normal.maxSec)
  );
}

/**
 * The most the week after `week` may hold, metres, when `week` has a longer
 * long run (#1219): 90% of it. Undefined after any other week. A taper week is
 * a recovery week already; the callers leave it out.
 */
export function recoveryWeekMaxM(
  plan: Pick<TrainingPlan, 'methodology' | 'kind' | 'goal'>,
  week: PlanWeek,
): number | undefined {
  if (!isExtraLongRunWeek(plan, week)) return undefined;
  const weeklyM = weekVolumeM(week);
  const longer = week.days.some((d) => d.sessions.some((s) => overNormalLong(s, weeklyM)));
  return longer ? weeklyM * EXTRA_LONG_RUN_NEXT_WEEK_FRACTION : undefined;
}

/** Whether a week of `weekM` metres is over `maxM` ({@link recoveryWeekMaxM}) by more than rounding. */
function overRecoveryWeek(weekM: number, maxM: number): boolean {
  const slack = EXTRA_LONG_RUN_NEXT_WEEK_TOLERANCE / EXTRA_LONG_RUN_NEXT_WEEK_FRACTION;
  return weekM > maxM * (1 + slack);
}

/**
 * Whether the days of `week` that are over (`done`) hold too much by themselves
 * for the week after a longer long run ({@link recoveryWeekMaxM}): no run still
 * ahead can mend that. A plan never has such a week, but a race on another
 * weekday draws the weeks from another day, and runs already done then share a
 * week with others.
 */
export function recoveryWeekOver(
  plan: TrainingPlan,
  week: PlanWeek,
  done: (day: PlanDay) => boolean,
): boolean {
  const before = plan.weeks.find((w) => w.weekNumber === week.weekNumber - 1);
  const maxM = before && recoveryWeekMaxM(plan, before);
  if (maxM === undefined) return false;
  return weekVolumeM({ ...week, days: week.days.filter(done) }) > maxM - LONG_CAP_MARGIN_M;
}

/**
 * `week` with its free easy and recovery runs shortened until it holds at most
 * `maxM` metres, and its quality and long run within the caps of the lighter
 * week. Null when that would take more than half of the easy running, unless
 * `all`: then every free run gives, and quality becomes easy running first.
 */
function easeWeekTo(
  week: PlanWeek,
  maxM: number,
  free: (day: PlanDay) => boolean,
  all = false,
): PlanWeek | null {
  const easy = (s: WorkoutSuggestion) =>
    s.type === 'easy' || s.type === 'recovery' || (all && isRun(s) && s.type !== 'race');
  const edit = (w: PlanWeek, f: (s: WorkoutSuggestion) => WorkoutSuggestion): PlanWeek => ({
    ...w,
    days: w.days.map((d) => (free(d) ? { ...d, sessions: d.sessions.map(f) } : d)),
  });
  const easyM = (w: PlanWeek) =>
    w.days
      .filter(free)
      .flatMap((d) => d.sessions)
      .filter(easy)
      .reduce((t, s) => t + sessionDistanceM(s), 0);
  let out = all
    ? edit(week, (s) =>
        s.type !== 'race' && isQuality(s, LOAD_GUARDRAIL_POLICY)
          ? downgradeToEasy(s, RECOVERY_WEEK_WHY)
          : s,
      )
    : week;
  const least = all ? 0 : easyM(week) * RECOVERY_WEEK_MIN_EASY_SHARE;
  for (let iter = 0; iter < RECOVERY_WEEK_ITERS; iter++) {
    const over = weekVolumeM(out) - maxM;
    if (over <= CAP_TOLERANCE_M) return out;
    const from = easyM(out);
    const to = from - over - LONG_CAP_MARGIN_M;
    if (from <= 0 || to < least) return null;
    out = edit(out, (s) =>
      easy(s) && sessionDistanceM(s) > 0
        ? {
            ...resizeToDistance(s, (sessionDistanceM(s) * to) / from),
            rationale: s.rationale.includes(RECOVERY_WEEK_WHY)
              ? s.rationale
              : `${s.rationale} ${RECOVERY_WEEK_WHY}`,
          }
        : s,
    );
    const weeklyM = weekVolumeM(out);
    out = edit(out, (s) => {
      if (s.type !== 'long') return s.type === 'race' ? s : trimSessionToCaps(s, weeklyM).session;
      const limitM = longRunLimits(weeklyM).maxM - LONG_CAP_MARGIN_M;
      return sessionDistanceM(s) > limitM
        ? capSessionDistance(s, limitM, 'to stay within its share of an easier week')
        : s;
    });
  }
  return weekVolumeM(out) - maxM <= CAP_TOLERANCE_M ? out : null;
}

/** `week` without its mark, its long run back within the normal limits. */
function withNormalLong(week: PlanWeek): PlanWeek {
  const { extraLongRun: _mark, ...rest } = week;
  let out: PlanWeek = rest;
  for (let iter = 0; iter < LONG_CAP_ITERS; iter++) {
    const weeklyM = weekVolumeM(out);
    if (!out.days.some((d) => d.sessions.some((s) => overNormalLong(s, weeklyM)))) break;
    const normal = longRunLimits(weeklyM);
    out = {
      ...out,
      days: out.days.map((d) => ({
        ...d,
        sessions: d.sessions.map((s) => {
          if (!overNormalLong(s, weeklyM)) return s;
          const bySec = (sessionDistanceM(s) * normal.maxSec) / Math.max(1, sessionDurationSec(s));
          return capSessionDistance(
            s,
            Math.min(normal.maxM, bySec) - LONG_CAP_MARGIN_M,
            'so an easier week can follow',
          );
        }),
      })),
    };
  }
  return out;
}

/**
 * The easier week after each longer long run (#1219), kept or put back. A week
 * that is too long gives up easy running first. When half of that is not
 * enough, the long run goes back to the normal limits and loses its mark; when
 * it is already run, every run left in the week gives. `free` says which days
 * may change (default: all). Only shortens and eases. Returns `plan` itself
 * when nothing is over; week totals are the caller's.
 */
export function easeWeeksAfterLongRuns(
  plan: TrainingPlan,
  free: (week: PlanWeek, day: PlanDay) => boolean = () => true,
): { plan: TrainingPlan; fixed: GuardrailViolation[] } {
  const fixed: GuardrailViolation[] = [];
  const weeks = sortedWeeks(plan);
  for (let i = 0; i + 1 < weeks.length; i++) {
    const week = weeks[i];
    const next = weeks[i + 1];
    const maxM = recoveryWeekMaxM(plan, week);
    if (maxM === undefined || next.phase === 'taper') continue;
    if (!overRecoveryWeek(weekVolumeM(next), maxM)) continue;
    const may = (day: PlanDay) => free(next, day);
    const longFree = week.days
      .filter((d) => d.sessions.some((s) => s.type === 'long'))
      .every((d) => free(week, d));
    const eased = easeWeekTo(next, maxM, may);
    if (eased) weeks[i + 1] = eased;
    else if (longFree) weeks[i] = withNormalLong(week);
    else {
      const less = easeWeekTo(next, maxM, may, true);
      if (!less) continue;
      weeks[i + 1] = less;
    }
    fixed.push({
      rule: CAP_RULES.longRecovery,
      severity: 'error',
      weekNumber: next.weekNumber,
      message: `Repaired: week ${next.weekNumber} is easier than week ${week.weekNumber} with its longer long run again.`,
    });
  }
  return fixed.length > 0 ? { plan: { ...plan, weeks }, fixed } : { plan, fixed };
}

function isRepeatStep(step: WorkoutStep): step is Extract<WorkoutStep, { repeat: number }> {
  return 'repeat' in step;
}

/** A stride: an R step prescribed by time of at most {@link STRIDE_MAX_SEC}. */
function isStride(step: SimpleStep): boolean {
  return (
    step.intensity === 'R' &&
    step.distanceM === undefined &&
    (step.durationSec ?? 0) <= STRIDE_MAX_SEC
  );
}

function isWorkLeaf(step: SimpleStep, i?: WorkIntensity): boolean {
  const ok = i
    ? step.intensity === i
    : step.intensity === 'M' ||
      step.intensity === 'T' ||
      step.intensity === 'I' ||
      step.intensity === 'R';
  return ok && step.kind !== 'recovery' && !isStride(step);
}

/** An I or R work bout (not a stride, not a recovery). */
function isBout(step: SimpleStep): boolean {
  return isWorkLeaf(step, 'I') || isWorkLeaf(step, 'R');
}

/**
 * The metres one leaf counts toward its intensity cap: its distance, except an
 * I step given by time (H), which counts 5 min as 1 mile.
 */
function leafVolumeM(step: SimpleStep): number {
  if (step.intensity === 'I' && step.distanceM === undefined && step.durationSec !== undefined) {
    return (step.durationSec / H_SEC_PER_MILE) * METERS_PER_MILE;
  }
  return stepAmount(step).distanceM;
}

/** M/T/I/R work of a session's steps (repeat blocks expanded; strides and recoveries left out). */
export function sessionWorkVolume(
  steps: readonly WorkoutStep[],
): Record<WorkIntensity, WorkVolume> {
  const out = Object.fromEntries(
    WORK_INTENSITIES.map((i) => [i, { volumeM: 0, durationSec: 0, bouts: 0 }]),
  ) as Record<WorkIntensity, WorkVolume>;
  const add = (leaf: SimpleStep, times: number) => {
    if (!isWorkLeaf(leaf)) return;
    const v = out[leaf.intensity as WorkIntensity];
    v.volumeM += leafVolumeM(leaf) * times;
    v.durationSec += stepAmount(leaf).durationSec * times;
    v.bouts += times;
  };
  for (const step of steps) {
    if (isRepeatStep(step)) for (const leaf of step.steps) add(leaf, step.repeat);
    else add(step, 1);
  }
  return out;
}

/** One cap finding on a session (no week or day yet). */
export interface CapFinding {
  rule: string;
  severity: GuardrailViolation['severity'];
  message: string;
}

/**
 * The metre cap of each intensity for this session: the M cap also bounded by
 * 110 min at the session's M pace, the T cap raised to the 20/30 min floor at
 * its T pace, and I and R halved when the session mixes them.
 */
function effectiveCaps(
  vol: Record<WorkIntensity, WorkVolume>,
  caps: DanielsVolumeCaps,
): Record<WorkIntensity, number> {
  const t = vol.T;
  const floorSec = t.bouts > 1 ? T_CRUISE_FLOOR_SEC : T_STEADY_FLOOR_SEC;
  const tFloorM = t.durationSec > 0 ? (t.volumeM * floorSec) / t.durationSec : 0;
  const m = vol.M;
  const mTimeM = m.durationSec > 0 ? (m.volumeM * caps.mSec) / m.durationSec : caps.mM;
  const combined = vol.I.volumeM > 0 && vol.R.volumeM > 0 ? COMBINED_IR_FACTOR : 1;
  return {
    M: Math.min(caps.mM, mTimeM),
    T: Math.min(T_SESSION_MAX_M, Math.max(caps.tM, tFloorM)),
    I: caps.iM * combined,
    R: caps.rM * combined,
  };
}

/**
 * The effective metre cap of each work intensity for one structured session in
 * a week of `weeklyM` metres: the same caps {@link sessionCapFindings} checks
 * (M bounded by 110 min at its pace, T raised to the 20/30 min floor, I and R
 * halved when mixed). Exported for the caps bars (PLAN-040) so the drawing and
 * the guardrail never disagree.
 */
export function sessionEffectiveCaps(
  steps: readonly WorkoutStep[],
  weeklyM: number,
): Record<'M' | 'T' | 'I' | 'R', number> {
  return effectiveCaps(sessionWorkVolume(steps), danielsVolumeCaps(weeklyM));
}

/** Each I/R bout with the recovery right after it in the same list, if any. */
function boutPairs(
  steps: readonly WorkoutStep[],
): Array<{ work: SimpleStep; recovery?: SimpleStep }> {
  const out: Array<{ work: SimpleStep; recovery?: SimpleStep }> = [];
  const scan = (list: readonly WorkoutStep[]) => {
    list.forEach((step, i) => {
      if (isRepeatStep(step)) {
        scan(step.steps);
        return;
      }
      if (!isBout(step)) return;
      const next = list[i + 1];
      const recovery = next && !isRepeatStep(next) && next.kind === 'recovery' ? next : undefined;
      out.push({ work: step, recovery });
    });
  };
  scan(steps);
  return out;
}

/** I: recovery no longer than the rep. R: at least 2 x the rep's time, or the same distance. */
function recoveryOk(work: SimpleStep, recovery: SimpleStep): boolean {
  const w = stepAmount(work);
  const r = stepAmount(recovery);
  if (work.intensity === 'I') return r.durationSec <= w.durationSec * (1 + BOUT_TOLERANCE);
  return (
    r.durationSec * (1 + BOUT_TOLERANCE) >= R_RECOVERY_MIN_RATIO * w.durationSec ||
    (w.distanceM > 0 && r.distanceM * (1 + BOUT_TOLERANCE) >= w.distanceM)
  );
}

function boutLimitSec(step: SimpleStep): number {
  return step.intensity === 'I' ? I_BOUT_LIMIT_SEC : R_BOUT_LIMIT_SEC;
}

/** Minutes, at most one decimal. */
function mins(sec: number): string {
  return String(Math.round(sec / 6) / 10);
}

/**
 * Daniels' cap findings for one structured session in a week of `weeklyM`
 * metres: M/T/I/R volume, I/R bout length and recovery (errors) and the 30 min
 * E-run minimum (warning). One finding per rule. A session without steps has
 * none; the long-run cap is plan-level ({@link validateDanielsCaps}).
 */
export function sessionCapFindings(session: WorkoutSuggestion, weeklyM: number): CapFinding[] {
  const steps = session.steps;
  if (!steps || steps.length === 0 || !isRun(session)) return [];
  const out: CapFinding[] = [];
  const err = (rule: string, message: string) => {
    if (!out.some((f) => f.rule === rule)) out.push({ rule, severity: 'error', message });
  };
  const caps = danielsVolumeCaps(weeklyM);
  const vol = sessionWorkVolume(steps);
  const eff = effectiveCaps(vol, caps);
  const tol = CAP_TOLERANCE_M;
  const week = `a ${km(weeklyM)} km week`;
  const mPct = weeklyM < LONG_RUN_LOW_VOLUME_KM * 1000 ? 30 : 20;

  if (vol.M.volumeM > caps.mM + tol) {
    err(
      CAP_RULES.mCap,
      `${km(vol.M.volumeM)} km of M is over the ${km(caps.mM)} km cap for ${week} (min(29 km, ${mPct}% of the week)).`,
    );
  }
  if (vol.M.durationSec > M_SESSION_MAX_SEC) {
    err(
      CAP_RULES.mTime,
      `${mins(vol.M.durationSec)} min of M is over the ${mins(M_SESSION_MAX_SEC)} min cap.`,
    );
  }
  if (vol.T.volumeM > eff.T + tol) {
    const floor = vol.T.bouts > 1 ? '30 min as cruise intervals' : '20 min steady';
    err(
      CAP_RULES.tCap,
      `${km(vol.T.volumeM)} km of T is over the ${km(eff.T)} km cap for ${week} (10% of the week or ${floor}, never over 24 km).`,
    );
  }
  const volumeCaps = [
    ['I', caps.iM, CAP_RULES.iCap, 'min(10 km, 8% of the week)'],
    ['R', caps.rM, CAP_RULES.rCap, 'min(8 km, 5% of the week)'],
  ] as const;
  for (const [i, cap, rule, limit] of volumeCaps) {
    const v = vol[i].volumeM;
    if (v > cap + tol) {
      err(rule, `${km(v)} km of ${i} is over the ${km(cap)} km cap for ${week} (${limit}).`);
    } else if (v > eff[i] + tol) {
      err(
        CAP_RULES.irCombined,
        `${km(v)} km of ${i} is over ${km(eff[i])} km, half its cap, because the session mixes I and R.`,
      );
    }
  }
  for (const { work, recovery } of boutPairs(steps)) {
    const w = stepAmount(work);
    const limit = boutLimitSec(work);
    const isI = work.intensity === 'I';
    if (w.durationSec > limit * (1 + BOUT_TOLERANCE)) {
      err(
        isI ? CAP_RULES.iBout : CAP_RULES.rBout,
        `A ${w.durationSec} s ${work.intensity} rep is over the ${limit} s bout limit.`,
      );
    }
    if (recovery && !recoveryOk(work, recovery)) {
      const r = stepAmount(recovery);
      err(
        isI ? CAP_RULES.iRecovery : CAP_RULES.rRecovery,
        isI
          ? `A ${r.durationSec} s recovery after a ${w.durationSec} s I rep is longer than the rep.`
          : `A ${r.durationSec} s recovery after a ${w.durationSec} s R rep is under ${R_RECOVERY_MIN_RATIO} x the rep and shorter than its distance.`,
      );
    }
  }
  const totalSec = sessionTotals(steps).durationSec;
  if ((session.type === 'easy' || session.type === 'recovery') && totalSec < E_RUN_MIN_SEC) {
    out.push({
      rule: CAP_RULES.eMin,
      severity: 'warning',
      message: `An E run of ${mins(totalSec)} min is under ${mins(E_RUN_MIN_SEC)} min; run at least 30 min or take the day off.`,
    });
  }
  return out;
}

// --- Trimming (repairs) ---

function withDurationOnly(step: SimpleStep, durationSec: number): SimpleStep {
  const { distanceM: _d, ...rest } = step;
  return { ...rest, durationSec: Math.max(1, Math.round(durationSec)) };
}

/** Shorten an I/R bout to its limit: a time rep to the limit, a distance rep to the whole 100 m that fit. */
function shortenBout(step: SimpleStep): SimpleStep {
  const limit = boutLimitSec(step);
  if (step.distanceM === undefined) return { ...step, durationSec: limit };
  const a = stepAmount(step);
  if (a.durationSec <= 0) return step;
  const fitM = (limit * a.distanceM) / a.durationSec;
  return { ...step, distanceM: Math.max(100, Math.floor(fitM / 100) * 100) };
}

/** Fix I/R bout lengths, then their recoveries, in one list (a repeat's steps or the top level). */
function fixBoutList(list: readonly WorkoutStep[], fixed: Set<string>): WorkoutStep[] {
  const out: WorkoutStep[] = list.map((s) =>
    isRepeatStep(s) ? { ...s, steps: fixBoutList(s.steps, fixed) as SimpleStep[] } : s,
  );
  for (let i = 0; i < out.length; i++) {
    const step = out[i];
    if (isRepeatStep(step) || !isBout(step)) continue;
    const isI = step.intensity === 'I';
    let work = step;
    if (stepAmount(step).durationSec > boutLimitSec(step) * (1 + BOUT_TOLERANCE)) {
      work = shortenBout(step);
      out[i] = work;
      fixed.add(isI ? CAP_RULES.iBout : CAP_RULES.rBout);
    }
    const next = out[i + 1];
    if (next && !isRepeatStep(next) && next.kind === 'recovery' && !recoveryOk(work, next)) {
      const workSec = stepAmount(work).durationSec;
      out[i + 1] = withDurationOnly(next, isI ? workSec : R_RECOVERY_MIN_RATIO * workSec);
      fixed.add(isI ? CAP_RULES.iRecovery : CAP_RULES.rRecovery);
    }
  }
  return out;
}

function intensityVolume(steps: readonly WorkoutStep[], i: WorkIntensity): number {
  return sessionWorkVolume(steps)[i].volumeM;
}

function scaleLeaf(step: SimpleStep, f: number): SimpleStep {
  if (step.distanceM !== undefined) {
    return { ...step, distanceM: Math.max(1, Math.floor(step.distanceM * f)) };
  }
  return { ...step, durationSec: Math.max(1, Math.floor((step.durationSec ?? 0) * f)) };
}

/** Scale every `i` work leaf by `f`, and the recovery right after each (rep length, never pace). */
function scaleList(list: readonly SimpleStep[], i: WorkIntensity, f: number): SimpleStep[] {
  return list.map((s, idx) => {
    if (isWorkLeaf(s, i)) return scaleLeaf(s, f);
    const prev = list[idx - 1];
    if (s.kind === 'recovery' && prev && isWorkLeaf(prev, i)) return scaleLeaf(s, f);
    return s;
  });
}

function scaleIntensity(steps: readonly WorkoutStep[], i: WorkIntensity, f: number): WorkoutStep[] {
  // Runs of top-level leaves are scaled as one list so a recovery follows its rep.
  const out: WorkoutStep[] = [];
  let run: SimpleStep[] = [];
  const flush = () => {
    out.push(...scaleList(run, i, f));
    run = [];
  };
  for (const s of steps) {
    if (isRepeatStep(s)) {
      flush();
      out.push({ ...s, steps: scaleList(s.steps, i, f) });
    } else {
      run.push(s);
    }
  }
  flush();
  return out;
}

/** Trim intensity `i` to `capM`: fewer reps first (the last block first), then shorter reps. */
function trimIntensity(
  steps: readonly WorkoutStep[],
  i: WorkIntensity,
  capM: number,
): WorkoutStep[] {
  let cur: WorkoutStep[] = [...steps];
  for (let iter = 0; iter < 500 && intensityVolume(cur, i) > capM + CAP_TOLERANCE_M; iter++) {
    let idx = -1;
    cur.forEach((s, k) => {
      if (isRepeatStep(s) && s.repeat > 1 && s.steps.some((l) => isWorkLeaf(l, i))) idx = k;
    });
    if (idx < 0) break;
    cur = cur.map((s, k) => (k === idx && isRepeatStep(s) ? { ...s, repeat: s.repeat - 1 } : s));
  }
  for (let iter = 0; iter < 20; iter++) {
    const v = intensityVolume(cur, i);
    if (v <= capM + CAP_TOLERANCE_M) break;
    cur = scaleIntensity(cur, i, Math.max(0, capM / v));
  }
  return cur;
}

/**
 * Trim a structured session to Daniels' caps in a week of `weeklyM` metres
 * (this session included): I/R bout lengths and recoveries first, then each
 * intensity's volume, by fewer reps and then shorter reps; paces never change.
 * The week shrinks with the session, so the caps are re-derived until it fits.
 * Returns the same session object, and no rules, when nothing is over a cap.
 * A trimmed one is described in `units`.
 */
export function trimSessionToCaps(
  session: WorkoutSuggestion,
  weeklyM: number,
  units: Units = 'metric',
): { session: WorkoutSuggestion; fixed: string[] } {
  if (!session.steps || session.steps.length === 0 || !isRun(session)) {
    return { session, fixed: [] };
  }
  const otherM = Math.max(0, weeklyM - sessionDistanceM(session));
  const fixed = new Set<string>();
  let steps: WorkoutStep[] = [...session.steps];
  for (let pass = 0; pass < 10; pass++) {
    const weekly = otherM + sessionTotals(steps).distanceM;
    const findings = sessionCapFindings({ ...session, steps }, weekly).filter(
      (f) => f.severity === 'error',
    );
    if (findings.length === 0) break;
    for (const f of findings) fixed.add(f.rule);
    steps = fixBoutList(steps, fixed);
    const vol = sessionWorkVolume(steps);
    const eff = effectiveCaps(vol, danielsVolumeCaps(weekly));
    for (const i of WORK_INTENSITIES) {
      if (vol[i].volumeM > eff[i] + CAP_TOLERANCE_M) steps = trimIntensity(steps, i, eff[i]);
    }
  }
  if (fixed.size === 0) return { session, fixed: [] };
  return {
    session: {
      ...withSteps(session, steps),
      description: describeSteps(steps, units),
      rationale: `${session.rationale} Trimmed to Daniels' per-session caps (DRF4 ch. 4).`,
    },
    fixed: [...fixed].sort(),
  };
}

// --- Plan level ---

function sessionDurationSec(s: WorkoutSuggestion): number {
  if (s.targetDurationSec !== undefined) return s.targetDurationSec;
  return s.steps ? sessionTotals(s.steps).durationSec : 0;
}

function hasIWork(s: WorkoutSuggestion): boolean {
  return !!s.steps && isRun(s) && sessionWorkVolume(s.steps).I.volumeM > 0;
}

function longPct(weeklyM: number): number {
  return weeklyM < LONG_RUN_LOW_VOLUME_KM * 1000 ? 30 : 25;
}

/**
 * Daniels' per-session caps over a plan: each structured session's
 * {@link sessionCapFindings} against its week's distance, at most
 * {@link I_MAX_SESSIONS_PER_WEEK} sessions with I work a week and, for
 * `methodology: 'daniels'` plans, the easier week after a longer long run
 * ({@link recoveryWeekMaxM}) and the long-run cap (30% of the week under
 * 64 km, else 25%; never over 150 min; see {@link longRunLimits} for a week
 * marked for a longer one). `validatePlan` runs it on every plan; a plan without steps or methodology has no findings.
 */
export function validateDanielsCaps(plan: TrainingPlan): GuardrailViolation[] {
  const daniels = plan.methodology === 'daniels';
  const out: GuardrailViolation[] = [];
  let before: PlanWeek | undefined;
  for (const week of sortedWeeks(plan)) {
    const weeklyM = weekVolumeM(week);
    const recoveryM = before && week.phase !== 'taper' ? recoveryWeekMaxM(plan, before) : undefined;
    if (before && recoveryM !== undefined && overRecoveryWeek(weeklyM, recoveryM)) {
      out.push({
        rule: CAP_RULES.longRecovery,
        severity: 'error',
        weekNumber: week.weekNumber,
        message: `Week ${week.weekNumber} has ${km(weeklyM)} km. After the longer long run in week ${before.weekNumber} it can have at most ${km(recoveryM)} km.`,
      });
    }
    before = week;
    const n = week.weekNumber;
    const push = (rule: string, severity: GuardrailViolation['severity'], message: string) =>
      out.push({ rule, severity, weekNumber: n, message });
    let iSessions = 0;
    for (const day of week.days) {
      for (const s of day.sessions) {
        if (!isRun(s)) continue;
        const at = `Week ${n} day ${day.day}`;
        for (const f of sessionCapFindings(s, weeklyM)) {
          push(f.rule, f.severity, `${at}: ${f.message}`);
        }
        if (hasIWork(s)) iSessions++;
        if (!daniels || s.type !== 'long') continue;
        const d = sessionDistanceM(s);
        const limits = longRunLimits(weeklyM, isExtraLongRunDay(plan, week, day));
        if (d > limits.maxM + CAP_TOLERANCE_M) {
          push(
            CAP_RULES.longCap,
            'error',
            `${at}: a ${km(d)} km long run is over ${limits.over} (${km(limits.maxM)} km).`,
          );
        }
        const sec = sessionDurationSec(s);
        if (sec > limits.maxSec) {
          push(
            CAP_RULES.longTime,
            'error',
            `${at}: a ${mins(sec)} min long run is over the ${mins(limits.maxSec)} min ceiling.`,
          );
        }
      }
    }
    if (iSessions > I_MAX_SESSIONS_PER_WEEK) {
      push(
        CAP_RULES.iSessions,
        'error',
        `Week ${n} has ${iSessions} sessions with I work; at most ${I_MAX_SESSIONS_PER_WEEK}.`,
      );
    }
  }
  return out;
}

/** Resize a session to about `targetM` metres at its own re-derived pace (drops steps). */
function resizeToDistance(s: WorkoutSuggestion, targetM: number): WorkoutSuggestion {
  const durationSec = s.targetDurationSec ?? 0;
  const probe = durationSec > 0 ? rescaleSession(s, durationSec / 60) : undefined;
  const speed =
    probe && (probe.targetDurationSec ?? 0) > 0
      ? (probe.targetDistanceM ?? 0) / (probe.targetDurationSec ?? 1)
      : 0;
  if (speed <= 0) {
    const { steps: _steps, ...rest } = s;
    return { ...rest, targetDistanceM: Math.round(targetM) };
  }
  return rescaleSession(s, targetM / speed / 60);
}

/** Repairs cap the long run this many metres under its limit (engineering default). */
const LONG_CAP_MARGIN_M = 5;
/**
 * Engineering default: an easy or recovery run takes on at most 25% more
 * distance from a capped long run (keeps the week's distance without turning
 * an easy day into a second long run).
 */
const LONG_EXCESS_MAX_GROWTH = 0.25;
/** Bound the long-run cap loop; each round shrinks the overshoot by the cap fraction. */
const LONG_CAP_ITERS = 12;

/**
 * Repair Daniels' cap errors week by week: (1) downgrade sessions with I work
 * past the weekly maximum (the later ones) to easy; (2) trim each structured
 * session to its caps ({@link trimSessionToCaps}: reps first, then rep length,
 * never pace); (3) for `methodology: 'daniels'` plans, cap the long run at 150
 * min and its share of the week, and spread the excess over the week's easy
 * and recovery runs (each up to +25% and 150 min), so the week keeps its distance
 * when they have room; whatever they cannot take is dropped and the cap re-derived.
 * Returns the input plan (same object) when nothing is over a cap. Week totals
 * are not recomputed here (`repairPlan` does that). `free`: the days that
 * may change (default: all).
 */
export function repairDanielsCaps(
  plan: TrainingPlan,
  free?: FreeDays,
): {
  plan: TrainingPlan;
  fixed: GuardrailViolation[];
} {
  if (!validateDanielsCaps(plan).some((v) => v.severity === 'error')) return { plan, fixed: [] };
  const daniels = plan.methodology === 'daniels';
  const units = planDisplayUnits(plan);
  const fixed: GuardrailViolation[] = [];
  const weeks = sortedWeeks(plan);
  const fix = (rule: string, weekNumber: number, message: string) =>
    fixed.push({ rule, severity: 'error', weekNumber, message: `Repaired: ${message}` });
  const open = (s: Slot) => free === undefined || free(s.week, s.day);
  // The race of a week is never trimmed.
  const slotsOf = (wi: number) =>
    timeline([weeks[wi]])
      .filter((s) => s.session.type !== 'race')
      .map((s) => ({ ...s, wi }));

  for (let wi = 0; wi < weeks.length; wi++) {
    const n = weeks[wi].weekNumber;

    // (1) Too many I sessions: the later ones become easy runs.
    let iCount = 0;
    for (const slot of slotsOf(wi)) {
      if (!hasIWork(slot.session) || ++iCount <= I_MAX_SESSIONS_PER_WEEK || !open(slot)) continue;
      const easy = downgradeToEasy(
        slot.session,
        `Downgraded to easy: at most ${I_MAX_SESSIONS_PER_WEEK} I sessions a week (DRF4 ch. 4).`,
      );
      replaceSession(weeks, slot, easy);
      fix(CAP_RULES.iSessions, n, `converted ${where(slot)} to an easy run.`);
    }

    // (2) Trim structured sessions; the week shrinks with them, so repeat.
    for (let pass = 0; pass < 5; pass++) {
      let changed = false;
      for (const slot of slotsOf(wi)) {
        if (!open(slot)) continue;
        const t = trimSessionToCaps(slot.session, weekVolumeM(weeks[wi]), units);
        if (t.fixed.length === 0) continue;
        replaceSession(weeks, slot, t.session);
        changed = true;
        for (const rule of t.fixed) {
          fix(rule, n, `trimmed the ${where(slot)} session to Daniels' caps.`);
        }
      }
      if (!changed) break;
    }

    // (3) Long-run cap (Daniels plans), the excess moved to easy runs. Capping
    // shrinks the week when the easy runs cannot take it all, so repeat.
    if (!daniels) continue;
    const key = (s: { di: number; si: number }) => `${s.di}:${s.si}`;
    const original = new Map(
      slotsOf(wi)
        .filter((s) => (s.session.type === 'easy' || s.session.type === 'recovery') && open(s))
        .map((s) => [key(s), sessionDistanceM(s.session)]),
    );
    const reported = new Set<string>();
    const fixOnce = (rule: string, slot: Slot, message: string) => {
      if (reported.has(`${rule}@${key(slot)}`)) return;
      reported.add(`${rule}@${key(slot)}`);
      fix(rule, n, message);
    };
    for (let iter = 0; iter < LONG_CAP_ITERS; iter++) {
      let changed = false;
      for (const slot of slotsOf(wi)) {
        if (slot.session.type !== 'long' || !open(slot)) continue;
        const weeklyM = weekVolumeM(weeks[wi]);
        const before = sessionDistanceM(slot.session);
        const extra = isExtraLongRunDay(plan, weeks[wi], slot.day);
        // A few metres under the cap, so the easy runs' rounding cannot tip it over.
        const { maxM, maxSec, over } = longRunLimits(weeklyM, extra);
        const limit = maxM - LONG_CAP_MARGIN_M;
        const cap = extra ? over : `${longPct(weeklyM)}% of the week`;
        let session = slot.session;
        if (sessionDurationSec(session) > maxSec) {
          session = {
            ...rescaleSession(session, maxSec / 60),
            rationale: `${session.rationale} Capped at ${mins(maxSec)} min, ${extra ? 'the' : "Daniels'"} long-run ceiling.`,
          };
          fixOnce(
            CAP_RULES.longTime,
            slot,
            `capped the ${where(slot)} long run at ${mins(maxSec)} min.`,
          );
        }
        // Only a run over its cap is touched; it is reported even when the
        // 150 min cap already brought it within its share.
        if (before > limit + LONG_CAP_MARGIN_M + CAP_TOLERANCE_M) {
          if (sessionDistanceM(session) > limit + CAP_TOLERANCE_M) {
            session = capSessionDistance(
              session,
              limit,
              `to stay within ${cap} (${extra ? 'the' : "Daniels'"} long-run cap)`,
            );
          }
          fixOnce(CAP_RULES.longCap, slot, `capped the ${where(slot)} long run to ${cap}.`);
        }
        if (session === slot.session) continue;
        changed = true;
        replaceSession(weeks, slot, session);
        let left = before - sessionDistanceM(session);
        // Spread the excess over the easy and recovery runs, each growing at
        // most LONG_EXCESS_MAX_GROWTH over its original distance, and never past
        // the time limit of a long run (#1319).
        const roomOf = (s: Slot & { wi: number }) => {
          const d = sessionDistanceM(s.session);
          const grown = (original.get(key(s)) ?? d) * (1 + LONG_EXCESS_MAX_GROWTH);
          const inTime = (d * LONG_RUN_MAX_SEC) / Math.max(1, sessionDurationSec(s.session));
          return Math.min(grown, inTime - LONG_CAP_MARGIN_M) - d;
        };
        for (let round = 0; round < 3 && left > CAP_TOLERANCE_M; round++) {
          const takers = slotsOf(wi).filter(
            (s) => original.has(key(s)) && roomOf(s) > CAP_TOLERANCE_M,
          );
          if (takers.length === 0) break;
          const share = left / takers.length;
          for (const e of takers) {
            const d = sessionDistanceM(e.session);
            const add = Math.min(share, roomOf(e));
            replaceSession(weeks, e, {
              ...resizeToDistance(e.session, d + add),
              rationale: e.session.rationale.includes('from the capped long run')
                ? e.session.rationale
                : `${e.session.rationale} Took on extra distance from the capped long run.`,
            });
            left -= add;
          }
        }
      }
      if (!changed) break;
    }
  }
  // (4) The easier week after a longer long run.
  const eased = easeWeeksAfterLongRuns({ ...plan, weeks }, free);
  return { plan: eased.plan, fixed: [...fixed, ...eased.fixed] };
}
