/**
 * Race week and race day: the taper sessions of the last seven days from the
 * saved plan, and a dated checklist (Android revamp, lane `fuel`).
 *
 * The checklist is generic housekeeping, not a prescription: items are ids the
 * UI words, and the runner can reword, hide, move or add items. Nothing here
 * builds or changes a session.
 */
import type { TrainingPlan, WorkoutSuggestion, WorkoutType } from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from '../science/dates';
import { type DoneRuns, planAsShown } from './plan-shown';
import { planDayDate } from './replan';

/** Race week starts this many days before the race. */
export const RACE_WEEK_DAYS = 7;

export type RaceChecklistCategory = 'logistics' | 'kit' | 'fuel' | 'plan' | 'body';

export interface RaceChecklistTemplateItem {
  id: string;
  /** 7 (a week before) to 0 (race morning). */
  daysBefore: number;
  category: RaceChecklistCategory;
}

/** The default checklist, in order. Ids are stored with the runner's ticks: never rename one. */
export const RACE_CHECKLIST: readonly RaceChecklistTemplateItem[] = [
  { id: 'race_details', daysBefore: 7, category: 'logistics' },
  { id: 'travel', daysBefore: 7, category: 'logistics' },
  { id: 'pace_plan', daysBefore: 6, category: 'plan' },
  { id: 'kit_check', daysBefore: 5, category: 'kit' },
  { id: 'fuel_stock', daysBefore: 4, category: 'fuel' },
  { id: 'forecast', daysBefore: 3, category: 'logistics' },
  { id: 'familiar_food', daysBefore: 2, category: 'fuel' },
  { id: 'sleep', daysBefore: 2, category: 'body' },
  { id: 'bib', daysBefore: 1, category: 'logistics' },
  { id: 'lay_out_kit', daysBefore: 1, category: 'kit' },
  { id: 'charge_watch', daysBefore: 1, category: 'kit' },
  { id: 'alarm', daysBefore: 1, category: 'logistics' },
  { id: 'breakfast', daysBefore: 0, category: 'fuel' },
  { id: 'pack_fuel', daysBefore: 0, category: 'fuel' },
  { id: 'drink_to_thirst', daysBefore: 0, category: 'body' },
  { id: 'feel_well', daysBefore: 0, category: 'body' },
  { id: 'start_easy', daysBefore: 0, category: 'plan' },
];

/** What the runner changed about one item, or an item of their own (then `text` is set). */
export interface RaceChecklistEdit {
  itemId: string;
  /** Replaces the default wording. */
  text?: string;
  /** Moves the item; clamped to 0-7. */
  daysBefore?: number;
  hidden: boolean;
  /** When it was ticked (ISO); absent = open. */
  doneAt?: string;
}

export interface RaceChecklistItem {
  id: string;
  date: string;
  daysBefore: number;
  category: RaceChecklistCategory | 'own';
  /** The runner's wording; absent = the default wording of `id`. */
  text?: string;
  done: boolean;
  /** Open, and its day has passed. */
  overdue: boolean;
}

export type RaceWeekPhase = 'before' | 'race_week' | 'race_day' | 'after';

export interface RaceWeekViewSession {
  type: WorkoutType;
  title: string;
  targetDistanceM?: number;
  targetDurationSec?: number;
}

export interface RaceWeekViewDay {
  date: string;
  daysBefore: number;
  isToday: boolean;
  sessions: RaceWeekViewSession[];
  items: RaceChecklistItem[];
}

export interface RaceWeekView {
  raceDate: string;
  phase: RaceWeekPhase;
  /** Negative after the race. */
  daysToRace: number;
  /** T-7 to race morning, always 8 days. */
  days: RaceWeekViewDay[];
  doneCount: number;
  itemCount: number;
  /** Planned running in the seven days before the race, km to 1 decimal (the race excluded). */
  plannedKm: number;
}

function checklist(
  raceDate: string,
  today: string,
  edits: RaceChecklistEdit[],
): RaceChecklistItem[] {
  // One edit per item: the last one wins, as an upsert does.
  const byId = new Map(edits.map((e) => [e.itemId, e]));
  const item = (
    id: string,
    category: RaceChecklistItem['category'],
    defaultDays: number,
    e: RaceChecklistEdit | undefined,
  ): RaceChecklistItem => {
    const daysBefore = Math.min(RACE_WEEK_DAYS, Math.max(0, e?.daysBefore ?? defaultDays));
    const date = addDays(raceDate, -daysBefore);
    const done = e?.doneAt !== undefined;
    const text = e?.text?.trim();
    return {
      id,
      date,
      daysBefore,
      category,
      ...(text ? { text } : {}),
      done,
      overdue: !done && date < today,
    };
  };
  const defaults = RACE_CHECKLIST.filter((t) => !byId.get(t.id)?.hidden).map((t) =>
    item(t.id, t.category, t.daysBefore, byId.get(t.id)),
  );
  const known = new Set(RACE_CHECKLIST.map((t) => t.id));
  const own = [...byId.values()]
    .filter((e) => !known.has(e.itemId) && !e.hidden && (e.text ?? '').trim() !== '')
    .map((e) => item(e.itemId, 'own', 0, e));
  return [...defaults, ...own];
}

function sessionOf(s: WorkoutSuggestion): RaceWeekViewSession {
  return {
    type: s.type,
    title: s.title,
    ...(s.targetDistanceM === undefined ? {} : { targetDistanceM: s.targetDistanceM }),
    ...(s.targetDurationSec === undefined ? {} : { targetDurationSec: s.targetDurationSec }),
  };
}

/** The race week for a race on `raceDate`; `plan` supplies the taper sessions as they stand. */
export function raceWeekView(p: {
  raceDate: string;
  asOf: string;
  plan?: TrainingPlan;
  /** What was done: a run that is done keeps its name. */
  progress?: DoneRuns | null;
  edits: RaceChecklistEdit[];
}): RaceWeekView {
  const raceDate = toDateKey(p.raceDate);
  const today = toDateKey(p.asOf);
  const daysToRace = daysBetween(today, raceDate);
  const items = checklist(raceDate, today, p.edits);
  const sessions = new Map<string, WorkoutSuggestion[]>();
  const plan = p.plan && planAsShown(p.plan, p.progress);
  for (const week of plan?.weeks ?? []) {
    for (const day of week.days) {
      const date = planDayDate(plan as TrainingPlan, week, day);
      sessions.set(date, [...(sessions.get(date) ?? []), ...day.sessions]);
    }
  }
  let plannedM = 0;
  const days: RaceWeekViewDay[] = [];
  for (let daysBefore = RACE_WEEK_DAYS; daysBefore >= 0; daysBefore--) {
    const date = addDays(raceDate, -daysBefore);
    const planned = sessions.get(date) ?? [];
    if (daysBefore > 0) {
      for (const s of planned) if (s.type !== 'race') plannedM += s.targetDistanceM ?? 0;
    }
    days.push({
      date,
      daysBefore,
      isToday: date === today,
      sessions: planned.map(sessionOf),
      items: items.filter((i) => i.daysBefore === daysBefore),
    });
  }
  return {
    raceDate,
    phase:
      daysToRace > RACE_WEEK_DAYS
        ? 'before'
        : daysToRace > 0
          ? 'race_week'
          : daysToRace === 0
            ? 'race_day'
            : 'after',
    daysToRace,
    days,
    doneCount: items.filter((i) => i.done).length,
    itemCount: items.length,
    plannedKm: Number((plannedM / 1000).toFixed(1)),
  };
}
