/**
 * What a plan keeps through every re-plan: tune-up races and holds (time off
 * and the easy days after a pain check-in).
 *
 * Both are stored on the plan (`tuneUps`, `holds`) and written into its days.
 * The builder knows nothing of them, so {@link keepOnReplan} writes them into
 * the rebuilt days again. Everything here only eases, shortens or removes
 * training; the one thing it adds, a tune-up race, replaces the week's
 * quality and is paid for out of the same week's running, so no week holds
 * more distance or load than it did before. Pure and deterministic.
 */
import type {
  PlanDay,
  PlanHold,
  PlanProgress,
  PlanProgressEntry,
  PlanValidation,
  PlanWeek,
  TrainingPlan,
  TuneUpRace,
  WorkoutSuggestion,
} from '@stride/schemas';
import { easyDaysAfterRace, easyDaysBeforeRace } from '../science/daniels-adjust';
import { addDays, toDateKey } from '../science/dates';
import {
  predictRaceTimeSec,
  thresholdSpeedFromVdot,
  vdotFromThresholdSpeed,
} from '../science/vdot';
import {
  type DisruptionOptions,
  hasHardWork,
  isQualitySession,
  planEditKit as kit,
  type PlanDayEdits,
} from './disruptions';
import { formatDistanceWords, plainDate } from './plan-words';
import { makeSession, thresholdFromSession, weekDistanceM } from './planner';

/** Engineering default: a long run in the easy days around a tune-up race keeps this share. */
export const TUNE_UP_LONG_SHARE = 0.5;
/** Engineering default: the other runs of a tune-up week aim this far under the planned week, so rounding cannot tip it over. */
export const TUNE_UP_WEEK_MARGIN = 0.98;

type Ran = Map<string, PlanProgressEntry>;

const isRest = (d: PlanDay) => d.sessions.every((s) => s.type === 'rest');
const weekTss = (w: PlanWeek) =>
  w.days.reduce((t, d) => t + d.sessions.reduce((a, s) => a + (s.targetTss ?? 0), 0), 0);

/** The VDOT the plan trains at around `date`: the nearest earlier paced session, else the next one. */
function planVdotAt(plan: TrainingPlan, date: string): number {
  let before: number | undefined;
  let after: number | undefined;
  for (const [d, { day }] of [...kit.daysByDate(plan)].sort(([a], [b]) => a.localeCompare(b))) {
    for (const s of day.sessions) {
      if (!kit.isRun(s)) continue;
      const v = s.vdot ?? vdotFromThresholdSpeed(thresholdFromSession(s));
      if (d <= date) before = v;
      else after ??= v;
    }
  }
  return Math.min(85, Math.max(20, before ?? after ?? 40));
}

/** The race session of a tune-up: the distance at the pace the plan's VDOT predicts. */
export function tuneUpSession(race: TuneUpRace, vdot: number): WorkoutSuggestion {
  const timeSec = predictRaceTimeSec(vdot, race.distanceM);
  const { label: _label, ...s } = makeSession(
    'race',
    timeSec / 60,
    race.distanceM / Math.max(1, timeSec),
    {
      date: toDateKey(race.date),
      description: `${race.name ? `${race.name}. ` : ''}Warm up well, start controlled and race it. Easy running follows.`,
      rationale:
        'A race before your goal race: it shows your current fitness, and your training paces follow the result.',
    },
  );
  return {
    ...s,
    title: `Tune-up race (${formatDistanceWords(race.distanceM)})`,
    targetDistanceM: Math.round(race.distanceM),
    vdot,
    thresholdSpeedMps: thresholdSpeedFromVdot(vdot),
  };
}

/**
 * The day edits that put `race` into the plan: easy days before it
 * (`easyDaysBeforeRace`) and after it (`easyDaysAfterRace`), no other quality
 * in its week, and that week's other runs shortened so the week with the race
 * is no bigger than it was. Null when the race alone is more than the week.
 */
export function tuneUpEdits(
  plan: TrainingPlan,
  race: TuneUpRace,
  asOf: string,
  ran: Ran,
): PlanDayEdits | null {
  const date = toDateKey(race.date);
  const days = kit.daysByDate(plan);
  const at = days.get(date);
  const edits: PlanDayEdits = new Map();
  if (!at) return edits;
  const before = easyDaysBeforeRace();
  const after = easyDaysAfterRace(race.distanceM);
  const label = `the ${formatDistanceWords(race.distanceM)} race on ${plainDate(date)}`;
  const ease = (d: string, day: PlanDay, reason: string) =>
    edits.set(d, {
      reason,
      sessions: day.sessions.map((s) =>
        s.type === 'long'
          ? kit.easyInstead(s, reason, Number.POSITIVE_INFINITY, TUNE_UP_LONG_SHARE)
          : isQualitySession(s)
            ? kit.easyInstead(s, reason)
            : s,
      ),
    });
  for (const [d, { week, day }] of days) {
    if (d === date || !kit.editable(d, day, asOf, ran)) continue;
    if (d >= addDays(date, -before) && d < date) ease(d, day, `Easy before ${label}.`);
    else if (d > date && d <= addDays(date, after)) ease(d, day, `Easy after ${label}.`);
    else if (week.weekNumber === at.week.weekNumber && day.sessions.some(isQualitySession)) {
      const reason = `${label.charAt(0).toUpperCase()}${label.slice(1)} is this week's hard session.`;
      edits.set(d, {
        reason,
        sessions: day.sessions.map((s) => (isQualitySession(s) ? kit.easyInstead(s, reason) : s)),
      });
    }
  }
  if (!kit.editable(date, at.day, asOf, ran)) return edits;

  const session = tuneUpSession({ ...race, date }, planVdotAt(plan, date));
  edits.set(date, { sessions: [session], reason: `Tune-up race: ${label}.` });
  // A race on a rest day takes the rest to the day before.
  const eve = addDays(date, -1);
  const eveAt = days.get(eve);
  if (
    isRest(at.day) &&
    eveAt &&
    eveAt.week.weekNumber === at.week.weekNumber &&
    kit.editable(eve, eveAt.day, asOf, ran)
  ) {
    const reason = `Rest the day before ${label}.`;
    edits.set(eve, { reason, sessions: eveAt.day.sessions.map((s) => kit.restInstead(s, reason)) });
  }

  // The race counts in its week: the other runs left make room for it.
  const inWeek = at.week.days.map((day) => {
    const d = toDateKey(
      day.date ?? addDays(plan.startDate, (at.week.weekNumber - 1) * 7 + day.day - 1),
    );
    const free = kit.editable(d, day, asOf, ran) && d !== date;
    return { d, free, sessions: edits.get(d)?.sessions ?? day.sessions };
  });
  const total = (ds: typeof inWeek) => ({
    m: weekDistanceM(ds.map((x) => ({ day: 1, sessions: x.sessions }))),
    tss: ds.reduce((t, x) => t + x.sessions.reduce((a, s) => a + (s.targetTss ?? 0), 0), 0),
  });
  const free = inWeek.filter((x) => x.free);
  const freeTotal = total(free);
  const fixed = total(inWeek.filter((x) => !x.free));
  const roomM = weekDistanceM(at.week.days) - fixed.m;
  const roomTss = weekTss(at.week) - fixed.tss;
  if (roomM < 0 || roomTss < 0) return null;
  const f = Math.min(
    1,
    freeTotal.m > 0 ? roomM / freeTotal.m : 1,
    freeTotal.tss > 0 ? roomTss / freeTotal.tss : 1,
  );
  if (f < 1) {
    for (const x of free) {
      const reason = `Shorter, to make room for ${label}.`;
      const sessions = x.sessions.map((s) => kit.scaledSession(s, f * TUNE_UP_WEEK_MARGIN, reason));
      edits.set(x.d, { sessions, reason: edits.get(x.d)?.reason ?? reason });
    }
  }
  return edits;
}

const strictness: Record<PlanHold['kind'], number> = { rest: 2, easy: 1, light: 0 };

/**
 * What applies on `date`: the strictest kind of all holds that cover it, with
 * the smallest share of them all, so an easy hold without a share never hides
 * a shorter one under it. A rest keeps no share: there is no run to shorten.
 */
export function holdOn(holds: readonly PlanHold[] | undefined, date: string): PlanHold | null {
  let best: PlanHold | null = null;
  let share = 1;
  for (const h of holds ?? []) {
    if (date < h.from || date > h.to) continue;
    share = Math.min(share, h.share ?? 1);
    if (
      !best ||
      strictness[h.kind] > strictness[best.kind] ||
      (h.kind === best.kind && (h.share ?? 1) < (best.share ?? 1))
    ) {
      best = h;
    }
  }
  return best && best.kind !== 'rest' && share < (best.share ?? 1) ? { ...best, share } : best;
}

/** Why a held day changed, in plain words. */
function holdReason(h: PlanHold): string {
  const pct = `${Math.round((h.share ?? 1) * 100)}%`;
  if (h.cause === 'pain') {
    if (h.kind === 'rest') return 'Rest because of the pain you reported.';
    return h.share === undefined
      ? 'Easy running only while you come back from pain.'
      : `Easy running only, about ${pct} of the plan, while you come back from pain.`;
  }
  if (h.kind === 'rest') return 'Time off.';
  if (h.kind === 'easy') return `Easy running only, about ${pct} of the plan, after your time off.`;
  return `About ${pct} of the plan after your time off.`;
}

/**
 * The day edits that write `holds` into the plan. `already` are holds the
 * days carry now: a day they cover at least as strictly stays, and a stricter
 * share is taken from what is left, so nothing is cut twice.
 */
export function holdEdits(
  plan: TrainingPlan,
  holds: readonly PlanHold[],
  already: readonly PlanHold[],
  asOf: string,
  ran: Ran,
): PlanDayEdits {
  const edits: PlanDayEdits = new Map();
  for (const [date, { day }] of kit.daysByDate(plan)) {
    const h = holdOn(holds, date);
    if (!h || !kit.editable(date, day, asOf, ran)) continue;
    const old = holdOn(already, date);
    if (old?.kind === 'rest') continue;
    const share = Math.min(1, (h.share ?? 1) / (old?.share ?? 1));
    const reason = holdReason(h);
    edits.set(date, {
      reason,
      sessions: day.sessions.map((s) =>
        h.kind === 'rest'
          ? kit.restInstead(s, reason)
          : h.kind === 'light'
            ? kit.scaledSession(s, share, reason)
            : hasHardWork(s) || s.type === 'long' || share < 1
              ? kit.easyInstead(s, reason, Number.POSITIVE_INFINITY, share)
              : s,
      ),
    });
  }
  return edits;
}

/** A pain check-in saved in the plan still holds `asOf` or a later day: the training VDOT is not raised then. */
export function painHoldAhead(plan: TrainingPlan, asOf: string): boolean {
  return (plan.holds ?? []).some((h) => h.cause === 'pain' && h.to >= toDateKey(asOf));
}

/**
 * Write the plan's tune-up races and holds into a rebuilt plan. `before` is
 * the plan that was re-planned: a day the re-plan left as it was already
 * carries them. Null when the plan has none that still matter.
 */
export function keepOnReplan(
  before: TrainingPlan,
  rebuilt: TrainingPlan,
  progress: PlanProgress | null,
  opts: DisruptionOptions,
): { plan: TrainingPlan; validation: PlanValidation } | null {
  const asOf = toDateKey(opts.asOf);
  const races = (rebuilt.tuneUps ?? []).filter(
    (t) => addDays(toDateKey(t.date), easyDaysAfterRace(t.distanceM)) >= asOf,
  );
  const holds = (rebuilt.holds ?? []).filter((h) => h.to >= asOf);
  if (races.length === 0 && holds.length === 0) return null;
  const ran = kit.ranEntries(rebuilt, progress);
  const old = kit.daysByDate(before);
  const same = (date: string, day: PlanDay) =>
    JSON.stringify(old.get(date)?.day.sessions) === JSON.stringify(day.sessions);
  const write = (plan: TrainingPlan, edits: PlanDayEdits) => {
    const days = kit.daysByDate(plan);
    const fresh: PlanDayEdits = new Map(
      [...edits].filter(([date]) => {
        const day = days.get(date)?.day;
        return day !== undefined && !same(date, day);
      }),
    );
    return kit.applyEdits(plan, fresh, asOf, ran);
  };
  let plan = rebuilt;
  for (const race of races) {
    const edits = tuneUpEdits(plan, race, asOf, ran);
    // The rebuilt week is too small for the race: keep the week, drop the race.
    if (edits) plan = write(plan, edits);
    else plan = { ...plan, tuneUps: (plan.tuneUps ?? []).filter((t) => t.date !== race.date) };
  }
  plan = write(plan, holdEdits(plan, holds, [], asOf, ran));
  return kit.finalize(rebuilt, plan, progress, asOf, kit.guardCtx(opts, asOf));
}
