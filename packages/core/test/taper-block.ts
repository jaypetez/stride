/**
 * Training blocks for the taper tests (PLAN-022): a Daniels season (phases
 * from `allocateDanielsPhases`, day layout from `weekTemplate`) filled with
 * legacy sessions or library sessions, every week a loading week except a
 * recovery week every 4th week before the taper window. Volume holds and
 * steps like `seasonSkeleton` (minutes grow every 3 weeks). The block is
 * then held to Daniels' caps (`repairDanielsCaps` on a Daniels plan), as the
 * Daniels planner's blocks are, so the taper starts from a valid block.
 */
import type { PlanPreferencesInput, PlanWeek, RaceDistance, WorkoutType } from '@stride/schemas';
import {
  allocateDanielsPhases,
  danielsToPlanPhase,
  danielsWorkout,
  makeSession,
  repairDanielsCaps,
  type WeekSlotKind,
  weekTemplate,
} from '../src/coach/index';
import { addDays, thresholdSpeedFromVdot } from '../src/science/index';

export interface BlockOptions {
  weeks: number;
  distance: RaceDistance;
  vdot: number;
  prefs?: PlanPreferencesInput;
  /** Minutes of an E day in week 1 (grows 10% per 3-week step). */
  easyMin?: number;
  /** Long-run minutes in week 1. */
  longMin?: number;
  /** Fill Q slots from the workout library (structured steps) instead of legacy sessions. */
  library?: boolean;
  startDate?: string;
}

const templates = new Map<string, ReturnType<typeof weekTemplate>>();
/** `weekTemplate` is an exhaustive search: memoize it for the property grids. */
function template(
  prefs: PlanPreferencesInput,
  phase: Parameters<typeof weekTemplate>[1],
  distance: RaceDistance,
) {
  const key = JSON.stringify([prefs, phase, distance]);
  let t = templates.get(key);
  if (!t) {
    t = weekTemplate(prefs, phase, distance);
    templates.set(key, t);
  }
  return t;
}

const Q_TYPES: Record<string, WorkoutType> = { Q1: 'threshold', Q2: 'interval', Q3: 'repetition' };
const Q_IDS: Record<string, string> = { Q1: 'T-B3', Q2: 'I-B2', Q3: 'R-B4' };

export function trainingBlock(o: BlockOptions): PlanWeek[] {
  const threshold = thresholdSpeedFromVdot(o.vdot);
  const prefs = o.prefs ?? { runDaysPerWeek: 5 };
  const start = o.startDate ?? '2027-01-04';
  const phases = allocateDanielsPhases(o.weeks).weeks;
  const easy0 = o.easyMin ?? 40;
  const long0 = o.longMin ?? 70;
  const weeks: PlanWeek[] = phases.map((danielsPhase, i) => {
    const w = i + 1;
    const step = 1 + 0.1 * Math.floor(i / 3);
    const recovery = w % 4 === 0 && w <= o.weeks - 3;
    const scale = recovery ? 0.65 : 1;
    const t = template(prefs, danielsPhase, o.distance);
    const other = (slot: WeekSlotKind, date: string) => {
      if (slot === 'rest') return makeSession('rest', 0, threshold, { date });
      if (slot === 'E' || slot === 'E+strides') {
        return makeSession('easy', easy0 * step * scale, threshold, { date });
      }
      if (o.library)
        return { ...danielsWorkout(Q_IDS[slot] as string, { vdot: o.vdot, weeklyKm: 70 }), date };
      return makeSession(Q_TYPES[slot] as WorkoutType, 50 * scale, threshold, { date });
    };
    const days = t.days.map((d) => {
      const date = addDays(start, i * 7 + d.day - 1);
      return { day: d.day, date, sessions: d.slot === 'L' ? [] : [other(d.slot, date)] };
    });
    // The long run stays within 40% of the week (the guardrail allows 45%).
    const otherMin = days.reduce((a, d) => a + (d.sessions[0]?.targetDurationSec ?? 0) / 60, 0);
    const longMin = Math.min(140, long0 * step * scale, (0.4 / 0.6) * otherMin);
    for (const d of days) {
      if (d.sessions.length === 0)
        d.sessions.push(makeSession('long', longMin, threshold, { date: d.date }));
    }
    return {
      weekNumber: w,
      phase: recovery ? 'recovery' : danielsToPlanPhase(danielsPhase),
      danielsPhase,
      focus: 'block',
      days,
    };
  });
  return repairDanielsCaps({
    id: 'block',
    createdAt: '2026-12-09T00:00:00Z',
    methodology: 'daniels',
    goal: { distance: o.distance },
    startDate: start,
    weeks,
  }).plan.weeks;
}
