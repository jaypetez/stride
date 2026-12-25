/**
 * The gentle block after a goal race (Android revamp, lane `fuel`).
 *
 * **Convention, weakly evidenced.** The easy-day count is Daniels' rule
 * ({@link easyDaysAfterRace}, one per 3 km raced) and the return loads follow
 * his return-to-running fractions (DRF4 Table 9.2: a third, a half, three
 * quarters). Blood markers of muscle damage and inflammation stay raised for
 * several days to over a week after a marathon (Bernat-Adell 2021); no trial
 * found tests a return schedule. Every other constant is an engineering
 * default. See docs/evidence/fuelling.md.
 *
 * Rules, checked by {@link validateRecoveryBlock}: only rest and easy running,
 * and a check-in with pain or illness, or low readiness on a running day,
 * turns the day into rest and makes the block a day longer. Nothing ever shortens it or adds load.
 */
import type { TrainingPlan, WorkoutType } from '@stride/schemas';
import { easyDaysAfterRace } from '../science/daniels-adjust';
import { addDays, daysBetween, toDateKey } from '../science/dates';
import { QUALITY_TYPES } from './planner';
import { planDayDate } from './replan';
import type { IllnessKind } from './safety';

/** Two to four weeks, by distance. */
export const RECOVERY_MIN_DAYS = 14;
export const RECOVERY_MAX_DAYS = 28;
/** Engineering default: the block is this many times the easy days, in whole weeks. */
export const RECOVERY_BLOCK_FACTOR = 2;
/** Engineering default: full rest first, one day per this many easy days (marathon 4, half 2). */
export const RECOVERY_EASY_DAYS_PER_REST_DAY = 4;
/** Engineering default: weekly running minutes assumed when the usual week is unknown. */
export const RECOVERY_DEFAULT_WEEKLY_MIN = 150;
/** Engineering default: a run shorter than this is a rest day instead. */
export const RECOVERY_MIN_RUN_MIN = 10;
/** Engineering default: pain on this many days of the block means "see a professional". */
export const RECOVERY_PAIN_DAYS_FOR_HELP = 3;

export type RecoveryStage = 'rest' | 'easy' | 'half' | 'most';

interface StageRule {
  /** Weekly running as a fraction of the usual week (DRF4 Table 9.2). */
  loadFraction: number;
  /** Engineering default: the longest run. */
  maxRunMin: number;
  /** Run on this pattern of days; true = run. */
  pattern: readonly boolean[];
  /** The most runs any 7 days of the pattern hold. */
  runsPerWeek: number;
}

export const RECOVERY_STAGES: Readonly<Record<RecoveryStage, StageRule>> = {
  rest: { loadFraction: 0, maxRunMin: 0, pattern: [false], runsPerWeek: 0 },
  easy: { loadFraction: 1 / 3, maxRunMin: 30, pattern: [true, false], runsPerWeek: 4 },
  half: { loadFraction: 0.5, maxRunMin: 45, pattern: [true, false], runsPerWeek: 4 },
  most: { loadFraction: 0.75, maxRunMin: 60, pattern: [true, true, false], runsPerWeek: 5 },
};

/** A day's check-in during the block. */
export interface RecoverySignal {
  date: string;
  lowReadiness?: boolean;
  pain?: boolean;
  /** `classifyIllness`; `cardiac` halts the block until a professional has cleared the runner. */
  illness?: IllnessKind;
}

export interface RecoveryBlockDay {
  date: string;
  /** Only `rest` or `easy`. */
  type: Extract<WorkoutType, 'rest' | 'easy'>;
  /** At most this long; 0 on a rest day. */
  maxMinutes: number;
  stage: RecoveryStage;
  /** A check-in turned this day into rest and made the block a day longer. */
  held: boolean;
}

export type RecoveryStatus = 'upcoming' | 'active' | 'halted' | 'done';

export interface RecoveryBlock {
  raceDate: string;
  status: RecoveryStatus;
  /** The day after the race. */
  startDate: string;
  endDate: string;
  /** Length by distance, before any extension. */
  baseDays: number;
  extendedByDays: number;
  /** Daniels' easy days after the race: the first part of the block. */
  easyDays: number;
  days: RecoveryBlockDay[];
  /** Pain keeps coming back, or a STOP symptom was reported: point to a professional. */
  seeProfessional: boolean;
  /** The block is over: offer to pick a next goal. */
  offerNextGoal: boolean;
  evidence: 'convention';
}

export interface RecoveryParams {
  raceDate: string;
  raceDistanceM: number;
  asOf: string;
  /** Running minutes in a usual week before the taper. */
  usualWeeklyMin?: number;
  signals: RecoverySignal[];
}

/**
 * Block length in days, whole weeks: 14 up to a half marathon, 21 for 30 km, 28
 * for a marathon. Past 28 days only when Daniels' easy days alone are longer (ultras).
 */
export function recoveryBlockDays(raceDistanceM: number): number {
  const easyDays = easyDaysAfterRace(raceDistanceM);
  const wholeWeeks = (days: number) => Math.ceil(days / 7) * 7;
  const byDistance = Math.min(
    RECOVERY_MAX_DAYS,
    Math.max(RECOVERY_MIN_DAYS, wholeWeeks(RECOVERY_BLOCK_FACTOR * easyDays)),
  );
  return Math.max(byDistance, wholeWeeks(easyDays));
}

/** Engineering default: the usual week ends this many days before the race, clear of a three-week taper. */
export const RECOVERY_USUAL_WEEK_END_DAYS = 22;
/** Engineering default: and is the average of this many weeks. */
export const RECOVERY_USUAL_WEEKS = 4;

/** Average weekly running minutes over the four weeks before the taper; undefined without a run in them. */
export function usualWeeklyMinutes(p: {
  runs: { date: string; minutes: number }[];
  raceDate: string;
}): number | undefined {
  const end = addDays(p.raceDate, -RECOVERY_USUAL_WEEK_END_DAYS);
  const start = addDays(end, -(7 * RECOVERY_USUAL_WEEKS - 1));
  const inWindow = p.runs.filter((r) => toDateKey(r.date) >= start && toDateKey(r.date) <= end);
  if (inWindow.length === 0) return undefined;
  return inWindow.reduce((a, r) => a + r.minutes, 0) / RECOVERY_USUAL_WEEKS;
}

function stageDays(baseDays: number, easyDays: number): RecoveryStage[] {
  const easy = Math.min(easyDays, baseDays);
  const rest = Math.max(1, Math.ceil(easy / RECOVERY_EASY_DAYS_PER_REST_DAY));
  const half = Math.ceil((baseDays - Math.max(easy, rest)) / 2);
  return Array.from({ length: baseDays }, (_, i): RecoveryStage => {
    if (i < rest) return 'rest';
    if (i < easy) return 'easy';
    return i < Math.max(easy, rest) + half ? 'half' : 'most';
  });
}

function runMinutes(stage: RecoveryStage, usualWeeklyMin: number): number {
  const rule = RECOVERY_STAGES[stage];
  if (rule.runsPerWeek === 0) return 0;
  const share = Math.floor((rule.loadFraction * usualWeeklyMin) / rule.runsPerWeek / 5 + 1e-9) * 5;
  const minutes = Math.min(rule.maxRunMin, share);
  return minutes < RECOVERY_MIN_RUN_MIN ? 0 : minutes;
}

const isUnwell = (s: RecoverySignal): boolean =>
  s.pain === true || (s.illness !== undefined && s.illness !== 'none');

/**
 * The recovery block after a race on `raceDate`, as of `asOf`. Check-ins up to
 * `asOf` count; the days after it assume all is well.
 *
 * @throws RangeError for a negative or non-finite distance or weekly minutes.
 */
export function recoveryBlock(p: RecoveryParams): RecoveryBlock {
  const raceDate = toDateKey(p.raceDate);
  const today = toDateKey(p.asOf);
  const usual = p.usualWeeklyMin ?? RECOVERY_DEFAULT_WEEKLY_MIN;
  if (!Number.isFinite(usual) || usual < 0) {
    throw new RangeError('Weekly minutes must be a non-negative number.');
  }
  const easyDays = easyDaysAfterRace(p.raceDistanceM);
  const baseDays = recoveryBlockDays(p.raceDistanceM);
  const startDate = addDays(raceDate, 1);
  const signals = p.signals
    .map((s) => ({ ...s, date: toDateKey(s.date) }))
    .filter((s) => s.date >= startDate && s.date <= today);
  const unwell = new Set(signals.filter(isUnwell).map((s) => s.date));
  const low = new Set(signals.filter((s) => s.lowReadiness === true).map((s) => s.date));

  const days: RecoveryBlockDay[] = [];
  const stages = stageDays(baseDays, easyDays);
  let date = startDate;
  let inStage = 0;
  for (let i = 0; i < stages.length; date = addDays(date, 1)) {
    const stage = stages[i] as RecoveryStage;
    const next = i > 0 && stages[i - 1] === stage ? inStage + 1 : 0;
    const pattern = RECOVERY_STAGES[stage].pattern;
    const minutes = pattern[next % pattern.length] ? runMinutes(stage, usual) : 0;
    // Low readiness is expected after a race: it only holds a day that had a run.
    if (unwell.has(date) || (low.has(date) && minutes > 0)) {
      days.push({ date, type: 'rest', maxMinutes: 0, stage, held: true });
      continue;
    }
    inStage = next;
    days.push({
      date,
      type: minutes > 0 ? 'easy' : 'rest',
      maxMinutes: minutes,
      stage,
      held: false,
    });
    i++;
  }
  const endDate = (days[days.length - 1] as RecoveryBlockDay).date;
  const inBlock = signals.filter((s) => s.date <= endDate);
  const stop = inBlock.filter((s) => s.illness === 'cardiac').map((s) => s.date);
  const halted = stop.length > 0;
  if (halted) {
    const from = [...stop].sort()[0] as string;
    for (const d of days) {
      if (d.date >= from) {
        d.type = 'rest';
        d.maxMinutes = 0;
      }
    }
  }
  const painDays = new Set(inBlock.filter((s) => s.pain === true).map((s) => s.date)).size;
  const status: RecoveryStatus = halted
    ? 'halted'
    : today < startDate
      ? 'upcoming'
      : today > endDate
        ? 'done'
        : 'active';
  return {
    raceDate,
    status,
    startDate,
    endDate,
    baseDays,
    extendedByDays: days.length - baseDays,
    easyDays,
    days,
    seeProfessional: halted || painDays >= RECOVERY_PAIN_DAYS_FOR_HELP,
    offerNextGoal: status === 'done' && !unwell.has(today) && !low.has(today),
    evidence: 'convention',
  };
}

export type RecoveryRule = 'dates' | 'length' | 'quality' | 'run_length' | 'weekly_volume' | 'held';

export interface RecoveryViolation {
  rule: RecoveryRule;
  date: string;
}

/** The recovery guardrail: every rule a block must keep. An empty list is a pass. */
export function validateRecoveryBlock(
  block: RecoveryBlock,
  usualWeeklyMin: number = RECOVERY_DEFAULT_WEEKLY_MIN,
): RecoveryViolation[] {
  const out: RecoveryViolation[] = [];
  const add = (rule: RecoveryRule, date: string) => out.push({ rule, date });
  if (block.startDate !== addDays(block.raceDate, 1)) add('dates', block.startDate);
  if (block.days.length < RECOVERY_MIN_DAYS || block.days.length < block.easyDays) {
    add('length', block.endDate);
  }
  block.days.forEach((d, i) => {
    if (d.date !== addDays(block.startDate, i)) add('dates', d.date);
    const type: WorkoutType = d.type;
    if (type !== 'rest' && type !== 'easy') add('quality', d.date);
    if (d.maxMinutes > RECOVERY_STAGES[d.stage].maxRunMin) add('run_length', d.date);
    if (d.held && d.maxMinutes > 0) add('held', d.date);
    const week = block.days.slice(Math.max(0, i - 6), i + 1);
    const minutes = week.reduce((a, x) => a + x.maxMinutes, 0);
    if (minutes > RECOVERY_STAGES.most.loadFraction * usualWeeklyMin + 1e-9) {
      add('weekly_volume', d.date);
    }
  });
  return out;
}

/** Hard, long or race sessions of a plan that fall inside the block: a next goal must not start with them. */
export function recoveryConflicts(
  block: RecoveryBlock,
  plan: TrainingPlan,
): { date: string; type: WorkoutType }[] {
  return plan.weeks
    .flatMap((w) =>
      w.days.flatMap((d) => {
        const date = planDayDate(plan, w, d);
        return d.sessions.map((s) => ({ date, type: s.type }));
      }),
    )
    .filter(
      (s) =>
        daysBetween(block.startDate, s.date) >= 0 &&
        daysBetween(s.date, block.endDate) >= 0 &&
        (QUALITY_TYPES.has(s.type) || s.type === 'long' || s.type === 'race'),
    );
}
