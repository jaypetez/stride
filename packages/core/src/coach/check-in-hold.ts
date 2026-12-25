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
import type { WorkoutSuggestion } from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from '../science/dates';
import {
  easyInstead,
  ILLNESS_ABOVE_NECK_CLEAR_DAYS,
  ILLNESS_ABOVE_NECK_MAX_MIN,
  ILLNESS_MIN_EASY_DAYS,
  ILLNESS_SYSTEMIC_CLEAR_DAYS,
  isQualitySession,
} from './disruptions';
import type { IllnessKind } from './safety';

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

/** Why a suggestion was eased. It may reach a home screen, so it names no symptom. */
export const EASY_FOR_NOW = 'Easy running only for now.';

/**
 * The suggested workout under `hold`, by the rules `adaptForIllness` gives the plan: nothing while training is stopped,
 * no run on a rest day, and on an easy day an easy run in place of a harder or longer one. A rest day stays one. Null:
 * nothing to suggest.
 */
export function suggestionInHold(
  next: WorkoutSuggestion,
  hold: CheckInHold | null,
): WorkoutSuggestion | null {
  if (!hold) return next;
  if (hold.phase === 'stopped') return null;
  if (next.type === 'rest') return next;
  if (hold.phase === 'rest') return null;
  const maxMin =
    hold.symptom === 'above_neck' ? ILLNESS_ABOVE_NECK_MAX_MIN : Number.POSITIVE_INFINITY;
  const easy = (next.type === 'easy' || next.type === 'recovery') && !isQualitySession(next);
  if (easy && (next.targetDurationSec ?? Number.POSITIVE_INFINITY) <= maxMin * 60) return next;
  const eased = easyInstead(next, EASY_FOR_NOW, maxMin);
  return eased.type === 'easy' || eased.type === 'rest' ? eased : null;
}
