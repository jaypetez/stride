/**
 * PLAN-028 property helper: every easy, recovery and long session of a
 * Daniels plan has a target pace inside `danielsPaces(vdot).easy` at its own
 * VDOT anchor, both ends rounded to whole seconds like the target itself.
 */
import type { TrainingPlan, WorkoutStep } from '@stride/schemas';
import { danielsPaces } from '../src/science/index';

const E_TYPES = new Set(['easy', 'recovery', 'long']);

const QUALITY = new Set(['M', 'T', 'I', 'R']);

/** True when a session's steps hold M, T, I or R work (a marathon M or T-L-T long run). */
function hasQualitySteps(steps: readonly WorkoutStep[] | undefined): boolean {
  return (steps ?? []).some((st) =>
    'repeat' in st ? hasQualitySteps(st.steps) : QUALITY.has(st.intensity),
  );
}

/**
 * One message per E-type session whose target pace is missing or outside E.
 * A long run with quality steps (the marathon's M and T-L-T long runs) is
 * paced by its work, not E, and is skipped.
 */
export function eRangeViolations(plan: TrainingPlan): string[] {
  const out: string[] = [];
  for (const w of plan.weeks) {
    for (const d of w.days) {
      for (const s of d.sessions) {
        if (!E_TYPES.has(s.type) || hasQualitySteps(s.steps)) continue;
        const at = `week ${w.weekNumber} day ${d.day} ${s.type}`;
        if (s.vdot === undefined || s.targetPaceSecPerKm === undefined) {
          out.push(`${at}: no VDOT anchor or target pace`);
          continue;
        }
        const e = danielsPaces(s.vdot).easy;
        const fast = Math.round(e.fast.secPerKm);
        const slow = Math.round(e.slow.secPerKm);
        if (s.targetPaceSecPerKm < fast || s.targetPaceSecPerKm > slow) {
          out.push(`${at}: ${s.targetPaceSecPerKm} s/km is outside E ${fast}-${slow} s/km`);
        }
      }
    }
  }
  return out;
}
