/**
 * Taper guardrail (PLAN-022) for `methodology: 'daniels'` plans. Standalone,
 * not part of `validatePlan`: legacy plans (pinned by `guardrail.json`) are
 * untouched, and `repairPlan` has no taper repair (`applyTaper` builds tapers
 * that pass), so its "every reported violation is repaired" contract holds.
 * The Daniels planner (PLAN-023) calls {@link validateDanielsTaper} next to
 * `validatePlan`.
 *
 * Bounds: the evidence band is a 41–60% mean volume cut (Bosquet 2007); the
 * guardrail fails only clearly wrong tapers, outside 30–70%, longer than 21
 * days (Smyth & Lawlor 2021), or not strictly progressive (Wang 2023).
 */
import type { GuardrailViolation, PlanWeek, RaceDistance, TrainingPlan } from '@stride/schemas';
import { resolveRaceDistanceM } from './planner';
import { TAPER_MAX_DAYS, type TaperSummary, taperSummaryOf } from './taper';

/** Engineering default: a taper's mean cut below this is no taper (Bosquet 2007's band is 41–60%). */
export const TAPER_GUARDRAIL_MIN_MEAN_CUT = 0.3;
/** Engineering default: a mean cut above this detrains (Bosquet 2007's band is 41–60%). */
export const TAPER_GUARDRAIL_MAX_MEAN_CUT = 0.7;

const pct = (x: number) => `${Math.round(x * 100)}%`;

/**
 * Check a measured taper: mean cut within
 * [{@link TAPER_GUARDRAIL_MIN_MEAN_CUT}, {@link TAPER_GUARDRAIL_MAX_MEAN_CUT}],
 * at most {@link TAPER_MAX_DAYS} days, and every taper week strictly below the
 * week before it (the first against the pre-taper week). Violation codes:
 * `daniels.taper_cut`, `daniels.taper_length`, `daniels.taper_shape`.
 */
export function validateTaper(t: TaperSummary): GuardrailViolation[] {
  const out: GuardrailViolation[] = [];
  if (t.weeks.length === 0) return out;
  if (t.meanCut < TAPER_GUARDRAIL_MIN_MEAN_CUT || t.meanCut > TAPER_GUARDRAIL_MAX_MEAN_CUT) {
    out.push({
      rule: 'daniels.taper_cut',
      severity: 'error',
      message: `The taper cuts volume ${pct(t.meanCut)} on average; keep it between ${pct(TAPER_GUARDRAIL_MIN_MEAN_CUT)} and ${pct(TAPER_GUARDRAIL_MAX_MEAN_CUT)} (41–60% is best).`,
    });
  }
  if (t.lengthDays > TAPER_MAX_DAYS) {
    out.push({
      rule: 'daniels.taper_length',
      severity: 'error',
      message: `The taper lasts ${t.lengthDays} days; it should be at most ${TAPER_MAX_DAYS}.`,
    });
  }
  let prev = t.preTaperKm;
  for (const w of t.weeks) {
    if (prev !== undefined && w.volumeKm >= prev) {
      out.push({
        rule: 'daniels.taper_shape',
        severity: 'error',
        weekNumber: w.weekNumber,
        message: `Taper week ${w.weekNumber} (${w.volumeKm.toFixed(1)} km) is not below the week before it (${prev.toFixed(1)} km); a taper only steps down.`,
      });
    }
    prev = w.volumeKm;
  }
  return out;
}

/**
 * {@link validateTaper} for a whole plan: the distance comes from the goal
 * (a custom race by its metres), the block length is the plan's week count.
 * A plan that is all taper has no normal week to measure the cut against, so
 * only its length is checked.
 */
export function validateDanielsTaper(plan: TrainingPlan): GuardrailViolation[] {
  const distance: RaceDistance | number =
    plan.goal.distance === 'custom' ? resolveRaceDistanceM(plan.goal) : plan.goal.distance;
  const weeks: readonly PlanWeek[] = plan.weeks;
  if (weeks.length === 0) return [];
  const summary = taperSummaryOf(weeks, { distance, blockWeeks: weeks.length });
  const violations = validateTaper(summary);
  return summary.preTaperKm === undefined
    ? violations.filter((v) => v.rule === 'daniels.taper_length')
    : violations;
}
