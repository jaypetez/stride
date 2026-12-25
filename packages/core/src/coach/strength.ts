/**
 * The strength scheduler (RVP strength lane): 0 to 2 short sessions a week
 * placed around the running plan. It only reads the plan and never changes it.
 *
 * Order of the rules: caps (first weeks, peak, taper, race) lower the number of
 * sessions; the days that may hold one are chosen from the plan's own day types;
 * then pain, illness and low readiness drop sessions. A dropped or missed session
 * is never moved to another day, so nothing is ever added.
 *
 * "Hard days hard, easy days easy" is coaching practice, not trial evidence
 * (Schumann 2021 found no interference either way), so every constant below is
 * an engineering default. General information, not medical advice.
 */
import type { GuardrailViolation, PlanWeek, TrainingPlan, WorkoutType } from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from '../science/dates';
import { isHardOrLong } from './planner';
import {
  type StrengthEquipment,
  type StrengthMinutes,
  type StrengthPhase,
  strengthSessionId,
} from './strength-library';

/** Most sessions a week, whatever is asked for: a stored preference of three counts as two. */
export const STRENGTH_MAX_PER_WEEK = 2;
/** The first weeks are easier: fewer sets, no hops, at most {@link STRENGTH_INTRO_MAX_PER_WEEK} sessions. */
export const STRENGTH_INTRO_WEEKS = 3;
export const STRENGTH_INTRO_MAX_PER_WEEK = 2;
/** Most sessions in a week of each phase. */
export const STRENGTH_PHASE_MAX: Record<StrengthPhase, number> = {
  foundation: STRENGTH_MAX_PER_WEEK,
  build: STRENGTH_MAX_PER_WEEK,
  peak: 1,
  light: 1,
};
/** No strength on race day or in the 6 days before it. */
export const STRENGTH_RACE_CLEAR_DAYS = 6;
/** No strength in the 7 days after a race. */
export const STRENGTH_AFTER_RACE_DAYS = 7;
/** Without a taper in the plan, weeks that start this close to a race are light. */
export const STRENGTH_TAPER_DAYS = 14;
/** Without a plan, foundation work lasts this long before heavier sessions. */
export const STRENGTH_FOUNDATION_WEEKS = 6;
/** Reported pain drops the sessions of that day and the 6 after it. */
export const STRENGTH_PAIN_CLEAR_DAYS = 6;

export interface StrengthPreferences {
  /** 0 (off) to {@link STRENGTH_MAX_PER_WEEK}; more is read as that. */
  sessionsPerWeek: number;
  equipment: StrengthEquipment;
  minutes: StrengthMinutes;
  /** Days without strength, 1 = Monday to 7 = Sunday. */
  avoidDays: number[];
  /** The day strength was turned on (YYYY-MM-DD); null = never, which is off. */
  startedOn: string | null;
}

export interface StrengthInput {
  /** The athlete's local day. */
  asOf: string;
  preferences: StrengthPreferences;
  /** The running plan as it stands today; null without one. */
  plan: TrainingPlan | null;
  /** Races known outside the plan, e.g. the profile's goal race. */
  raceDates?: string[];
  /** Days with a strength session done, in the app or recorded by a watch or another app. */
  doneDates?: string[];
  /** Today's readiness is low: today's session goes. */
  lowReadiness?: boolean;
  /** The athlete reports being ill today: the rest of the week goes. */
  ill?: boolean;
  /** The safety layer halted coaching: the rest of the week goes. */
  halted?: boolean;
  /** The last day the athlete reported pain. */
  painOn?: string | null;
}

export type StrengthStatus = 'planned' | 'done' | 'dropped' | 'missed';
export type StrengthDropReason = 'halted' | 'pain' | 'illness' | 'readiness';
/** `after_run`: on a hard day, once the run is done. `easy_day`: any time that day. `free`: no plan covers the day. */
export type StrengthTiming = 'after_run' | 'easy_day' | 'free';
/** Why a week holds fewer or easier sessions than the athlete asked for. */
export type StrengthNote = 'intro' | 'peak' | 'light' | 'race' | 'no_room';

export interface StrengthDay {
  date: string;
  /** 1 = Monday to 7 = Sunday. */
  day: number;
  /** Reads back with `strengthSession`. */
  sessionId: string;
  timing: StrengthTiming;
  status: StrengthStatus;
  /** Set only when `status` is `dropped`. */
  dropReason: StrengthDropReason | null;
  /** The day it was done, which can differ from `date`; null when it was not. */
  doneOn: string | null;
}

export interface StrengthWeek {
  /** Monday. */
  weekStart: string;
  phase: StrengthPhase;
  notes: StrengthNote[];
  /** The scheduled sessions, by date. */
  days: StrengthDay[];
}

export interface StrengthOutlook {
  week: StrengthWeek;
  /** Today's session, whatever its status. */
  today: StrengthDay | null;
  /** The next session still to do, this week or next. */
  next: StrengthDay | null;
}

type DayKind = 'quality' | 'long' | 'race' | 'easy' | 'rest' | 'open';

/** 2024-01-01 was a Monday. */
const A_MONDAY = '2024-01-01';

/** 0 = Monday to 6 = Sunday. */
function weekdayIndex(date: string): number {
  return ((daysBetween(A_MONDAY, date) % 7) + 7) % 7;
}

function mondayOf(date: string): string {
  const key = toDateKey(date);
  return addDays(key, -weekdayIndex(key));
}

function kindOf(types: WorkoutType[]): DayKind {
  if (types.includes('race')) return 'race';
  if (types.includes('long')) return 'long';
  if (types.some(isHardOrLong)) return 'quality';
  return types.some((t) => t !== 'rest') ? 'easy' : 'rest';
}

/** What the scheduler reads from the plan: each date's kind and week, and every race day. */
class PlanDays {
  private readonly kinds = new Map<string, DayKind>();
  private readonly weeks = new Map<string, PlanWeek>();
  private readonly races: string[];

  constructor(plan: TrainingPlan | null, raceDates: string[]) {
    const races = new Set(raceDates.map(toDateKey));
    for (const week of plan?.weeks ?? []) {
      for (const day of week.days) {
        if (!day.date) continue;
        const date = toDateKey(day.date);
        const kind = kindOf(day.sessions.map((s) => s.type));
        this.kinds.set(date, kind);
        this.weeks.set(date, week);
        if (kind === 'race') races.add(date);
      }
    }
    if (plan && plan.kind !== 'build' && plan.goal.date) races.add(toDateKey(plan.goal.date));
    this.races = [...races].sort();
  }

  kind(date: string): DayKind {
    if (this.races.includes(date)) return 'race';
    return this.kinds.get(date) ?? 'open';
  }

  nearRace(date: string): boolean {
    return this.races.some((race) => {
      const before = daysBetween(date, race);
      return before >= -STRENGTH_AFTER_RACE_DAYS && before <= STRENGTH_RACE_CLEAR_DAYS;
    });
  }

  phase(weekStart: string, startedOn: string): StrengthPhase {
    const toRace = this.races.map((race) => daysBetween(weekStart, race));
    if (toRace.some((n) => n >= 0 && n < STRENGTH_TAPER_DAYS)) return 'light';
    for (let i = 0; i < 7; i++) {
      const phase = this.weeks.get(addDays(weekStart, i))?.phase;
      if (!phase) continue;
      if (phase === 'taper' || phase === 'recovery') return 'light';
      return phase === 'base' ? 'foundation' : phase;
    }
    const weeks = daysBetween(mondayOf(startedOn), weekStart) / 7;
    return weeks < STRENGTH_FOUNDATION_WEEKS ? 'foundation' : 'build';
  }

  /** The day may hold strength: not a rest or long day, not near a race, not the day before hard running. */
  private open(date: string, avoid: number[]): boolean {
    const kind = this.kind(date);
    if (kind === 'rest' || kind === 'long' || kind === 'race') return false;
    if (avoid.includes(weekdayIndex(date) + 1) || this.nearRace(date)) return false;
    const next = this.kind(addDays(date, 1));
    return next !== 'quality' && next !== 'long' && next !== 'race';
  }

  allowed(date: string, avoid: number[]): boolean {
    if (!this.open(date, avoid)) return false;
    // Sunday gives way to the Monday after it, so two weeks never put sessions on consecutive days.
    return weekdayIndex(date) !== 6 || !this.open(addDays(date, 1), avoid);
  }

  /** Hard days first (after the run), then easy days, the day after a long run last. */
  score(date: string): number {
    if (this.kind(date) === 'quality') return 3;
    return this.kind(addDays(date, -1)) === 'long' ? 1 : 2;
  }

  timing(date: string): StrengthTiming {
    const kind = this.kind(date);
    if (kind === 'quality') return 'after_run';
    return kind === 'open' ? 'free' : 'easy_day';
  }
}

/** Shortest gap between chosen weekdays, counting round the end of the week. */
function shortestGap(days: number[]): number {
  if (days.length < 2) return 7;
  return Math.min(
    ...days.map((d, i) => (i === 0 ? d + 7 - days[days.length - 1] : d - days[i - 1])),
  );
}

/** Every way to pick `count` of `from` in order. */
function combinations(from: number[], count: number): number[][] {
  if (count === 0) return [[]];
  return from.flatMap((d, i) => combinations(from.slice(i + 1), count - 1).map((c) => [d, ...c]));
}

/**
 * The best days for `target` sessions: never two in a row, the highest score,
 * then the widest spacing, then the earliest days. Fewer when they do not fit.
 */
function pickDays(open: number[], target: number, score: (day: number) => number): number[] {
  for (let count = Math.min(target, open.length); count > 0; count--) {
    let best: number[] | null = null;
    let bestRank = 0;
    for (const days of combinations(open, count)) {
      const gap = shortestGap(days);
      if (gap < 2) continue;
      const rank = days.reduce((sum, d) => sum + score(d), 0) * 10 + gap;
      if (rank > bestRank) {
        best = days;
        bestRank = rank;
      }
    }
    if (best) return best;
  }
  return [];
}

/**
 * Which session was done on which day. A session done on its own day counts for
 * it; one done on another day counts for the earliest open session before it,
 * else for the next one.
 */
function matchDone(dates: string[], doneDates: string[]): Map<string, string> {
  const matched = new Map<string, string>();
  const extra: string[] = [];
  for (const done of [...new Set(doneDates)].sort()) {
    if (dates.includes(done)) matched.set(done, done);
    else extra.push(done);
  }
  for (const done of extra) {
    const open = dates.filter((d) => !matched.has(d));
    const target = open.find((d) => d < done) ?? open[0];
    if (target) matched.set(target, done);
  }
  return matched;
}

function dropReason(date: string, input: StrengthInput): StrengthDropReason | null {
  const asOf = toDateKey(input.asOf);
  const ahead = date >= asOf;
  if (input.halted && ahead) return 'halted';
  if (input.painOn) {
    const since = daysBetween(input.painOn, date);
    if (since >= 0 && since <= STRENGTH_PAIN_CLEAR_DAYS) return 'pain';
  }
  if (input.ill && ahead) return 'illness';
  return input.lowReadiness && date === asOf ? 'readiness' : null;
}

/** Whole and within range, whatever was stored. */
function clampSessions(n: number): number {
  return Math.min(STRENGTH_MAX_PER_WEEK, Math.max(0, Math.trunc(n)));
}

/** The strength week holding `weekOf` (default: today). Pure; the plan is only read. */
export function strengthWeek(input: StrengthInput, weekOf: string = input.asOf): StrengthWeek {
  const { preferences: prefs } = input;
  const weekStart = mondayOf(weekOf);
  const asOf = toDateKey(input.asOf);
  const plan = new PlanDays(input.plan, input.raceDates ?? []);
  const wanted = clampSessions(prefs.sessionsPerWeek);
  const startedOn = prefs.startedOn ? toDateKey(prefs.startedOn) : null;
  const phase = plan.phase(weekStart, startedOn ?? weekStart);
  if (wanted === 0 || !startedOn || startedOn > addDays(weekStart, 6)) {
    return { weekStart, phase, notes: [], days: [] };
  }

  const weeksIn = daysBetween(mondayOf(startedOn), weekStart) / 7;
  const intro = weeksIn < STRENGTH_INTRO_WEEKS;
  const target = Math.min(
    wanted,
    STRENGTH_PHASE_MAX[phase],
    intro ? STRENGTH_INTRO_MAX_PER_WEEK : STRENGTH_MAX_PER_WEEK,
  );
  const all = [0, 1, 2, 3, 4, 5, 6];
  const open = all.filter((i) => plan.allowed(addDays(weekStart, i), prefs.avoidDays));
  const picked = pickDays(open, target, (i) => plan.score(addDays(weekStart, i)));

  const notes: StrengthNote[] = [];
  if (intro) notes.push('intro');
  if (phase === 'peak' || phase === 'light') notes.push(phase);
  if (all.some((i) => plan.nearRace(addDays(weekStart, i)))) notes.push('race');
  else if (picked.length < target) notes.push('no_room');

  // Alternate A and B across the week, and from week to week.
  const weekParity = Math.abs(daysBetween(A_MONDAY, weekStart) / 7) % 2;
  const scheduled = picked
    .map((i, n) => ({ i, date: addDays(weekStart, i), variant: (weekParity + n) % 2 }))
    .filter((d) => d.date >= startedOn);
  const weekEnd = addDays(weekStart, 6);
  const done = matchDone(
    scheduled.map((d) => d.date),
    (input.doneDates ?? []).map(toDateKey).filter((d) => d >= weekStart && d <= weekEnd),
  );
  const days = scheduled.map(({ i, date, variant }): StrengthDay => {
    const doneOn = done.get(date) ?? null;
    const drop = doneOn ? null : dropReason(date, input);
    const open: StrengthStatus = date < asOf ? 'missed' : 'planned';
    return {
      date,
      day: i + 1,
      sessionId: strengthSessionId({
        phase,
        equipment: prefs.equipment,
        minutes: (intro || phase === 'light') && prefs.minutes > 20 ? 20 : prefs.minutes,
        variant: variant === 0 ? 'a' : 'b',
        intro,
      }),
      timing: plan.timing(date),
      status: doneOn ? 'done' : drop ? 'dropped' : open,
      dropReason: drop,
      doneOn,
    };
  });
  return { weekStart, phase, notes, days };
}

/** This week, today's session and the next one still to do. */
export function strengthOutlook(input: StrengthInput): StrengthOutlook {
  const asOf = toDateKey(input.asOf);
  const week = strengthWeek(input);
  const following = strengthWeek(input, addDays(week.weekStart, 7));
  return {
    week,
    today: week.days.find((d) => d.date === asOf) ?? null,
    next: [...week.days, ...following.days].find((d) => d.status === 'planned') ?? null,
  };
}

/**
 * The strength guardrail: checks a week against the running plan without using
 * the scheduler's own choices. An empty list means the week is safe to show.
 */
export function validateStrengthWeek(
  week: StrengthWeek,
  input: StrengthInput,
): GuardrailViolation[] {
  const plan = new PlanDays(input.plan, input.raceDates ?? []);
  const out: GuardrailViolation[] = [];
  const fail = (rule: string, message: string) => out.push({ rule, message, severity: 'error' });
  const active = week.days.filter((d) => d.status !== 'dropped');

  if (week.days.length > clampSessions(input.preferences.sessionsPerWeek)) {
    fail('strength-count', `${week.days.length} strength sessions, more than asked for.`);
  }
  if (week.days.length > STRENGTH_PHASE_MAX[week.phase]) {
    fail('strength-phase', `${week.days.length} strength sessions in a ${week.phase} week.`);
  }
  week.days.forEach((d, i) => {
    const kind = plan.kind(d.date);
    const next = plan.kind(addDays(d.date, 1));
    if (kind === 'rest' || kind === 'long' || kind === 'race') {
      fail('strength-day', `Strength on a ${kind} day (${d.date}).`);
    }
    if (next === 'quality' || next === 'long' || next === 'race') {
      fail('strength-before-hard', `Strength the day before a ${next} day (${d.date}).`);
    }
    if (plan.nearRace(d.date)) fail('strength-race', `Strength too close to a race (${d.date}).`);
    if (i > 0 && daysBetween(week.days[i - 1].date, d.date) < 2) {
      fail('strength-back-to-back', `Strength on consecutive days (${d.date}).`);
    }
  });
  for (const d of active) {
    if (d.status === 'planned' && dropReason(d.date, input) !== null) {
      fail('strength-not-dropped', `Strength kept despite a reason to drop it (${d.date}).`);
    }
  }
  return out;
}
