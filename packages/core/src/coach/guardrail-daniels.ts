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
 * `methodology`) never reach this module, so `guardrail.json` is unchanged.
 */
import type {
  EvidenceStrength,
  GuardrailViolation,
  PlanDay,
  PlanWeek,
  TrainingPlan,
  WorkoutSuggestion,
} from '@stride/schemas';
import { daysBetween } from '../science/dates';
import { carryPaceAnchors, makeSession, rescaleSession, thresholdFromSession } from './planner';
import { type StepAmount, sessionTotals } from './steps';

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
function capSessionDistance(s: WorkoutSuggestion, limitM: number): WorkoutSuggestion {
  const rationale = `${s.rationale} Capped at ${km(limitM)} km to stay within +10% of your longest run in the last 30 days.`;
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
      fix: prev,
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
    const base = { fix: next, weekNumber: next.week.weekNumber };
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

function downgradeToEasy(s: WorkoutSuggestion): WorkoutSuggestion {
  return carryPaceAnchors(
    s,
    makeSession('easy', (s.targetDurationSec ?? 2700) / 60, thresholdFromSession(s), {
      date: s.date,
      rationale:
        'Downgraded to easy to keep hard sessions spaced (48 h after I/R, no long run after a quality day).',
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
 * recomputed here (`repairPlan` does that).
 */
export function repairDanielsLoad(
  plan: TrainingPlan,
  ctx: LoadGuardrailContext = {},
  policy: GuardrailPolicy = LOAD_GUARDRAIL_POLICY,
): { plan: TrainingPlan; fixed: GuardrailViolation[] } {
  const fixed: GuardrailViolation[] = [];
  const weeks = sortedWeeks(plan);

  if (policy.hardDaySpacing.severity === 'error') {
    const maxIters = timeline(weeks).length + 1;
    for (let iter = 0; iter < maxIters; iter++) {
      const [issue] = spacingIssues(weeks, policy);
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
