import type {
  DailyLoad,
  ExperienceLevel,
  GuardrailViolation,
  HeatAdjustment,
  PlanDay,
  PlanValidation,
  PlanWeek,
  Readiness,
  TrainingPlan,
  WorkoutSuggestion,
} from '@stride/schemas';
import { addDays, buildPmcSeries, ctlRampCap, isLowReadiness } from '../science/index';
import {
  type LoadGuardrailContext,
  repairDanielsCaps,
  repairDanielsLoad,
  validateDanielsCaps,
  validateDanielsLoad,
} from './guardrail-daniels';
import {
  carryPaceAnchors,
  isHardOrLong,
  makeSession,
  QUALITY_TYPES,
  rescaleSession,
  thresholdFromSession,
  weekDistanceM,
} from './planner';

/** Max week-over-week TSS growth between loading weeks (cold-start fallback). */
export const MAX_WEEKLY_RAMP = 1.35;
export const MIN_REST_DAYS = 1;
export const LONG_RUN_MAX_FRACTION = 0.45;
/** Never scale a session below this in repair (keeps sessions coaching-useful). */
const MIN_SESSION_MIN = 10;
/** Bound the repair scaling loops so they always terminate. */
const MAX_REPAIR_ITERS = 40;
/** Step of a cut every run of a week shares; small, so the week loses little more than it must. */
const SHARED_CUT = 0.95;
/** Arbitrary epoch for projecting the plan's daily TSS onto a calendar. */
const PROJECTION_EPOCH = '2000-01-01';
/** Bound the Daniels repair passes (load repair, then the legacy repairs) so they always terminate. */
const MAX_DANIELS_REPAIR_PASSES = 5;
/**
 * A plan that is not valid by then gets passes up to this many, and keeps them only when they make it valid: a cut
 * that helps nothing is no reason to run less. The most any of 54,000 random plans needed was 8 (#1223).
 */
const MAX_DANIELS_LAST_PASSES = 12;

/**
 * Optional athlete context that upgrades the ramp check from a coarse
 * week-over-week TSS ratio to GOAL §7's CTL-based cap (5–7 pts/week). When
 * `seedCtl` is present we project the plan's per-session `targetTss` through the
 * PMC EWMA (seeded with the athlete's current fitness) and measure how much CTL
 * each week actually adds; without it we fall back to the TSS ratio (cold start).
 */
export interface PlanGuardrailContext extends LoadGuardrailContext {
  seedCtl?: number;
  seedAtl?: number;
  experienceLevel?: ExperienceLevel;
  /** Findings no edit can change (`acceptedFindings`): reported as warnings. */
  accepted?: AcceptedFinding[];
}

/**
 * A finding a saved plan may keep: a share cap broken by a run already done
 * because the rest of its week got smaller, or one the plan already had.
 */
export interface AcceptedFinding {
  rule: string;
  weekNumber: number;
  /** The day of a session finding (1-7). */
  day?: number;
}

/** How a finding kept from history is marked. */
export const KEPT_HISTORY = '(kept history, not adapted)';

/** The day a session finding is about, from its message. */
export function findingDay(message: string): number | undefined {
  const at = /^Week \d+ day (\d)\b/.exec(message);
  return at ? Number(at[1]) : undefined;
}

/** `violations` with the accepted ones as warnings. */
function withAccepted(
  violations: GuardrailViolation[],
  accepted: readonly AcceptedFinding[] | undefined,
): GuardrailViolation[] {
  if (!accepted?.length) return violations;
  return violations.map((v) =>
    v.severity === 'error' &&
    accepted.some(
      (a) => a.rule === v.rule && a.weekNumber === v.weekNumber && a.day === findingDay(v.message),
    )
      ? { ...v, severity: 'warning' as const, message: `${v.message} ${KEPT_HISTORY}` }
      : v,
  );
}

/** PLAN-013: Daniels plans get the evidence-based load guardrail (guardrail-daniels.ts). */
function isDaniels(plan: TrainingPlan): boolean {
  return plan.methodology === 'daniels';
}

function isHardDay(day: PlanDay): boolean {
  return day.sessions.some((s) => QUALITY_TYPES.has(s.type));
}

/** A race, the goal or a tune-up: no repair changes it, the training around it gives way. */
function isRaceDay(day: PlanDay): boolean {
  return day.sessions.some((s) => s.type === 'race');
}

/**
 * A true rest day: only `rest` sessions (or none). A recovery RUN is still
 * running — a week of daily recovery runs has no rest day.
 */
function isRestDay(day: PlanDay): boolean {
  return day.sessions.every((s) => s.type === 'rest');
}

/** Absolute day index across the plan (week 1 day 1 = 0) for cross-week adjacency. */
function absDay(weekNumber: number, day: number): number {
  return (weekNumber - 1) * 7 + (day - 1);
}

/** The given day of a week, if scheduled. */
function dayOf(week: PlanWeek, day: number): PlanDay | undefined {
  return week.days.find((d) => d.day === day);
}

/**
 * True when the last day (7) of `prev` and the first day (1) of `week` are
 * consecutive calendar days that are both hard.
 */
function hardAcrossWeeks(prev: PlanWeek, week: PlanWeek): PlanDay | undefined {
  const prevLast = dayOf(prev, 7);
  const first = dayOf(week, 1);
  if (!prevLast || !first) return undefined;
  if (absDay(week.weekNumber, 1) !== absDay(prev.weekNumber, 7) + 1) return undefined;
  return isHardDay(prevLast) && isHardDay(first) ? first : undefined;
}

/** The long-run cap ignores race-day sessions: a race is not a training long run. */
export function isCappedSession(s: { type: string }): boolean {
  return s.type !== 'race';
}

function dayTss(day: PlanDay): number {
  return day.sessions.reduce((a, x) => a + (x.targetTss ?? 0), 0);
}

function sessionsTss(week: PlanWeek): number {
  return week.days.reduce((s, d) => s + dayTss(d), 0);
}

function weekTss(week: PlanWeek): number {
  return week.targetTss ?? sessionsTss(week);
}

export function cappedDurationSec(days: PlanDay[]): number {
  return days.reduce(
    (s, d) =>
      s + d.sessions.filter(isCappedSession).reduce((a, x) => a + (x.targetDurationSec ?? 0), 0),
    0,
  );
}

function isLoadingWeek(week: PlanWeek): boolean {
  return week.phase !== 'recovery' && week.phase !== 'taper';
}

function hasTargetTss(plan: TrainingPlan): boolean {
  return plan.weeks.some((w) => w.days.some((d) => dayTss(d) > 0));
}

interface WeekRise {
  endCtl: number;
  rise: number;
}

/**
 * Project the plan's per-session `targetTss` onto a consecutive daily series and
 * run the PMC EWMA (seeded with the athlete's current CTL/ATL) so we can measure
 * the CTL (fitness) rise each week adds — the GOAL §7 ramp metric. Returns the
 * end-of-week CTL and the rise over that week for every week, keyed by number.
 */
function projectWeekRises(
  plan: TrainingPlan,
  seedCtl: number,
  seedAtl: number,
): Map<number, WeekRise> {
  const dailies: DailyLoad[] = plan.weeks.flatMap((week) =>
    week.days.map((day) => ({
      date: addDays(PROJECTION_EPOCH, (week.weekNumber - 1) * 7 + (day.day - 1)),
      tss: dayTss(day),
      durationSec: 0,
      distanceM: 0,
      method: 'none' as const,
      activityIds: [] as string[],
    })),
  );
  const rises = new Map<number, WeekRise>();
  if (dailies.length === 0) return rises;
  dailies.sort((a, b) => a.date.localeCompare(b.date));

  const maxWeek = Math.max(...plan.weeks.map((w) => w.weekNumber));
  const through = addDays(PROJECTION_EPOCH, maxWeek * 7 - 1);
  const pmc = buildPmcSeries(dailies, { seedCtl, seedAtl, throughDate: through });
  const ctlByDate = new Map(pmc.map((p) => [p.date, p.ctl]));

  let prevEnd = seedCtl;
  for (const week of [...plan.weeks].sort((a, b) => a.weekNumber - b.weekNumber)) {
    const endDate = addDays(PROJECTION_EPOCH, (week.weekNumber - 1) * 7 + 6);
    const endCtl = ctlByDate.get(endDate) ?? prevEnd;
    rises.set(week.weekNumber, { endCtl, rise: endCtl - prevEnd });
    prevEnd = endCtl;
  }
  return rises;
}

/**
 * Deterministic plan guardrail. JSON schemas can't express numeric bounds, so
 * every safety rule (ramp cap, no back-to-back hard days, weekly rest, long-run
 * cap) is enforced here. The plan is a proposal; this validator is the enforcer.
 *
 * With an athlete `ctx` (seed CTL/ATL + experience) the ramp rule uses the
 * GOAL-aligned CTL cap; without it, the week-over-week TSS ratio (cold start).
 *
 * A `methodology: 'daniels'` plan also gets the PLAN-013 load guardrail
 * (single-run spike, hard-day spacing, weekly warnings), whose spacing rule
 * replaces the legacy back-to-back check. Legacy plans are unchanged.
 *
 * Every plan also gets Daniels' per-session caps (PLAN-012,
 * `validateDanielsCaps`): T/I/R/M volume, I/R bouts and recoveries on sessions
 * with structured `steps`, and the long-run cap on Daniels plans. A plan with
 * neither steps nor a methodology has no such findings.
 */
export function validatePlan(plan: TrainingPlan, ctx: PlanGuardrailContext = {}): PlanValidation {
  const violations: GuardrailViolation[] = [];
  const daniels = isDaniels(plan);
  const weeks = [...plan.weeks].sort((a, b) => a.weekNumber - b.weekNumber);

  const useCtlRamp = ctx.seedCtl !== undefined && hasTargetTss(plan);
  const experience = ctx.experienceLevel ?? 'intermediate';
  const rampCap = ctlRampCap(experience);
  const rises = useCtlRamp ? projectWeekRises(plan, ctx.seedCtl ?? 0, ctx.seedAtl ?? 0) : undefined;

  let prevLoadTss: number | undefined;
  for (const [wi, week] of weeks.entries()) {
    const tss = weekTss(week);

    // Ramp: CTL-based cap when seeded, else week-over-week TSS ratio.
    if (isLoadingWeek(week)) {
      if (rises) {
        const rise = rises.get(week.weekNumber)?.rise ?? 0;
        if (rise > rampCap) {
          violations.push({
            rule: 'ramp',
            severity: 'error',
            weekNumber: week.weekNumber,
            message: `Week ${week.weekNumber} adds ${rise.toFixed(1)} CTL points (cap ${rampCap}/week for ${experience} athletes).`,
          });
        }
      } else if (
        prevLoadTss !== undefined &&
        prevLoadTss > 0 &&
        tss > prevLoadTss * MAX_WEEKLY_RAMP
      ) {
        const pct = Math.round((tss / prevLoadTss - 1) * 100);
        violations.push({
          rule: 'ramp',
          severity: 'error',
          weekNumber: week.weekNumber,
          message: `Week ${week.weekNumber} load jumps ${pct}% over the previous loading week (cap is ${Math.round((MAX_WEEKLY_RAMP - 1) * 100)}%).`,
        });
      }
      prevLoadTss = tss;
    }

    // Back-to-back hard days, first across the week boundary (day 7 of the
    // previous week -> day 1 of this one), then within the week.
    const prevWeek = wi > 0 && !daniels ? weeks[wi - 1] : undefined;
    if (prevWeek && hardAcrossWeeks(prevWeek, week)) {
      violations.push({
        rule: 'back_to_back_hard',
        severity: 'error',
        weekNumber: week.weekNumber,
        message: `Weeks ${prevWeek.weekNumber} and ${week.weekNumber} have hard sessions on consecutive days (week ${prevWeek.weekNumber} day 7 & week ${week.weekNumber} day 1); allow ~48h between quality days.`,
      });
    }
    const days = [...week.days].sort((a, b) => a.day - b.day);
    for (let i = 1; i < days.length && !daniels; i++) {
      if (days[i].day === days[i - 1].day + 1 && isHardDay(days[i]) && isHardDay(days[i - 1])) {
        violations.push({
          rule: 'back_to_back_hard',
          severity: 'error',
          weekNumber: week.weekNumber,
          message: `Week ${week.weekNumber} has hard sessions on consecutive days (${days[i - 1].day} & ${days[i].day}); allow ~48h between quality days.`,
        });
      }
    }

    // Weekly rest minimum.
    const restDays = week.days.filter(isRestDay).length;
    if (restDays < MIN_REST_DAYS) {
      violations.push({
        rule: 'rest_minimum',
        severity: 'error',
        weekNumber: week.weekNumber,
        message: `Week ${week.weekNumber} has no rest day; include at least ${MIN_REST_DAYS}.`,
      });
    }

    // Long-run cap.
    const totalSec = cappedDurationSec(week.days);
    const longestSec = Math.max(
      0,
      ...week.days.flatMap((d) =>
        d.sessions.filter(isCappedSession).map((s) => s.targetDurationSec ?? 0),
      ),
    );
    if (totalSec > 0 && longestSec / totalSec > LONG_RUN_MAX_FRACTION) {
      violations.push({
        rule: 'long_run_cap',
        severity: 'error',
        weekNumber: week.weekNumber,
        message: `Week ${week.weekNumber}'s longest run is ${Math.round((longestSec / totalSec) * 100)}% of weekly volume (cap ${Math.round(LONG_RUN_MAX_FRACTION * 100)}%).`,
      });
    }
  }

  if (daniels) violations.push(...validateDanielsLoad(plan, ctx));
  violations.push(...validateDanielsCaps(plan));

  const found = withAccepted(violations, ctx.accepted);
  return { valid: !found.some((v) => v.severity === 'error'), violations: found, repaired: false };
}

/**
 * Replace a hard day with an easy run of the same length. The athlete's real
 * threshold speed is recovered from the hard session being downgraded so the
 * easy day is paced/sized off their anchor, not a hardcoded default (which
 * would misprescribe pace and distance).
 */
function downgradeToEasy(day: PlanDay): PlanDay {
  const why = 'Downgraded to easy to keep ~48h between quality sessions.';
  return { ...day, sessions: [easyInstead(day.sessions[0], why, day.date)] };
}

/** An easy run as long as `from`, paced off its own threshold. */
function easyInstead(
  from: WorkoutSuggestion | undefined,
  rationale: string,
  date?: string,
): WorkoutSuggestion {
  const dur = (from?.targetDurationSec ?? 2700) / 60;
  const threshold = from ? thresholdFromSession(from) : undefined;
  return carryAnchorsFrom(
    from,
    makeSession('easy', dur, threshold ?? 3.0, {
      date,
      rationale,
      ...(from?.vdot !== undefined ? { vdot: from.vdot } : {}),
    }),
  );
}

/** {@link carryPaceAnchors} when there is a source session. */
function carryAnchorsFrom(
  from: WorkoutSuggestion | undefined,
  to: WorkoutSuggestion,
): WorkoutSuggestion {
  return from ? carryPaceAnchors(from, to) : to;
}

/** Deep-clone the plan's weeks/days/sessions so repair never mutates the input. */
function cloneWeeks(plan: TrainingPlan): PlanWeek[] {
  return plan.weeks.map((w) => ({
    ...w,
    days: w.days.map((d) => ({ ...d, sessions: d.sessions.map((s) => ({ ...s })) })),
  }));
}

/**
 * Recompute a week's cached `targetTss`/`targetDistanceKm` from its sessions;
 * the distance follows {@link weekDistanceM} (the race counts, PLAN-029).
 */
function withWeekTotals(week: PlanWeek): PlanWeek {
  const tss = week.days.reduce((s, d) => s + dayTss(d), 0);
  return {
    ...week,
    targetTss: Number(tss.toFixed(0)),
    targetDistanceKm: Number((weekDistanceM(week.days) / 1000).toFixed(1)),
  };
}

/** Cap the week's longest session so it is ≤ LONG_RUN_MAX_FRACTION of volume. */
function capLongRun(days: PlanDay[], weekNumber: number, fixed: GuardrailViolation[]): PlanDay[] {
  const totalSec = cappedDurationSec(days);
  if (totalSec <= 0) return days;

  let maxSec = 0;
  let di = -1;
  let si = -1;
  for (let dIdx = 0; dIdx < days.length; dIdx++) {
    const { sessions } = days[dIdx];
    for (let sIdx = 0; sIdx < sessions.length; sIdx++) {
      if (!isCappedSession(sessions[sIdx])) continue;
      const dur = sessions[sIdx].targetDurationSec ?? 0;
      if (dur > maxSec) {
        maxSec = dur;
        di = dIdx;
        si = sIdx;
      }
    }
  }
  if (maxSec <= 0 || maxSec / totalSec <= LONG_RUN_MAX_FRACTION) return days;

  // Solve L' / (rest + L') ≤ FRACTION  ⇒  L' ≤ FRACTION/(1-FRACTION) · rest.
  const restSec = totalSec - maxSec;
  const newSec = (LONG_RUN_MAX_FRACTION / (1 - LONG_RUN_MAX_FRACTION)) * restSec;
  const newMin = Math.max(MIN_SESSION_MIN, Math.floor(newSec / 60));
  const clone = days.map((d) => ({ ...d, sessions: [...d.sessions] }));
  clone[di].sessions[si] = rescaleSession(clone[di].sessions[si], newMin);
  fixed.push({
    rule: 'long_run_cap',
    severity: 'error',
    weekNumber,
    message: `Repaired: capped week ${weekNumber}'s long run at ${newMin} min (≤${Math.round(LONG_RUN_MAX_FRACTION * 100)}% of weekly volume).`,
  });
  return clone;
}

/**
 * Scale a week's quality + long sessions down by `factor`; null if none can.
 * With `allRuns` (Daniels plans only) every run scales, for a week whose load
 * is all easy running. A race never does: its distance is what it is.
 */
function scaleWeekQualityLong(week: PlanWeek, factor: number, allRuns = false): PlanWeek | null {
  let changed = false;
  const days = week.days.map((d) => ({
    ...d,
    sessions: d.sessions.map((s) => {
      const scalable =
        s.type !== 'race' &&
        (allRuns
          ? s.type !== 'rest' && s.type !== 'cross_training'
          : s.type === 'long' || QUALITY_TYPES.has(s.type));
      const durSec = s.targetDurationSec ?? 0;
      if (scalable && durSec > 0) {
        const newMin = (durSec * factor) / 60;
        if (newMin >= MIN_SESSION_MIN) {
          changed = true;
          return rescaleSession(s, newMin);
        }
      }
      return s;
    }),
  }));
  return changed ? { ...week, days } : null;
}

/** `week` with each long run that is shorter than its longest easy run turned into an easy run. */
function easeShortLongRuns(week: PlanWeek): PlanWeek {
  const longestEasySec = Math.max(
    0,
    ...week.days
      .flatMap((d) => d.sessions)
      .filter((s) => s.type === 'easy' || s.type === 'recovery')
      .map((s) => s.targetDurationSec ?? 0),
  );
  const isShort = (s: WorkoutSuggestion) =>
    s.type === 'long' && (s.targetDurationSec ?? 0) < longestEasySec;
  if (!week.days.some((d) => d.sessions.some(isShort))) return week;
  const why = 'An easy run: this week is too light for a long run.';
  const days = week.days.map((d) => ({
    ...d,
    sessions: d.sessions.map((s) => (isShort(s) ? easyInstead(s, why, d.date) : s)),
  }));
  return { ...week, days };
}

/** `week` after `step` for as long as `over` holds and there is something to cut; null when nothing was. */
function cutWhile(
  week: PlanWeek,
  over: (w: PlanWeek) => boolean,
  step: (w: PlanWeek) => PlanWeek | null,
): PlanWeek | null {
  let out: PlanWeek | null = null;
  for (let iter = 0; iter < MAX_REPAIR_ITERS && over(out ?? week); iter++) {
    const next = step(out ?? week);
    if (!next) break;
    out = withWeekTotals(next);
  }
  return out;
}

/**
 * The ramp repair of one week: quality and long runs scale by `factor` until it
 * is no longer `over` the cap (with `daniels`, easy runs too once nothing else
 * can). When that leaves the long run shorter than an easy run, every run of the
 * week shares the cut instead, down to the same load at most (#1223). A long run
 * that is still shorter becomes an easy run. Null when nothing was cut.
 */
function cutWeek(
  week: PlanWeek,
  factor: number,
  daniels: boolean,
  over: (w: PlanWeek) => boolean,
): PlanWeek | null {
  const cut = cutWhile(
    week,
    over,
    (w) =>
      scaleWeekQualityLong(w, factor) ?? (daniels ? scaleWeekQualityLong(w, factor, true) : null),
  );
  if (!cut || easeShortLongRuns(cut) === cut) return cut;
  const isTooMuch = (w: PlanWeek) => weekTss(w) > weekTss(cut) || over(w);
  const shared = cutWhile(week, isTooMuch, (w) => scaleWeekQualityLong(w, SHARED_CUT, true));
  return withWeekTotals(easeShortLongRuns(shared && !isTooMuch(shared) ? shared : cut));
}

/**
 * Repair error-level violations and return the repaired plan plus the fixes.
 * No repair changes a race: its distance and time stay, and a hard day next to
 * it gives way. In order: (0)/(1) convert the later of two consecutive hard days (across a
 * week boundary, then within a week) to easy; (2)
 * insert a rest day when below the weekly minimum; (3) cap an oversized long
 * run; (4) scale a loading week down until its ramp (CTL rise when seeded, else
 * week-over-week TSS) is within cap: the long run stays at least as long as the
 * easy runs, or becomes one. Re-validate afterwards to see what remains.
 *
 * A `methodology: 'daniels'` plan first gets the PLAN-013 load repairs
 * (`repairDanielsLoad`: spacing, then single-run spikes) in place of (0)/(1),
 * then (2)-(4); the passes repeat (bounded) until the plan validates, because
 * shrinking an earlier run can lower a later run's spike baseline.
 *
 * Daniels' per-session caps (PLAN-012, `repairDanielsCaps`: trim structured
 * sessions, cap the long run) run first, in every pass for a Daniels plan and
 * once before the legacy repairs otherwise (a no-op for a plan without steps).
 */
export function repairPlan(
  plan: TrainingPlan,
  ctx: PlanGuardrailContext = {},
): { plan: TrainingPlan; fixed: GuardrailViolation[] } {
  if (!isDaniels(plan)) {
    const caps = repairDanielsCaps(plan);
    const legacy = repairLegacy(caps.plan, ctx, false);
    return { plan: legacy.plan, fixed: [...caps.fixed, ...legacy.fixed] };
  }
  const fixed: GuardrailViolation[] = [];
  let current = plan;
  let kept: { plan: TrainingPlan; fixed: GuardrailViolation[] } | undefined;
  for (let pass = 1; pass <= MAX_DANIELS_LAST_PASSES; pass++) {
    const caps = repairDanielsCaps(current);
    const load = repairDanielsLoad(caps.plan, ctx);
    const legacy = repairLegacy(load.plan, ctx, true);
    fixed.push(...caps.fixed, ...load.fixed, ...legacy.fixed);
    current = legacy.plan;
    if (validatePlan(current, ctx).valid) return { plan: current, fixed };
    if (caps.fixed.length === 0 && load.fixed.length === 0 && legacy.fixed.length === 0) break;
    if (pass === MAX_DANIELS_REPAIR_PASSES) kept = { plan: current, fixed: [...fixed] };
  }
  return kept ?? { plan: current, fixed };
}

/**
 * Repairs (0)-(4). With `daniels`, (0)/(1) are skipped (the load guardrail's
 * spacing repair replaces them) and the ramp repair may scale easy runs too
 * once no quality or long session can shrink further.
 */
function repairLegacy(
  plan: TrainingPlan,
  ctx: PlanGuardrailContext,
  daniels: boolean,
): { plan: TrainingPlan; fixed: GuardrailViolation[] } {
  const backToBack = !daniels;
  const fixed: GuardrailViolation[] = [];
  let weeks = cloneWeeks(plan).sort((a, b) => a.weekNumber - b.weekNumber);

  // (0) Back-to-back hard across a week boundary: downgrade day 1 of the later
  // week to easy (the same fix (1) applies within a week).
  for (let wi = 1; wi < weeks.length && backToBack; wi++) {
    const first = hardAcrossWeeks(weeks[wi - 1], weeks[wi]);
    if (!first) continue;
    // Before a race, the day before it gives way.
    const at = isRaceDay(first) ? wi - 1 : wi;
    const week = weeks[at];
    const hard = at === wi ? first : (dayOf(week, 7) as PlanDay);
    if (isRaceDay(hard)) continue;
    weeks[at] = { ...week, days: week.days.map((d) => (d === hard ? downgradeToEasy(d) : d)) };
    fixed.push({
      rule: 'back_to_back_hard',
      severity: 'error',
      weekNumber: week.weekNumber,
      message: `Repaired: converted week ${week.weekNumber} day ${hard.day} to an easy run.`,
    });
  }

  // Per-week structural repairs (independent of load projection).
  weeks = weeks.map((week) => {
    let days = [...week.days].sort((a, b) => a.day - b.day);

    // (1) Back-to-back hard: downgrade the later day to easy.
    for (let i = 1; i < days.length && backToBack; i++) {
      if (days[i].day === days[i - 1].day + 1 && isHardDay(days[i]) && isHardDay(days[i - 1])) {
        const k = isRaceDay(days[i]) ? i - 1 : i;
        if (isRaceDay(days[k])) continue;
        days[k] = downgradeToEasy(days[k]);
        fixed.push({
          rule: 'back_to_back_hard',
          severity: 'error',
          weekNumber: week.weekNumber,
          message: `Repaired: converted day ${days[k].day} to an easy run.`,
        });
      }
    }

    // (2) Weekly rest minimum: convert the lowest-load non-quality day to rest.
    const restCount = days.filter(isRestDay).length;
    if (restCount < MIN_REST_DAYS) {
      const candidates = days
        .map((d, idx) => ({ idx, day: d, load: dayTss(d) }))
        .filter((c) => !isRestDay(c.day) && !isHardDay(c.day))
        .sort((a, b) => a.load - b.load);
      const needed = MIN_REST_DAYS - restCount;
      for (let k = 0; k < needed && k < candidates.length; k++) {
        const { idx, day } = candidates[k];
        days[idx] = {
          ...day,
          sessions: [
            makeSession('rest', 0, 3.0, {
              date: day.date,
              rationale: 'Inserted a rest day to meet the weekly recovery minimum.',
            }),
          ],
        };
        fixed.push({
          rule: 'rest_minimum',
          severity: 'error',
          weekNumber: week.weekNumber,
          message: `Repaired: converted day ${day.day} to a rest day.`,
        });
      }
    }

    // (3) Long-run cap.
    days = capLongRun(days, week.weekNumber, fixed);

    return withWeekTotals({ ...week, days });
  });

  // (4) Ramp: scale loading weeks down until within cap.
  const useCtlRamp = ctx.seedCtl !== undefined && hasTargetTss({ ...plan, weeks });
  const experience = ctx.experienceLevel ?? 'intermediate';
  const rampCap = ctlRampCap(experience);
  const loadingOrder = weeks
    .filter(isLoadingWeek)
    .sort((a, b) => a.weekNumber - b.weekNumber)
    .map((w) => w.weekNumber);

  let prevLoadTss: number | undefined;
  for (const weekNumber of loadingOrder) {
    const idx = weeks.findIndex((w) => w.weekNumber === weekNumber);
    const prev = prevLoadTss;
    let cut: PlanWeek | null = null;

    if (useCtlRamp) {
      cut = cutWeek(weeks[idx], 0.85, daniels, (w) => {
        const now = weeks.map((x, i) => (i === idx ? w : x));
        const rises = projectWeekRises({ ...plan, weeks: now }, ctx.seedCtl ?? 0, ctx.seedAtl ?? 0);
        return (rises.get(weekNumber)?.rise ?? 0) > rampCap;
      });
    } else if (prev !== undefined && prev > 0) {
      cut = cutWeek(weeks[idx], 0.9, daniels, (w) => weekTss(w) > prev * MAX_WEEKLY_RAMP);
    }

    if (cut) {
      weeks[idx] = cut;
      const detail = useCtlRamp
        ? `CTL rise ≤ ${rampCap} pts/week`
        : `≤ ${Math.round((MAX_WEEKLY_RAMP - 1) * 100)}% week-over-week`;
      fixed.push({
        rule: 'ramp',
        severity: 'error',
        weekNumber,
        message: `Repaired: scaled week ${weekNumber} down to keep the ramp within cap (${detail}).`,
      });
    }
    prevLoadTss = weekTss(weeks[idx]);
  }

  return { plan: { ...plan, weeks }, fixed };
}

// --- Next-workout readiness guardrail (RACE-023) ---

/**
 * Validate a single next-workout suggestion against today's readiness: with
 * LOW readiness (e.g. an elevated resting HR) no hard (quality) session and no
 * long run is allowed. Returns the violations (empty = allowed).
 */
export function validateNextWorkout(
  suggestion: WorkoutSuggestion,
  readiness: Readiness | undefined | null,
): GuardrailViolation[] {
  if (!isLowReadiness(readiness)) return [];
  if (!QUALITY_TYPES.has(suggestion.type) && suggestion.type !== 'long') return [];
  return [
    {
      rule: 'readiness-low-no-hard',
      message: `Readiness is low (${readiness?.score}/100), so no ${suggestion.type} session is allowed today.`,
      severity: 'error',
    },
  ];
}

/**
 * Enforce {@link validateNextWorkout}: a disallowed suggestion becomes an easy
 * 40-minute run at the athlete's own threshold anchor (recovered from the
 * session's pace). An allowed suggestion is returned unchanged.
 */
export function enforceNextWorkoutReadiness(
  suggestion: WorkoutSuggestion,
  readiness: Readiness | undefined | null,
): WorkoutSuggestion {
  if (validateNextWorkout(suggestion, readiness).length === 0) return suggestion;
  return carryPaceAnchors(
    suggestion,
    makeSession('easy', 40, thresholdFromSession(suggestion), {
      date: suggestion.date,
      ...(suggestion.vdot !== undefined ? { vdot: suggestion.vdot } : {}),
      rationale: `Your readiness is low (${readiness?.score}/100), so today's ${suggestion.type} session was swapped for an easy run.`,
    }),
  );
}

// --- Next-workout heat guardrail (RACE-022) ---

/**
 * Validate a next-workout suggestion against today's heat adjustment: when
 * hard running is not recommended (temperature + dew point above 180 °F) no
 * quality session, no long run and no pace target is allowed. Returns the
 * violations (empty = allowed). `applyHeatToWorkout` (planner) always yields an
 * allowed suggestion.
 */
export function validateNextWorkoutHeat(
  suggestion: WorkoutSuggestion,
  heat: HeatAdjustment | undefined | null,
): GuardrailViolation[] {
  if (!heat?.notRecommended) return [];
  const violations: GuardrailViolation[] = [];
  if (isHardOrLong(suggestion.type)) {
    violations.push({
      rule: 'heat-not-recommended-no-hard',
      message: `Temperature + dew point is ${heat.sumF}°F, so no ${suggestion.type} session is allowed today.`,
      severity: 'error',
    });
  }
  if (suggestion.targetPaceSecPerKm !== undefined) {
    violations.push({
      rule: 'heat-not-recommended-no-pace',
      message: `Temperature + dew point is ${heat.sumF}°F, so the session must be run by effort, not to a pace target.`,
      severity: 'error',
    });
  }
  return violations;
}
