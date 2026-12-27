/**
 * The illness a runner told in a note, kept by the CLI and the API (#1279): the
 * twin of the apps' kept answer (`KeptCheckIn.kt`). Only the kind and the days
 * are stored (`check-in.json`, readable by the owner only), never the note. The
 * rules are the ones of `coach/check-in-hold.ts`.
 *
 * What a kept answer does to a plan or a suggestion names no symptom, so nothing
 * that leaves this module says what was reported: not a response, a calendar,
 * a tool output, a log line or a prompt. This file only reads; `check-in.ts` writes.
 */
import type { PlanProgress, StoredCheckIn, TrainingPlan } from '@stride/schemas';
import type { CoachDeps } from './coach/coach';
import {
  type CheckInHold,
  checkInHold,
  PAUSED_FOR_NOW,
  planInHold,
} from './coach/check-in-hold';
import { type HeldDays, illnessHeld } from './coach/disruptions';
import { detectRedFlags, shouldHalt } from './coach/safety';
import { loadLivePlanProgress } from './plan-progress-view';
import { toDateKey } from './science/dates';
import type { LocalStore } from './store/index';

/** What the kept answer means today. */
export interface KeptCheckIn {
  /** The hold to keep to today; an answer that cannot be read is a stop. Null: nothing holds. */
  hold: CheckInHold | null;
  /** No training at all. */
  stopped: boolean;
  /** A file is there that cannot be read. It may have been a stop, so training is paused. */
  unreadable: boolean;
  /** The days, from today on, that no new or rebuilt plan may add running to. */
  held: HeldDays[];
  /** The last day the answer held or holds, also when it is over; a longer long run (#1219) waits after it. */
  easedUntil?: string;
  /** The answer of this request could not be saved: it only counts now. */
  unsaved?: true;
}

/** How a stop ends, in the words of the apps. */
export const HOLD_ENDS_CLEARED =
  'This does not end by itself. It ends when you confirm that a clinician has cleared you to train.';
/** A kept answer that cannot be read (`CheckInHold.kt#CHECK_IN_UNREADABLE`). */
export const CHECK_IN_UNREADABLE =
  'Stride could not read your last health check-in, so training is paused. Check in again before you train.';
/** Said when the answer could not be written to disk. */
export const CHECK_IN_UNSAVED =
  'Stride could not save this check-in, so it forgets it after this answer. Say it again next time.';

/** What `stored` means on the day of `nowIso`. */
export function keptCheckIn(
  stored: StoredCheckIn | null | 'unreadable',
  nowIso: string,
): KeptCheckIn {
  const today = toDateKey(nowIso);
  if (stored === null) return { hold: null, stopped: false, unreadable: false, held: [] };
  if (stored === 'unreadable') {
    const stop = { symptom: 'cardiac', answeredOn: today, since: today } as const;
    return { ...keptCheckIn(stop, today), unreadable: true };
  }
  const hold = checkInHold(stored, today);
  if (hold?.phase === 'stopped') {
    return {
      hold,
      stopped: true,
      unreadable: false,
      held: [{ from: today, to: today, stop: true }],
      easedUntil: today,
    };
  }
  const days =
    hold &&
    illnessHeld({
      asOf: today,
      kind: hold.symptom,
      sickSince: hold.since,
      symptomFreeSince: hold.answeredOn,
    });
  return {
    hold,
    stopped: false,
    unreadable: false,
    held: days ? [days] : [],
    easedUntil: checkInHold(stored, stored.answeredOn)?.until ?? stored.answeredOn,
  };
}

/** The kept answer as of `nowIso`. Never throws. */
export async function loadKeptCheckIn(store: LocalStore, nowIso: string): Promise<KeptCheckIn> {
  return keptCheckIn(await store.loadCheckIn(), nowIso);
}

/** Why training is paused and how that ends; null when it is not. */
export function pausedReasons(kept: KeptCheckIn | null | undefined): string[] | null {
  if (!kept?.stopped) return null;
  return kept.unreadable ? [CHECK_IN_UNREADABLE] : [PAUSED_FOR_NOW, HOLD_ENDS_CLEARED];
}

/**
 * The safety flags a response adds for the kept answer. A stop says how it ends, also
 * right after the note that caused it: that request already carries the stop message.
 */
export function keptFlags(kept: KeptCheckIn, note?: string): string[] {
  const now = shouldHalt(detectRedFlags({ text: note }));
  const paused = pausedReasons(kept)?.join(' ');
  return [
    ...(paused ? [now && !kept.unreadable ? HOLD_ENDS_CLEARED : paused] : []),
    ...(kept.unsaved ? [CHECK_IN_UNSAVED] : []),
  ];
}

/** `deps` without Claude while an answer holds: Stride's own neutral words stay, and nothing about it is sent. */
export function depsInHold(deps: CoachDeps, kept: KeptCheckIn | null | undefined): CoachDeps {
  return kept?.hold ? { ...deps, llm: null } : deps;
}

/**
 * `plan` as the kept answer leaves it today, for everything that shows, exports or
 * sends it. The saved plan itself does not change. A day already run stays.
 */
export function planAsHeld(
  plan: TrainingPlan,
  kept: KeptCheckIn | null | undefined,
  nowIso: string,
  progress: PlanProgress | null = null,
): TrainingPlan {
  if (!kept?.hold) return plan;
  const ran =
    progress?.planId === plan.id
      ? progress.entries.filter((e) => e.status === 'completed' || e.status === 'partial')
      : [];
  return planInHold(
    plan,
    kept.hold,
    toDateKey(nowIso),
    ran.map((e) => e.key),
  );
}

/** True when the kept answer holds `date` (from today on): no race on it has targets or a workout. */
export function isHeldOn(kept: KeptCheckIn, date: string, nowIso: string): boolean {
  if (!kept.hold || date < toDateKey(nowIso)) return false;
  return kept.hold.until === null || date <= kept.hold.until;
}

/** The saved plan as the kept answer leaves it, and the answer; null without a plan. */
export async function loadPlanAsHeld(
  store: LocalStore,
  nowIso: string,
): Promise<{ plan: TrainingPlan; kept: KeptCheckIn } | null> {
  const [plan, kept] = await Promise.all([store.loadPlan(), loadKeptCheckIn(store, nowIso)]);
  if (!plan) return null;
  if (!kept.hold) return { plan, kept };
  const progress = await loadLivePlanProgress(store, plan, nowIso);
  return { plan: planAsHeld(plan, kept, nowIso, progress), kept };
}
