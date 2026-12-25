/** Readiness v2 applied to one suggested workout: keep it or ease it, never more. */
import type { WorkoutSuggestion } from '@stride/schemas';
import { type ReadinessV2, restingHrRaised } from '../science/readiness-v2';
import { READINESS_EASY_MAX_MIN } from './disruptions';
import { carryPaceAnchors, makeSession, QUALITY_TYPES, thresholdFromSession } from './planner';

/**
 * Engineering default: with a raised resting HR the suggested run is a recovery run of at most this
 * many minutes, the shortest run readiness v1 gave for a raised resting HR.
 */
export const READINESS_RECOVERY_MAX_MIN = 30;

/**
 * On an `ease` day a hard or long session becomes easy running of at most 40
 * minutes (and never longer than it was); an easy run is cut to 40 minutes.
 * With a raised resting HR the run is a recovery run of at most 30 minutes.
 * With a fever or a cardiac symptom it becomes rest. Any other verdict returns
 * the suggestion unchanged.
 */
export function easeWorkout(
  suggestion: WorkoutSuggestion,
  readiness: ReadinessV2 | null | undefined,
  illness: 'none' | 'above_neck' | 'systemic' | 'cardiac' = 'none',
): WorkoutSuggestion {
  if (readiness?.verdict !== 'ease' || suggestion.type === 'rest') return suggestion;
  const why = [readiness.headline, readiness.reasons[0]].filter(Boolean).join(' ');
  const threshold = thresholdFromSession(suggestion);
  if (illness === 'systemic' || illness === 'cardiac') {
    return makeSession('rest', 0, threshold, { date: suggestion.date, rationale: why });
  }
  const minutes = (suggestion.targetDurationSec ?? READINESS_EASY_MAX_MIN * 60) / 60;
  const hard = QUALITY_TYPES.has(suggestion.type) || suggestion.type === 'long';
  const raised = restingHrRaised(readiness.signals);
  const most = raised ? READINESS_RECOVERY_MAX_MIN : READINESS_EASY_MAX_MIN;
  if (!hard && minutes <= most) return suggestion;
  const run = raised ? 'recovery' : 'easy';
  const type = hard || suggestion.type === 'easy' ? run : suggestion.type;
  const build = (min: number) =>
    makeSession(type, min, threshold, {
      date: suggestion.date,
      ...(suggestion.vdot !== undefined ? { vdot: suggestion.vdot } : {}),
      rationale: why,
    });
  const capped = Math.min(minutes, most);
  let eased = build(capped);
  // Easy pace can be quicker than long-run pace: cut the time so the distance never grows.
  const before = suggestion.targetDistanceM ?? 0;
  const after = eased.targetDistanceM ?? 0;
  if (before > 0 && after > before) eased = build(Math.floor((capped * before) / after));
  return carryPaceAnchors(suggestion, eased);
}
