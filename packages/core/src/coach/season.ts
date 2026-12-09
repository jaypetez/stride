/**
 * Season skeleton (PLAN-020): Daniels' four-phase allocation and stepwise
 * weekly mileage.
 *
 * Source: J. Daniels, *Daniels' Running Formula*, 4th ed. (DRF4). Phases come
 * from ch. 10 (Figure 10.2); the mileage rules from ch. 4 and 13, which reject
 * the weekly 10% rule in favour of holding a level and then stepping it; the
 * marathon variation from ch. 16.
 *
 * Everything here is distance-first: kilometres are the primary unit, and any
 * minutes are derived from them elsewhere. Pure and deterministic; nothing
 * reads the clock.
 */
import type { DanielsPhase, PlanPhase } from '@stride/schemas';

export type { DanielsPhase } from '@stride/schemas';

/** The phases in the order a season runs through them. */
export const DANIELS_PHASES: readonly DanielsPhase[] = ['I', 'II', 'III', 'IV'];

/**
 * Daniels' season-planning priorities (DRF4 ch. 10, Figure 10.2). Entry `i`
 * is the phase that priority number `i + 1` belongs to. A season of N weeks
 * gives a phase one week for every priority number <= N in its box.
 */
export const DANIELS_PRIORITY: readonly DanielsPhase[] = [
  'I', // 1
  'I', // 2
  'I', // 3
  'IV', // 4
  'IV', // 5
  'IV', // 6
  'II', // 7
  'II', // 8
  'II', // 9
  'III', // 10
  'III', // 11
  'III', // 12
  'I', // 13
  'III', // 14
  'III', // 15
  'III', // 16
  'IV', // 17
  'II', // 18
  'II', // 19
  'II', // 20
  'I', // 21
  'IV', // 22
  'I', // 23
  'IV', // 24
];

/**
 * Weeks of regular running that let a runner skip phase I (DRF4 ch. 10).
 */
export const PHASE_I_SKIP_MIN_WEEKS = 6;

/**
 * Weeks of recent demanding work (the last 3–4 weeks) that let a runner start
 * in phase III (DRF4 ch. 10). The lower bound of Daniels' range.
 */
export const START_AT_III_MIN_DEMANDING_WEEKS = 3;

/** A break of at least this many weeks means phase I must be rebuilt (DRF4 ch. 10). */
export const BREAK_RESETS_PHASE_I_WEEKS = 4;

/**
 * Phase I lasts 4–6 weeks after a break (DRF4 ch. 10). We guarantee the lower
 * bound; the season length decides whether it gets more.
 */
export const PHASE_I_AFTER_BREAK_MIN_WEEKS = 4;

/** Options for {@link allocateDanielsPhases}. */
export interface DanielsAllocationOptions {
  /** Skip phase I (the runner has >= {@link PHASE_I_SKIP_MIN_WEEKS} weeks of regular running). */
  skipPhaseI?: boolean;
  /** Start in phase III (recent weeks held demanding work). Implies skipping phase I. */
  startAtIII?: boolean;
  /**
   * Returning after a break of >= {@link BREAK_RESETS_PHASE_I_WEEKS} weeks:
   * phase I gets at least {@link PHASE_I_AFTER_BREAK_MIN_WEEKS} weeks. Wins
   * over `skipPhaseI` and `startAtIII`.
   */
  returningFromBreak?: boolean;
}

/** How many weeks each phase gets, and the phase of each week in order. */
export interface DanielsAllocation {
  counts: Record<DanielsPhase, number>;
  /** One entry per week, week 1 first: all I weeks, then II, III, IV. */
  weeks: DanielsPhase[];
}

/**
 * Split a season of `weeks` weeks into Daniels' phases I–IV (DRF4 ch. 10,
 * Figure 10.2): walk the priority list and give each priority number <= N a
 * week in its phase. Phases always run I -> II -> III -> IV.
 *
 * Engineering default: above 24 weeks the extra weeks go to the first phase
 * the season uses (I, or II when phase I is skipped, or III when starting at
 * III), extending the base. Skipped phases' priority boxes are passed over, so
 * a skipped season still fills N weeks from the remaining boxes.
 */
export function allocateDanielsPhases(
  weeks: number,
  opts: DanielsAllocationOptions = {},
): DanielsAllocation {
  if (!Number.isInteger(weeks) || weeks < 1) {
    throw new RangeError(`weeks must be a positive integer, got ${weeks}`);
  }
  const fromBreak = opts.returningFromBreak === true;
  const startAtIII = opts.startAtIII === true && !fromBreak;
  const skipI = (opts.skipPhaseI === true || startAtIII) && !fromBreak;
  const excluded = new Set<DanielsPhase>(startAtIII ? ['I', 'II'] : skipI ? ['I'] : []);
  const overflow: DanielsPhase = startAtIII ? 'III' : skipI ? 'II' : 'I';

  const assigned: DanielsPhase[] = [];
  for (const phase of DANIELS_PRIORITY) {
    if (assigned.length === weeks) break;
    if (!excluded.has(phase)) assigned.push(phase);
  }
  while (assigned.length < weeks) assigned.push(overflow);

  if (fromBreak) {
    // Rebuild phase I by taking the lowest-priority (last assigned) weeks.
    const need = Math.min(weeks, PHASE_I_AFTER_BREAK_MIN_WEEKS);
    let have = assigned.filter((p) => p === 'I').length;
    for (let i = assigned.length - 1; i >= 0 && have < need; i--) {
      if (assigned[i] !== 'I') {
        assigned[i] = 'I';
        have++;
      }
    }
  }

  const counts: Record<DanielsPhase, number> = { I: 0, II: 0, III: 0, IV: 0 };
  for (const p of assigned) counts[p]++;
  const sequence: DanielsPhase[] = [];
  for (const p of DANIELS_PHASES) {
    for (let i = 0; i < counts[p]; i++) sequence.push(p);
  }
  return { counts, weeks: sequence };
}

/** What a runner's recent history says about where the season may start. */
export interface DanielsEntryInput {
  /** Consecutive weeks of regular running up to now. */
  weeksOfRegularRunning: number;
  /** Of the most recent weeks, how many held demanding (quality) work. */
  demandingWeeks?: number;
  /** Length of a training break that just ended, in weeks (0 = none). */
  breakWeeks?: number;
}

/**
 * The skip rules of DRF4 ch. 10 as {@link allocateDanielsPhases} options. A
 * break of >= 4 weeks forces phase I back in; >= 6 weeks of regular running
 * permits skipping phase I; >= 3 recent demanding weeks (on top of that)
 * permit starting in phase III. These are permissions: the caller decides.
 */
export function danielsEntryOptions(input: DanielsEntryInput): DanielsAllocationOptions {
  if ((input.breakWeeks ?? 0) >= BREAK_RESETS_PHASE_I_WEEKS) return { returningFromBreak: true };
  const skipPhaseI = input.weeksOfRegularRunning >= PHASE_I_SKIP_MIN_WEEKS;
  const startAtIII = skipPhaseI && (input.demandingWeeks ?? 0) >= START_AT_III_MIN_DEMANDING_WEEKS;
  return { skipPhaseI, startAtIII };
}

/**
 * The fixed mapping from a Daniels phase to the legacy {@link PlanPhase}
 * enum, which stored plans, the LLM structured output and Android all read.
 */
export const DANIELS_TO_PLAN_PHASE: Readonly<Record<DanielsPhase, PlanPhase>> = {
  I: 'base',
  II: 'build',
  III: 'build',
  IV: 'peak',
};

/** A week's role outside its Daniels phase. */
export type SeasonWeekRole = 'taper' | 'recovery';

/**
 * The legacy plan phase of a week: I -> base, II -> build, III -> build,
 * IV -> peak. A taper week is `taper` and a recovery or return week is
 * `recovery`, whatever its Daniels phase.
 */
export function danielsToPlanPhase(phase: DanielsPhase, role?: SeasonWeekRole): PlanPhase {
  if (role === 'taper') return 'taper';
  if (role === 'recovery') return 'recovery';
  return DANIELS_TO_PLAN_PHASE[phase];
}

// ---------------------------------------------------------------------------
// Mileage
// ---------------------------------------------------------------------------

/** Weeks to hold a mileage level before stepping up: default (DRF4 ch. 4). */
export const MILEAGE_HOLD_WEEKS = 3;
/** The hold may be configured between these, inclusive (DRF4 ch. 4: "3 or 4 weeks"). */
export const MILEAGE_HOLD_WEEKS_MIN = 3;
export const MILEAGE_HOLD_WEEKS_MAX = 4;
/** Largest single step up in weekly distance: 10 miles ~ 16 km (DRF4 ch. 4). */
export const MILEAGE_STEP_MAX_KM = 16;
/** Step per weekly run: 1 mile ~ 1.6 km per run per week (DRF4 ch. 4). */
export const MILEAGE_STEP_PER_RUN_KM = 1.6;
/** Phase II weekly distance is at most phase I's last-3-week level plus this (DRF4 ch. 10, 13). */
export const PHASE_II_MAX_ABOVE_PHASE_I_KM = 16;
/** Phase I weeks whose level caps phase II (DRF4 ch. 10, 13). */
export const PHASE_II_REFERENCE_WEEKS = 3;
/** Marathon training weeks vary between these fractions of peak distance (DRF4 ch. 16). */
export const MARATHON_WEEK_MIN_FRACTION = 0.8;
export const MARATHON_WEEK_MAX_FRACTION = 1.0;

/**
 * Engineering default (no published source): weeks count as one held level
 * when each is within this fraction of a step of the latest week. Half a step
 * absorbs real-world noise yet guarantees a step itself starts a new level.
 */
export const LEVEL_BAND_STEP_FRACTION = 0.5;
/**
 * Engineering default: the most runs per week the step rule accepts. Above
 * this the 16 km cap binds anyway (10 runs * 1.6 km).
 */
export const MAX_RUNS_PER_WEEK = 14;

const round1 = (x: number) => Number(x.toFixed(1));

/** The step for `runsPerWeek` runs: min(16 km, 1.6 km * runs). */
export function mileageStepKm(runsPerWeek: number): number {
  if (!Number.isInteger(runsPerWeek) || runsPerWeek < 1 || runsPerWeek > MAX_RUNS_PER_WEEK) {
    throw new RangeError(
      `runsPerWeek must be an integer in [1, ${MAX_RUNS_PER_WEEK}], got ${runsPerWeek}`,
    );
  }
  return round1(Math.min(MILEAGE_STEP_MAX_KM, MILEAGE_STEP_PER_RUN_KM * runsPerWeek));
}

/** Options for {@link progressWeeklyKm}. */
export interface ProgressOptions {
  /** Weeks to hold a level before stepping, 3 or 4 (default {@link MILEAGE_HOLD_WEEKS}). */
  holdWeeks?: number;
}

function checkHold(holdWeeks: number): void {
  if (
    !Number.isInteger(holdWeeks) ||
    holdWeeks < MILEAGE_HOLD_WEEKS_MIN ||
    holdWeeks > MILEAGE_HOLD_WEEKS_MAX
  ) {
    throw new RangeError(
      `holdWeeks must be an integer in [${MILEAGE_HOLD_WEEKS_MIN}, ${MILEAGE_HOLD_WEEKS_MAX}], got ${holdWeeks}`,
    );
  }
}

function checkKm(name: string, km: number, positive: boolean): void {
  if (!Number.isFinite(km) || km < 0 || (positive && km === 0)) {
    throw new RangeError(`${name} must be a ${positive ? 'positive' : 'non-negative'} km value`);
  }
}

/**
 * Next week's distance in km (DRF4 ch. 4, 13). `history` is the weekly km,
 * oldest first, and must not be empty.
 *
 * - When the last `holdWeeks` weeks all sit within half a step of the latest
 *   week, the level has been held: step up from the lowest of them by
 *   min(16 km, 1.6 km * runsPerWeek).
 * - Otherwise hold at the latest week.
 * - Never above `peakKm`. Rounded to 0.1 km.
 */
export function progressWeeklyKm(
  history: readonly number[],
  runsPerWeek: number,
  peakKm: number,
  opts: ProgressOptions = {},
): number {
  const hold = opts.holdWeeks ?? MILEAGE_HOLD_WEEKS;
  checkHold(hold);
  checkKm('peakKm', peakKm, true);
  if (history.length === 0) throw new RangeError('history needs at least one week');
  for (const km of history) checkKm('history', km, false);
  const step = mileageStepKm(runsPerWeek);
  const latest = history[history.length - 1] as number;
  const tail = history.slice(-hold);
  const band = LEVEL_BAND_STEP_FRACTION * step;
  const held = tail.length === hold && tail.every((km) => Math.abs(km - latest) <= band);
  const next = held ? Math.min(...tail) + step : latest;
  return round1(Math.min(peakKm, next));
}

/** The phase II ceiling: the lowest of phase I's last 3 weeks plus 16 km (DRF4 ch. 10, 13). */
export function phaseIICapKm(phaseIWeeksKm: readonly number[]): number | undefined {
  if (phaseIWeeksKm.length === 0) return undefined;
  for (const km of phaseIWeeksKm) checkKm('phaseIWeeksKm', km, false);
  const ref = Math.min(...phaseIWeeksKm.slice(-PHASE_II_REFERENCE_WEEKS));
  return round1(ref + PHASE_II_MAX_ABOVE_PHASE_I_KM);
}

/** A marathon plan's weekly range: 0.8–1.0 of peak (DRF4 ch. 16). */
export function marathonWeeklyKmRange(peakKm: number): { minKm: number; maxKm: number } {
  checkKm('peakKm', peakKm, true);
  return {
    minKm: round1(peakKm * MARATHON_WEEK_MIN_FRACTION),
    maxKm: round1(peakKm * MARATHON_WEEK_MAX_FRACTION),
  };
}

/** Inputs for {@link seasonSkeleton}. */
export interface SeasonOptions extends DanielsAllocationOptions, ProgressOptions {
  /** The runner's current weekly distance: week 1's level (km). */
  startKm: number;
  runsPerWeek: number;
  /** The runner's chosen peak weekly distance (km). */
  peakKm: number;
}

/** One week of a season skeleton. */
export interface SeasonWeek {
  weekNumber: number;
  danielsPhase: DanielsPhase;
  /** The legacy phase via {@link danielsToPlanPhase}. */
  phase: PlanPhase;
  weeklyKm: number;
}

/**
 * A season skeleton: the Daniels phase, legacy phase and weekly km of each
 * week. Week 1 is `startKm` (capped at peak); each later week is
 * {@link progressWeeklyKm} of the weeks before it, and phase II weeks never
 * exceed {@link phaseIICapKm} of the phase I weeks (or `startKm` + 16 km when
 * phase I is skipped, an engineering default: the current level stands in for
 * phase I's).
 */
export function seasonSkeleton(weeks: number, opts: SeasonOptions): SeasonWeek[] {
  const { weeks: phases } = allocateDanielsPhases(weeks, opts);
  checkKm('startKm', opts.startKm, false);
  checkKm('peakKm', opts.peakKm, true);
  const hold = opts.holdWeeks ?? MILEAGE_HOLD_WEEKS;
  checkHold(hold);
  mileageStepKm(opts.runsPerWeek);

  const phaseIKm: number[] = [];
  const history: number[] = [];
  const out: SeasonWeek[] = [];
  phases.forEach((danielsPhase, i) => {
    let km =
      i === 0
        ? round1(Math.min(opts.peakKm, opts.startKm))
        : progressWeeklyKm(history, opts.runsPerWeek, opts.peakKm, { holdWeeks: hold });
    if (danielsPhase === 'II') {
      const cap = phaseIICapKm(phaseIKm) ?? round1(opts.startKm + PHASE_II_MAX_ABOVE_PHASE_I_KM);
      km = Math.min(km, cap);
    }
    if (danielsPhase === 'I') phaseIKm.push(km);
    history.push(km);
    out.push({
      weekNumber: i + 1,
      danielsPhase,
      phase: danielsToPlanPhase(danielsPhase),
      weeklyKm: km,
    });
  });
  return out;
}
