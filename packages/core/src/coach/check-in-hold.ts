/**
 * How long an illness check-in holds (#1134, #1135). The answer belongs to the
 * runner, never to a plan: a new plan, a re-plan or an undo changes nothing.
 *
 * - **Cardiac** (chest pain, dizziness, fainting, a racing heart): training is
 *   stopped until the runner confirms that a clinician has cleared them. No date
 *   and no milder answer ends it.
 * - **Systemic** (fever, below the neck): the rest and easy days that
 *   `adaptForIllness` already gives, counted from the last such answer.
 * - **Above the neck** (a head cold): that day only.
 *
 * Pure: local dates (YYYY-MM-DD) in, a hold out. A date before the answer (the
 * clock or the time zone moved back) counts as the day of the answer, so a
 * clock change never ends a hold early.
 */
import type { HeatAdjustment, TrainingPlan, WorkoutSuggestion } from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from '../science/dates';
import { danielsWeekTotals } from './daniels-plan';
import {
  easyInstead,
  HEAD_COLD_REASON,
  hasHardWork,
  ILLNESS_ABOVE_NECK_CLEAR_DAYS,
  ILLNESS_ABOVE_NECK_MAX_MIN,
  ILLNESS_MIN_EASY_DAYS,
  ILLNESS_REST_REASON,
  ILLNESS_SYSTEMIC_CLEAR_DAYS,
  ILLNESS_SYSTEMIC_EASY_MAX_MIN,
  NECK_CHECK_NOTE,
} from './disruptions';
import { EASY_FOR_NOW, NO_RUNNING_FOR_NOW, PAUSED_FOR_NOW } from './hold-words';
import { sessionKey } from './matching';
import { holdOn } from './plan-keep';
import { applyHeatToWorkout, makeSession, thresholdFromSession } from './planner';
import { planDayDate } from './replan';
import type { IllnessKind } from './safety';

export * from './hold-words';

/** The check-in to keep: what was reported, when, and since when without a break. */
export interface CheckInAnswer {
  symptom: Exclude<IllnessKind, 'none'>;
  /** The last day it was reported. */
  answeredOn: string;
  /** The first day of this spell: a repeated answer keeps it. */
  since: string;
}

export interface CheckInHold {
  symptom: CheckInAnswer['symptom'];
  since: string;
  answeredOn: string;
  /** Today: no training at all, no running, or easy running only. */
  phase: 'stopped' | 'rest' | 'easy';
  /** The last day without running; null when nothing but clearance ends the hold or it has none. */
  restUntil: string | null;
  /** The last day of the hold; null when only clearance ends it. */
  until: string | null;
  ends: 'clinician_clearance' | 'date';
}

const DATE = /^\d{4}-\d{2}-\d{2}$/;

function checked(date: string): string {
  const ms = DATE.test(date) ? Date.parse(`${date}T00:00:00Z`) : Number.NaN;
  if (Number.isNaN(ms) || new Date(ms).toISOString().slice(0, 10) !== date) {
    throw new RangeError('A check-in date must be a real YYYY-MM-DD date.');
  }
  return toDateKey(date);
}

/** The hold `answer` puts on `today`; null when there is none, it is over, or a clinician cleared the runner. */
export function checkInHold(
  answer: CheckInAnswer | null,
  today: string,
  cleared = false,
): CheckInHold | null {
  if (!answer) return null;
  const day = checked(today);
  const answeredOn = checked(answer.answeredOn);
  const since = checked(answer.since);
  const base = { symptom: answer.symptom, since, answeredOn };
  if (answer.symptom === 'cardiac') {
    return cleared
      ? null
      : { ...base, phase: 'stopped', restUntil: null, until: null, ends: 'clinician_clearance' };
  }
  if (answer.symptom === 'above_neck') {
    const until = addDays(answeredOn, ILLNESS_ABOVE_NECK_CLEAR_DAYS - 1);
    return day > until ? null : { ...base, phase: 'easy', restUntil: null, until, ends: 'date' };
  }
  const restUntil = addDays(answeredOn, ILLNESS_SYSTEMIC_CLEAR_DAYS - 1);
  const easyDays = Math.max(ILLNESS_MIN_EASY_DAYS, daysBetween(since, answeredOn));
  const until = addDays(restUntil, easyDays);
  if (day > until) return null;
  return { ...base, phase: day <= restUntil ? 'rest' : 'easy', restUntil, until, ends: 'date' };
}

/**
 * The answer to keep once the runner reports `symptom` on `today`. A milder
 * answer never shortens a cardiac or a fever hold, a worse one replaces a milder
 * one, and "I feel fine" (`none`) ends a head cold. Null: nothing to keep.
 */
export function recordCheckIn(
  previous: CheckInAnswer | null,
  symptom: IllnessKind,
  today: string,
): CheckInAnswer | null {
  const day = checked(today);
  const active = checkInHold(previous, day) ? previous : null;
  if (active?.symptom === 'cardiac' && symptom !== 'cardiac') return active;
  if (active?.symptom === 'systemic' && (symptom === 'above_neck' || symptom === 'none')) {
    return active;
  }
  if (symptom === 'none') return null;
  const continues = active?.symptom === symptom && active.since <= day;
  return { symptom, answeredOn: day, since: continues ? active.since : day };
}

/**
 * The suggested workout under `hold`, by the rules `adaptForIllness` gives the plan: nothing while training is stopped,
 * no run on a rest day, and on an easy day an easy run in place of a harder or longer one. A rest day stays one. Null:
 * nothing to suggest. `share` is what a pain stage on the same day leaves of each run: the longest run is the illness's
 * minutes times it. A run that is already within that is not shortened again.
 */
export function suggestionInHold(
  next: WorkoutSuggestion,
  hold: CheckInHold | null,
  share = 1,
): WorkoutSuggestion | null {
  if (!hold) return next;
  if (hold.phase === 'stopped') return null;
  if (next.type === 'rest') return next;
  if (hold.phase === 'rest') return null;
  const maxMin =
    share *
    (hold.symptom === 'above_neck' ? ILLNESS_ABOVE_NECK_MAX_MIN : ILLNESS_SYSTEMIC_EASY_MAX_MIN);
  const easy = (next.type === 'easy' || next.type === 'recovery') && !hasHardWork(next);
  if (easy && (next.targetDurationSec ?? Number.POSITIVE_INFINITY) <= maxMin * 60) return next;
  const eased = easyInstead(next, EASY_FOR_NOW, maxMin);
  return eased.type === 'easy' || eased.type === 'rest' ? eased : null;
}

/**
 * The suggested run on the day a note reports an illness (#1194), by the rule the plan follows that day
 * (`adaptForIllness`): rest with a systemic one, with a head cold easy running of at most
 * {@link ILLNESS_ABOVE_NECK_MAX_MIN} minutes. `next` has been through readiness; `heat` is applied here. Never
 * harder or longer than without the note: a run that the heat already made short and easy stays as it is.
 */
export function suggestionWhenIll(
  next: WorkoutSuggestion,
  illness: 'systemic' | 'above_neck',
  today: string,
  heat?: HeatAdjustment | null,
): WorkoutSuggestion {
  const day = toDateKey(today);
  const hold = checkInHold({ symptom: illness, answeredOn: day, since: day }, day);
  const warm = applyHeatToWorkout(next, heat);
  const held = suggestionInHold(warm, hold);
  if (held === null) {
    return makeSession('rest', 0, thresholdFromSession(next), {
      date: next.date,
      rationale: `${ILLNESS_REST_REASON} ${NECK_CHECK_NOTE}`,
    });
  }
  const why = `${HEAD_COLD_REASON} ${NECK_CHECK_NOTE}`;
  // Easy and short enough already: what made it so is still true.
  if (held === warm) return { ...warm, rationale: `${why} ${warm.rationale}` };
  // Ease first, then slow the easy pace: easing a run rebuilds it without its heat.
  const eased = suggestionInHold(next, hold) ?? held;
  return { ...applyHeatToWorkout(eased, heat), rationale: why };
}

const STRICTEST_FIRST = ['stopped', 'rest', 'easy'] as const;

/**
 * Whether what a note reports today sets the day, and not the kept `hold` (#1279): always
 * the stricter one. When they leave the same, the note does if it tells of the same
 * illness, and else the kept answer, whose words name nothing.
 */
export function noteSetsTheDay(
  illness: IllnessKind,
  hold: CheckInHold | null | undefined,
  today: string,
): boolean {
  if (illness === 'none') return false;
  if (!hold) return true;
  const day = toDateKey(today);
  const own = checkInHold({ symptom: illness, answeredOn: day, since: day }, day);
  const rank = (h: CheckInHold) => STRICTEST_FIRST.indexOf(h.phase);
  if (!own || rank(own) > rank(hold)) return false;
  return rank(own) < rank(hold) || illness === hold.symptom;
}

/** Said on a race inside a hold, in place of its targets. */
export const NO_RACE_WHILE_PAUSED = 'Do not race while training is paused.';
export const NO_RACE_FOR_NOW = 'Do not race while you are recovering.';

/**
 * {@link suggestionInHold} for the suggested run of a day a kept answer holds (#1279), with the day's heat: `next` has
 * been through readiness. It names no symptom, and it is never harder or longer than without the hold.
 */
export function suggestionOnHeldDay(
  next: WorkoutSuggestion,
  hold: CheckInHold,
  heat?: HeatAdjustment | null,
): WorkoutSuggestion {
  const warm = applyHeatToWorkout(next, heat);
  const held = suggestionInHold(warm, hold);
  if (held === null) {
    return makeSession('rest', 0, thresholdFromSession(next), {
      date: next.date,
      rationale: hold.phase === 'stopped' ? PAUSED_FOR_NOW : NO_RUNNING_FOR_NOW,
    });
  }
  if (held === warm) return warm;
  // As in suggestionWhenIll: ease first, then slow the easy pace.
  return applyHeatToWorkout(suggestionInHold(next, hold) ?? held, heat);
}

/** The planned minutes a session title ends with, e.g. "Race (22 min)": a target too. */
const TITLE_MINUTES = / \(\d+ min\)$/;

/** The race stays in the plan, with its distance (that is the event), but without a pace, a time or steps to chase. */
function raceInHold(race: WorkoutSuggestion, hold: CheckInHold): WorkoutSuggestion {
  const why = hold.phase === 'stopped' ? NO_RACE_WHILE_PAUSED : NO_RACE_FOR_NOW;
  return {
    type: race.type,
    title: race.title.replace(TITLE_MINUTES, ''),
    ...(race.date !== undefined ? { date: race.date } : {}),
    ...(race.targetDistanceM !== undefined ? { targetDistanceM: race.targetDistanceM } : {}),
    description: why,
    rationale: why,
  };
}

function sessionInHold(s: WorkoutSuggestion, hold: CheckInHold, share: number): WorkoutSuggestion {
  if (s.type === 'rest') return s;
  if (s.type === 'race') return raceInHold(s, hold);
  const held = suggestionInHold(s, hold, share);
  if (held) return held === s ? s : { ...held, ...(s.date !== undefined ? { date: s.date } : {}) };
  const rationale = hold.phase === 'stopped' ? PAUSED_FOR_NOW : NO_RUNNING_FOR_NOW;
  return makeSession('rest', 0, thresholdFromSession(s), { date: s.date, rationale });
}

/**
 * `plan` as `hold` leaves it, worked out from the hold alone: every day it still covers from `today` on is rested or
 * eased, and a stop, which no date ends, covers all of them. A surface can always show it, also when the adapted plan
 * of today is missing or failed, and it never undoes what that plan already eased. A day with a session the runner has
 * already run (`ran`, session keys) stays. A pain check-in saved in the plan (`plan.holds`) lowers the longest run by its
 * share on its days. For showing only: the saved plan never changes.
 */
export function planInHold(
  plan: TrainingPlan,
  hold: CheckInHold | null,
  today: string,
  ran: readonly string[] = [],
): TrainingPlan {
  if (!hold) return plan;
  const from = checked(today);
  const done = new Set(ran);
  const pain = (plan.holds ?? []).filter((h) => h.cause === 'pain');
  return {
    ...plan,
    weeks: plan.weeks.map((week) => {
      const days = week.days.map((day) => {
        const date = planDayDate(plan, week, day);
        const held = date >= from && (hold.until === null || date <= hold.until);
        if (!held || day.sessions.some((_, i) => done.has(sessionKey(date, i)))) return day;
        const running = hold.restUntil === null || date > hold.restUntil ? 'easy' : 'rest';
        const phase = hold.phase === 'stopped' ? 'stopped' : running;
        const share = holdOn(pain, date)?.share ?? 1;
        const sessions = day.sessions.map((s) => sessionInHold(s, { ...hold, phase }, share));
        return sessions.every((s, i) => s === day.sessions[i]) ? day : { ...day, sessions };
      });
      return days.every((d, i) => d === week.days[i]) ? week : danielsWeekTotals({ ...week, days });
    }),
  };
}
