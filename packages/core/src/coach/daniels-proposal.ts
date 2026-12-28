/**
 * PLAN-026/027: the LLM's structural plan proposal (phase + workout type per
 * day, plus an optional library id per quality slot) materialized through the
 * Daniels builder's slots.
 *
 * The Daniels plan owns every number and every slot: which days are quality,
 * long, easy, rest or race, and every distance, pace and phase. The proposal
 * may:
 *
 * - attach its rationale to a session whose kind (quality, long or easy) it
 *   agrees with (PLAN-026);
 * - pick, for a quality slot, one of the library sessions the code offers for
 *   that slot ({@link danielsSlotOffers}, PLAN-027). Code builds the chosen
 *   session at the athlete's paces and fits it to the slot's distance; the
 *   model never emits a number.
 *
 * It never adds or drops a run, moves a quality session or touches the race:
 * Daniels weeks are sized so tightly against the long-run share and spike caps
 * that dropping even one easy day breaks them.
 *
 * The caller re-validates the result with `validateDanielsPlan` and falls back
 * to the rationale-only overlay, then to the builder's plan, if it ever fails.
 */
import type {
  LlmPlanProposal,
  PlanDay,
  PlanWeek,
  TrainingPlan,
  Units,
  WorkoutSuggestion,
  WorkoutType,
} from '@stride/schemas';
import { createLogger } from '../log';
import { isoWeekday } from '../science/dates';
import { rationaleCheckFacts } from './check-facts';
import { checkClaudeText } from './checked-text';
import {
  danielsWeekTotals,
  fitQualityToDistance,
  padCooldown,
  structuredSessionTss,
} from './daniels-plan';
import { sessionDistanceM, trimSessionToCaps } from './guardrail-daniels';
import { QUALITY_TYPES } from './planner';
import { planDayDate } from './replan';
import {
  DANIELS_WORKOUTS,
  type DanielsWorkoutFamily,
  danielsWorkout,
  workoutsFor,
} from './workouts';

const log = createLogger('coach');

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
 * Engineering default: at most this many library sessions are offered per
 * quality slot (the current one first). Keeps the prompt short; Daniels'
 * tables rarely hold more than a handful per family and volume bracket.
 */
export const SLOT_OFFER_MAX = 4;

/** Families whose slots the model may re-choose (combo and strides stay as built). */
const SWAPPABLE: ReadonlySet<DanielsWorkoutFamily> = new Set(['T', 'I', 'R']);

/** One library session offered for a quality slot. */
export interface SlotOption {
  id: string;
  title: string;
}

/** The library sessions the code offers for one quality slot (PLAN-027). */
export interface SlotOffer {
  weekNumber: number;
  /** 1 = Monday … 7 = Sunday. */
  day: number;
  /** The builder's session (always offered, first). */
  current: string;
  options: SlotOption[];
}

/** The plan's description units (the builder's: `preferences.units`). */
export function planUnits(plan: TrainingPlan): Units {
  return plan.goal.preferences?.units === 'mi' ? 'imperial' : 'metric';
}

const isH = (id: string) => DANIELS_WORKOUTS[id]?.title.includes(' H ') === true;

/**
 * Build library session `id` for the slot `s` holds in `week`: the builder's
 * own steps (library session at the slot's VDOT and the week's volume, trimmed
 * to the caps, fitted under the slot's distance, the rest padded onto the
 * cool-down), so the slot keeps its distance and the week its shape. Undefined
 * when it does not fit. Every number comes from core.
 */
export function materializeSlotChoice(
  s: WorkoutSuggestion,
  id: string,
  week: PlanWeek,
  units: Units,
): WorkoutSuggestion | undefined {
  const vdot = s.vdot;
  const threshold = s.thresholdSpeedMps;
  const weekKm = week.targetDistanceKm;
  if (vdot === undefined || threshold === undefined || weekKm === undefined) return undefined;
  if (s.libraryId === id) return s;
  const slotM = sessionDistanceM(s);
  let out: WorkoutSuggestion;
  try {
    out = danielsWorkout(id, { vdot, weeklyKm: weekKm, units });
  } catch {
    return undefined;
  }
  out = trimSessionToCaps(out, weekKm * 1000, units).session;
  const fit = fitQualityToDistance(out, slotM, units);
  if (!fit) return undefined;
  out = padCooldown(fit, slotM - sessionDistanceM(fit), units, { vdot });
  out = {
    ...out,
    ...(s.date !== undefined ? { date: s.date } : {}),
    vdot: s.vdot,
    thresholdSpeedMps: threshold,
  };
  return { ...out, targetTss: structuredSessionTss(out.steps ?? [], threshold) };
}

/**
 * The library sessions the code offers for each quality slot of a Daniels race
 * plan: the slot's own family (T, I or R; H stays H) eligible at the week's
 * volume and the slot's VDOT, that can be fitted to the slot's distance. The
 * builder's session comes first; at most {@link SLOT_OFFER_MAX}. Marathon
 * plans (their Q sessions are fixed by the 2Q programme), taper weeks, legacy
 * plans and slots with nothing to choose are left out.
 */
export function danielsSlotOffers(plan: TrainingPlan): SlotOffer[] {
  if (plan.methodology !== 'daniels' || plan.goal.distance === 'marathon') return [];
  const units = planUnits(plan);
  const out: SlotOffer[] = [];
  for (const week of plan.weeks) {
    // Taper weeks keep the taper's cut sessions (PLAN-016): nothing to re-choose.
    if (week.phase === 'taper') continue;
    for (const day of week.days) {
      const s = day.sessions[0];
      if (!s || day.sessions.length !== 1 || sessionSlot(s) !== 'quality' || !s.libraryId) {
        continue;
      }
      const def = DANIELS_WORKOUTS[s.libraryId];
      if (!def || !SWAPPABLE.has(def.family) || s.vdot === undefined) continue;
      if (week.targetDistanceKm === undefined) continue;
      const ids = workoutsFor(def.family, week.targetDistanceKm, { vdot: s.vdot }).filter(
        (id) => id !== s.libraryId && isH(id) === isH(s.libraryId as string),
      );
      const options: SlotOption[] = [{ id: s.libraryId, title: s.title }];
      for (const id of ids) {
        if (options.length >= SLOT_OFFER_MAX) break;
        const built = materializeSlotChoice(s, id, week, units);
        if (built) options.push({ id, title: built.title });
      }
      if (options.length > 1) {
        out.push({ weekNumber: week.weekNumber, day: day.day, current: s.libraryId, options });
      }
    }
  }
  return out;
}

interface ProposedDay {
  type: WorkoutType;
  rationale: string;
  libraryId?: string;
}

/**
 * Apply `proposal` to the Daniels `plan` under the rules above. Duplicate weeks
 * and days are deduped (first wins); out-of-range ones are ignored. A library
 * id is honoured only when `offers` holds it for that exact slot and the
 * proposed type is a quality type; then the session is rebuilt by
 * {@link materializeSlotChoice} and the week totals re-summed. Without
 * `offers`, only rationale is applied and no number changes.
 *
 * A rationale loses the sentences whose numbers are not the session's own or its
 * week's (#1144); when that rejects it, the session keeps the text Stride wrote.
 */
export function applyProposalToDanielsPlan(
  plan: TrainingPlan,
  proposal: LlmPlanProposal,
  offers: readonly SlotOffer[] = [],
): TrainingPlan {
  const byWeek = new Map<number, Map<number, ProposedDay>>();
  for (const w of proposal.weeks) {
    if (byWeek.has(w.weekNumber)) continue;
    const days = new Map<number, ProposedDay>();
    for (const d of w.days) {
      if (d.dayOfWeek < 1 || d.dayOfWeek > 7 || days.has(d.dayOfWeek)) continue;
      days.set(d.dayOfWeek, {
        type: d.workoutType,
        rationale: d.rationale,
        ...(d.libraryId !== undefined ? { libraryId: d.libraryId } : {}),
      });
    }
    byWeek.set(w.weekNumber, days);
  }
  const offered = new Map(offers.map((o) => [`${o.weekNumber}:${o.day}`, o]));
  const units = planUnits(plan);
  let trimmed = 0;
  let replaced = 0;

  const weeks = plan.weeks.map((week): PlanWeek => {
    const proposed = byWeek.get(week.weekNumber);
    if (!proposed) return week;
    let swapped = false;
    const days = week.days.map((day): PlanDay => {
      const p = proposed.get(isoWeekday(planDayDate(plan, week, day)));
      const s = day.sessions[0];
      if (!p || !s || day.sessions.length !== 1) return day;
      const have = sessionSlot(s);
      if (have === 'other' || have !== slotKind(p.type)) return day;
      let session = s;
      const offer = offered.get(`${week.weekNumber}:${day.day}`);
      if (
        have === 'quality' &&
        p.libraryId !== undefined &&
        p.libraryId !== s.libraryId &&
        offer?.options.some((o) => o.id === p.libraryId)
      ) {
        const built = materializeSlotChoice(s, p.libraryId, week, units);
        if (built) {
          session = built;
          swapped = true;
        }
      }
      if (p.rationale.trim() !== '') {
        const checked = checkClaudeText(
          p.rationale,
          rationaleCheckFacts(session, week, plan.goal, units),
        );
        if (checked.rejected) replaced++;
        else session = { ...session, rationale: checked.text };
        if (!checked.rejected && checked.removed.length > 0) trimmed++;
      }
      return session === s ? day : { ...day, sessions: [session] };
    });
    const next = { ...week, days };
    return swapped ? danielsWeekTotals(next) : next;
  });
  if (trimmed > 0 || replaced > 0) {
    log.debug('dropped numbers that are not in the facts from the session reasons', {
      path: 'plan-proposal',
      trimmed,
      replaced,
    });
  }
  return { ...plan, weeks };
}

/** The proposal without library ids: the PLAN-026 rationale-only overlay. */
export function rationaleOnly(proposal: LlmPlanProposal): LlmPlanProposal {
  return {
    weeks: proposal.weeks.map((w) => ({
      ...w,
      days: w.days.map(({ libraryId: _id, ...d }) => d),
    })),
  };
}
