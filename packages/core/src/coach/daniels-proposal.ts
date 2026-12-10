/**
 * PLAN-026: the LLM's structural plan proposal (phase + workout type per day)
 * materialized through the Daniels builder's slots.
 *
 * The Daniels plan owns every number and every slot: which days are quality,
 * long, easy, rest or race, and every distance, pace and phase. The proposal
 * may only attach its rationale to a session whose kind (quality, long or
 * easy) it agrees with. It never adds or drops a run, moves a quality session
 * or touches the race: Daniels weeks are sized so tightly against the long-run
 * share and spike caps that dropping even one easy day breaks them.
 *
 * The caller re-validates the result with `validateDanielsPlan` and keeps the
 * builder's plan if it ever fails. PLAN-027 lets the model choose among the
 * library sessions the code offers for a slot.
 */
import type {
  LlmPlanProposal,
  PlanDay,
  PlanWeek,
  TrainingPlan,
  WorkoutSuggestion,
  WorkoutType,
} from '@stride/schemas';
import { QUALITY_TYPES } from './planner';

/** The slot kind of a session or a proposed workout type. */
type SlotKind = 'quality' | 'long' | 'easy' | 'other';

function slotKind(type: WorkoutType): SlotKind {
  if (QUALITY_TYPES.has(type)) return 'quality';
  if (type === 'long') return 'long';
  if (type === 'easy' || type === 'recovery') return 'easy';
  return 'other';
}

/** A session's slot: a library session (structured quality) counts as quality. */
function sessionSlot(s: WorkoutSuggestion): SlotKind {
  if (s.libraryId && s.type !== 'long' && s.type !== 'race') return 'quality';
  return slotKind(s.type);
}

/**
 * Apply `proposal` to the Daniels `plan` under the rule above. Duplicate weeks
 * and days are deduped (first wins); out-of-range ones are ignored. No number
 * changes, so week totals stay as built.
 */
export function applyProposalToDanielsPlan(
  plan: TrainingPlan,
  proposal: LlmPlanProposal,
): TrainingPlan {
  const byWeek = new Map<number, Map<number, { type: WorkoutType; rationale: string }>>();
  for (const w of proposal.weeks) {
    if (byWeek.has(w.weekNumber)) continue;
    const days = new Map<number, { type: WorkoutType; rationale: string }>();
    for (const d of w.days) {
      if (d.dayOfWeek < 1 || d.dayOfWeek > 7 || days.has(d.dayOfWeek)) continue;
      days.set(d.dayOfWeek, { type: d.workoutType, rationale: d.rationale });
    }
    byWeek.set(w.weekNumber, days);
  }

  const weeks = plan.weeks.map((week): PlanWeek => {
    const proposed = byWeek.get(week.weekNumber);
    if (!proposed) return week;
    const days = week.days.map((day): PlanDay => {
      const p = proposed.get(day.day);
      const s = day.sessions[0];
      if (!p || !s || day.sessions.length !== 1 || p.rationale.trim() === '') return day;
      const have = sessionSlot(s);
      if (have === 'other' || have !== slotKind(p.type)) return day;
      return { ...day, sessions: [{ ...s, rationale: p.rationale }] };
    });
    return { ...week, days };
  });
  return { ...plan, weeks };
}
