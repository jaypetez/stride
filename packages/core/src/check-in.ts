/**
 * Keeping, answering and deleting the illness check-in (#1279), for the CLI and
 * the API. Demo requests never come here. The rules are the apps': a milder
 * answer never ends a stop or a fever, and only the runner's word that a
 * clinician has cleared them ends a stop (`coach/check-in-hold.ts`).
 */
import type { CheckInFile } from '@stride/schemas';
import { recordCheckIn } from './coach/check-in-hold';
import { EXTRA_LONG_RUN_WAIT_DAYS } from './coach/extra-long-runs';
import { classifyIllness, type IllnessKind } from './coach/safety';
import { type KeptCheckIn, keptCheckIn, loadKeptCheckIn } from './kept-check-in';
import { logger } from './log';
import { settleLongRuns } from './plan-replan-view';
import { addDays, toDateKey } from './science/dates';
import type { LocalStore } from './store/index';

const log = logger.child('check-in');

/** The answers of the apps' check-in. */
export const CHECK_IN_ANSWERS = ['none', 'above_neck', 'systemic', 'cardiac'] as const;

type Kept = CheckInFile | null | 'unreadable';

/**
 * What stays once an answer ends today: the last day it held, today at the latest, and
 * nothing of what it was. As the app keeps its sick days after "I feel fine" and a
 * clearance; a deletion takes them too.
 */
function lastHeld(current: Kept, nowIso: string): CheckInFile | null {
  const { easedUntil } = keptCheckIn(current, nowIso);
  const today = toDateKey(nowIso);
  return easedUntil ? { lastHeld: easedUntil < today ? easedUntil : today } : null;
}

/** Keep `symptom` as of `nowIso`. `note`: it comes from a note, so it never replaces a file that cannot be read by a milder answer. */
async function keep(
  store: LocalStore,
  symptom: IllnessKind,
  nowIso: string,
  note: boolean,
): Promise<KeptCheckIn> {
  const today = toDateKey(nowIso);
  const next = (current: Kept): Kept => {
    // The runner answers the check-in itself, or reports the worst: the broken file goes.
    if (current === 'unreadable' && note && symptom !== 'cardiac') return current;
    const before =
      current === null || current === 'unreadable' || 'lastHeld' in current ? null : current;
    return recordCheckIn(before, symptom, today) ?? lastHeld(current, nowIso);
  };
  // Before "I feel fine" deletes a head cold: the saved plan keeps its day.
  if (symptom === 'none') await settleLongRuns(store, nowIso);
  let kept: KeptCheckIn;
  try {
    kept = keptCheckIn(await store.updateCheckIn(next), nowIso);
  } catch (err) {
    // The kind of error only, and not what was being saved.
    log.warn('A check-in could not be saved', { error: (err as NodeJS.ErrnoException).code });
    kept = { ...keptCheckIn(next(await store.loadCheckIn()), nowIso), unsaved: true };
  }
  if (symptom !== 'none') await settleLongRuns(store, nowIso, kept);
  return kept;
}

/**
 * Keep the illness `note` tells of, if any, and return what holds now: the note's or
 * an earlier one. A note without an illness changes nothing: it is no "I feel fine".
 */
export async function rememberNote(
  store: LocalStore,
  note: string | undefined,
  nowIso: string,
): Promise<KeptCheckIn> {
  const symptom = classifyIllness(note);
  return symptom === 'none' ? loadKeptCheckIn(store, nowIso) : keep(store, symptom, nowIso, true);
}

/** The check-in answered directly, as in the apps; `none` is "I feel fine". */
export async function answerCheckIn(
  store: LocalStore,
  symptom: IllnessKind,
  nowIso: string,
): Promise<KeptCheckIn> {
  return keep(store, symptom, nowIso, false);
}

/** What a removal did: a stop needs clearance, and a file that cannot be read needs a new answer. */
export type CheckInRemoval = 'removed' | 'nothing' | 'needs_clearance' | 'unreadable';

async function remove(
  store: LocalStore,
  nowIso: string,
  verdict: (stop: boolean) => CheckInRemoval,
  left: (current: Kept) => CheckInFile | null,
): Promise<CheckInRemoval> {
  // First, so that no longer long run (#1219) comes back with the answer gone: the plan keeps the day it waits for.
  await settleLongRuns(store, nowIso);
  let result: CheckInRemoval = 'nothing';
  await store.updateCheckIn((current) => {
    if (current === null) return null;
    result =
      current === 'unreadable'
        ? 'unreadable'
        : verdict('symptom' in current && current.symptom === 'cardiac');
    return result === 'removed' ? left(current) : current;
  });
  return result;
}

/**
 * Delete all that is kept, also the last day of an earlier answer, as in the app: only a
 * saved plan with the longer long runs still has the day they wait for. Refused for a
 * stop: deleting it would lift the stop without a clinician.
 */
export function deleteCheckIn(store: LocalStore, nowIso: string): Promise<CheckInRemoval> {
  return remove(
    store,
    nowIso,
    (stop) => (stop ? 'needs_clearance' : 'removed'),
    () => null,
  );
}

/** The runner confirmed with {@link CLEARED_CONFIRM}: ends a stop, and nothing else. */
export function confirmCleared(store: LocalStore, nowIso: string): Promise<CheckInRemoval> {
  return remove(
    store,
    nowIso,
    (stop) => (stop ? 'removed' : 'nothing'),
    (current) => lastHeld(current, nowIso),
  );
}

/** Delete an answer that no longer matters: it is over, and so is the wait of the longer long runs after it. */
export async function forgetOldCheckIn(store: LocalStore, nowIso: string): Promise<void> {
  const today = toDateKey(nowIso);
  await store.updateCheckIn((current) => {
    if (current === null || current === 'unreadable') return current;
    const kept = keptCheckIn(current, nowIso);
    const waited = addDays(kept.easedUntil ?? today, EXTRA_LONG_RUN_WAIT_DAYS);
    return !kept.hold && today > waited ? null : current;
  });
}
