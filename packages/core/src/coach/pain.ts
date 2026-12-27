/**
 * The pain check-in: where it hurts, how much, and whether it changes how the
 * athlete runs. Deterministic rules ease, defer or stop running, say when to
 * see a professional, and bring running back in stages.
 *
 * It only ever takes training away. It names no injury and gives no treatment:
 * general information, not medical advice. The safety layer screens the note
 * first (`detectRedFlags`): a red flag halts with no plan.
 *
 * Every threshold here is an engineering default, chosen to be cautious; none
 * is a clinical rule.
 */
import type { PlanHold, PlanProgress, TrainingPlan } from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from '../science/dates';
import { type DisruptionChange, planEditKit as kit } from './disruptions';
import { type EditedWeek, editedWeeks, type PlanEditOptions, writeHolds } from './plan-edit';
import { holdOn } from './plan-keep';
import { formatDistanceWords, plainDate } from './plan-words';
import { detectRedFlags } from './safety';

/** Engineering default: severe pain, or pain that changes the stride, stops running for this many days. */
export const PAIN_STOP_DAYS = 7;
/** Engineering default: moderate pain rests this many days, today included. */
export const PAIN_DEFER_DAYS = 2;
/** Engineering default: mild pain keeps this many days easy, today included. */
export const PAIN_EASE_DAYS = 3;
/** Engineering default: the share of each planned run that stays on those easy days. */
export const PAIN_EASE_SHARE = 0.75;
/** Engineering default: the stages back after rest: days and the share of each planned run, easy running only. */
export const PAIN_RETURN_STAGES: ReadonlyArray<{ days: number; share: number }> = [
  { days: 3, share: 0.5 },
  { days: 3, share: 0.75 },
];
/** Engineering default: after a stop, this many more days stay easy before any hard session. */
export const PAIN_STOP_EASY_DAYS = 2;
/** Engineering default: mild pain for this many days is worth showing to a professional. */
export const PAIN_MILD_REFER_DAYS = 14;
/** Engineering default: moderate pain for this many days is worth showing to a professional. */
export const PAIN_MODERATE_REFER_DAYS = 7;

export type PainSeverity = 'none' | 'mild' | 'moderate' | 'severe';
export type PainArea =
  'foot' | 'ankle' | 'shin' | 'calf' | 'knee' | 'thigh' | 'hip' | 'back' | 'other';

export interface PainReport {
  area: PainArea;
  severity: PainSeverity;
  /** It changes how the athlete runs (a limp, a shorter stride): handled as severe. */
  changesStride: boolean;
  /** First day of this pain (YYYY-MM-DD). */
  since?: string;
  note?: string;
}

/** What to do about running: carry on, ease, rest first, stop, or halt (a red flag). */
export type PainLevel = 'clear' | 'ease' | 'defer' | 'stop' | 'halt';
export type PainReferral = 'none' | 'if_it_lasts' | 'now';

export interface PainResult {
  level: PainLevel;
  /** False when today must be a rest day. */
  runToday: boolean;
  referral: PainReferral;
  /** What to tell the athlete, most important first. */
  messages: string[];
  /** The day to check in again; null when there is no need. */
  recheckOn: string | null;
  /** Per-day changes to the plan. */
  changes: DisruptionChange[];
  weeks: EditedWeek[];
  /** The plan to save, one revision on; null when nothing changes or on a halt. */
  plan: TrainingPlan | null;
}

/** The note every pain answer carries. */
export const PAIN_NOTE = 'General information, not medical advice.';

const AREA_WORDS: Record<PainArea, string> = {
  foot: 'foot',
  ankle: 'ankle',
  shin: 'shin',
  calf: 'calf',
  knee: 'knee',
  thigh: 'thigh',
  hip: 'hip',
  back: 'back',
  other: '',
};

/** The level and referral for a report, before any plan is looked at. */
export function painLevel(
  report: PainReport,
  asOf: string,
): { level: PainLevel; referral: PainReferral } {
  if (detectRedFlags({ text: report.note }).some((f) => f.severity === 'stop')) {
    return { level: 'halt', referral: 'now' };
  }
  if (report.severity === 'severe' || report.changesStride) {
    return { level: 'stop', referral: 'now' };
  }
  if (report.severity === 'none') return { level: 'clear', referral: 'none' };
  const days = report.since ? daysBetween(toDateKey(report.since), toDateKey(asOf)) : 0;
  if (report.severity === 'moderate') {
    return days >= PAIN_MODERATE_REFER_DAYS
      ? { level: 'stop', referral: 'now' }
      : { level: 'defer', referral: 'if_it_lasts' };
  }
  return days >= PAIN_MILD_REFER_DAYS
    ? { level: 'defer', referral: 'now' }
    : { level: 'ease', referral: 'if_it_lasts' };
}

/** The holds of a level from `asOf` on: rest, then the stages back. */
export function painHolds(level: PainLevel, asOf: string): PlanHold[] {
  if (level === 'clear' || level === 'halt') return [];
  if (level === 'ease') {
    return [
      {
        from: asOf,
        to: addDays(asOf, PAIN_EASE_DAYS - 1),
        kind: 'easy',
        share: PAIN_EASE_SHARE,
        cause: 'pain',
      },
    ];
  }
  const rest = level === 'stop' ? PAIN_STOP_DAYS : PAIN_DEFER_DAYS;
  const holds: PlanHold[] = [
    { from: asOf, to: addDays(asOf, rest - 1), kind: 'rest', cause: 'pain' },
  ];
  let next = addDays(asOf, rest);
  for (const stage of PAIN_RETURN_STAGES) {
    holds.push({
      from: next,
      to: addDays(next, stage.days - 1),
      kind: 'easy',
      share: stage.share,
      cause: 'pain',
    });
    next = addDays(next, stage.days);
  }
  if (level === 'stop') {
    holds.push({
      from: next,
      to: addDays(next, PAIN_STOP_EASY_DAYS - 1),
      kind: 'easy',
      cause: 'pain',
    });
  }
  return holds;
}

/** The rest of a pain check-in that covers `date`, the one that ends last; null when it is no rest day. */
function restOn(holds: readonly PlanHold[] | undefined, date: string): PlanHold | null {
  return (
    (holds ?? [])
      .filter((h) => h.cause === 'pain' && h.kind === 'rest' && date >= h.from && date <= h.to)
      .sort((a, b) => b.to.localeCompare(a.to))[0] ?? null
  );
}

/** Apply a pain check-in to the plan as of `opts.asOf`. Nothing is stored. */
export function painCheckIn(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  report: PainReport,
  opts: PlanEditOptions,
): PainResult {
  const asOf = toDateKey(opts.asOf);
  const { level, referral } = painLevel(report, asOf);
  const area = AREA_WORDS[report.area];
  const pain = area ? `${area} pain` : 'pain';
  const result: PainResult = {
    level,
    runToday: level === 'clear',
    referral,
    messages: [],
    recheckOn: null,
    changes: [],
    weeks: [],
    plan: null,
  };
  if (level === 'halt') {
    const stop = detectRedFlags({ text: report.note }).find((f) => f.severity === 'stop');
    result.messages = [
      stop?.message ?? '',
      'No plan is made until a professional has cleared you to run.',
    ];
    return result;
  }
  if (level === 'clear') {
    const held = (plan.holds ?? []).filter((h) => h.cause === 'pain' && h.to >= asOf);
    const now = holdOn(held, asOf);
    if (now) result.runToday = now.kind !== 'rest';
    const last = held.map((h) => h.to).sort()[held.length - 1] ?? '';
    result.messages = held.length
      ? [
          `Good news. Keep to the stages back until ${plainDate(last)}: coming back slowly is what makes it last.`,
        ]
      : ['No pain: carry on with your plan.'];
    if (held.length) result.recheckOn = addDays(asOf, 1);
    return result;
  }

  const holds = painHolds(level, asOf);
  const ran = kit.ranEntries(plan, progress);
  const w = writeHolds(plan, holds, asOf, ran);
  // The rest of an earlier, worse answer stays in the plan: a milder one never ends it.
  const restEnd = restOn(w.extra.holds, asOf)?.to ?? null;
  const ownEnd = restOn(holds, asOf)?.to ?? null;
  result.runToday = restEnd === null;
  if (level === 'stop') {
    result.messages.push(
      `Stop running for now. With ${pain} like this, see a doctor or physiotherapist before you run again.`,
      `Your plan rests until ${plainDate(restEnd as string)}, then comes back in stages. Start them only when walking does not hurt.`,
    );
  } else if (restEnd !== ownEnd) {
    result.messages.push(
      `Your plan still rests until ${plainDate(restEnd as string)}, then comes back in stages. Start them only when walking does not hurt.`,
    );
  } else if (level === 'defer') {
    result.messages.push(
      `Rest today and tomorrow, then easy running that builds back up over ${PAIN_RETURN_STAGES.reduce((t, s) => t + s.days, 0)} days.`,
    );
  } else {
    result.messages.push(
      `Keep it easy and shorter for ${PAIN_EASE_DAYS} days. Stop if it gets worse while you run.`,
    );
  }
  if (level !== 'stop') {
    result.messages.push(
      referral === 'now'
        ? `You have had this ${pain} for a while: see a doctor or physiotherapist.`
        : 'See a doctor or physiotherapist if it lasts, comes back, or changes how you run.',
    );
  }
  result.recheckOn = addDays(restEnd ?? asOf, 1);

  for (const t of w.races) {
    result.messages.push(
      `The ${formatDistanceWords(t.distanceM)} race on ${plainDate(t.date)} comes out of your plan.`,
    );
  }
  const race = plan.kind !== 'build' && plan.goal.date ? toDateKey(plan.goal.date) : null;
  if (race && race >= asOf && holdOn(holds, race)) {
    result.messages.push(
      `Your race on ${plainDate(race)} falls in this time: ask a professional before you race.`,
    );
  }
  result.messages.push(PAIN_NOTE);
  // #1219: longer long runs still ahead go back to the normal limits first.
  const eased = { ...kit.applyEdits(plan, w.edits, asOf, ran), ...w.extra };
  const less = kit.dropExtraLongRuns(eased, progress, asOf);
  const { plan: next } = kit.finalize(
    plan,
    less.plan,
    progress,
    asOf,
    kit.guardCtx(
      { asOf, runs: opts.runs, experienceLevel: opts.athleteContext?.experienceLevel },
      asOf,
    ),
  );
  result.changes = kit.diffChanges(
    plan,
    next,
    asOf,
    new Map([...less.reasons, ...[...w.edits].map(([d, e]) => [d, e.reason] as const)]),
    'Eased, so the week keeps its training limits.',
  );
  result.weeks = editedWeeks(plan, next);
  // The holds are stored even when these days were already easy: a re-plan keeps them.
  result.plan = kit.stampRevision(
    plan,
    next,
    asOf,
    `${pain} check-in`.replace(/^./, (x) => x.toUpperCase()),
  );
  return result;
}
