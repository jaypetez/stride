/**
 * PLAN-043: the plan view every surface draws ("Lanes and splits" on the web).
 *
 * It only gathers the PLAN-040 view models ({@link seasonStrip},
 * {@link weekIntensityVsCaps}, {@link workoutGlyph}, {@link planA11ySummary})
 * and adds, per day and session, the text a lane shows: `describeSteps`
 * notation, pace ranges from the steps' own pace bands, the session's progress
 * status and the today flag. The few new numbers are layout positions (0..1)
 * for the caps bullet rows, computed here so no component divides anything.
 *
 * Plans saved by the legacy planner (no `steps`, no `danielsPhase`) still get a
 * view: no glyph, no steps text, a single pace from `targetPaceSecPerKm`, and
 * `danielsPhase: null`. Read-only and deterministic for a given `asOf`.
 */
import type {
  DanielsPhase,
  PlanPhase,
  PlanProgress,
  PlanSessionStatus,
  TrainingPlan,
  Units,
  WorkoutSuggestion,
  WorkoutType,
} from '@stride/schemas';
import { addDays, toDateKey } from '../science/dates';
import { sessionDistanceM } from './guardrail-daniels';
import { DANIELS_DOCS_URL, PACES_DOCS_URL } from './paces';
import { planAsShown } from './plan-shown';
import {
  formatPaceRange,
  type LongVsCap,
  planA11ySummary,
  planWeekRange,
  type QualityLetter,
  qualityLetter,
  type SeasonStrip,
  seasonStrip,
  type VisualZone,
  type WeekIntensityVsCaps,
  type WorkoutGlyph,
  weekIntensityVsCaps,
  workoutGlyph,
  ZONE_INDEX,
} from './plan-visuals';
import { describeSteps, flattenSteps } from './steps';

const METERS_PER_MILE = 1609.344;

/** Monday-first short weekday names. */
export const WEEKDAY_SHORT = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'] as const;

/**
 * A date key's weekday. Taken from the date, not `PlanDay.day`: a plan that
 * starts mid-week numbers its days from the start date.
 */
export function weekdayOf(date: string): (typeof WEEKDAY_SHORT)[number] {
  const sundayFirst = new Date(`${toDateKey(date)}T00:00:00Z`).getUTCDay();
  return WEEKDAY_SHORT[(sundayFirst + 6) % 7] as (typeof WEEKDAY_SHORT)[number];
}

/** "Why this pace?" and friends: sections of the methods page (PLAN-042). */
export const PLAN_DOCS_LINKS = {
  paces: PACES_DOCS_URL,
  caps: `${DANIELS_DOCS_URL}#caps`,
  season: `${DANIELS_DOCS_URL}#season`,
  taper: `${DANIELS_DOCS_URL}#taper`,
} as const;

export interface PlanViewPace {
  zone: VisualZone;
  zoneIndex: number;
  /** `m:ss` or `slow–fast` (en dash), per km or per mile. */
  label: string;
}

export interface PlanViewSession {
  /** The progress key (`YYYY-MM-DD.index`); null for rest days. */
  key: string | null;
  index: number;
  type: WorkoutType;
  title: string;
  /** The quality letter (M/T/I/R), or null for easy, long, rest and races. */
  quality: QualityLetter | null;
  /** `chart.zones` index of the quality letter; null without one. */
  qualityZoneIndex: number | null;
  /** Daniels notation, e.g. "2 km E + 5 × 1 km I w/3 min jg"; null without steps. */
  stepsText: string | null;
  /** The session's shape; null without steps (legacy sessions). */
  glyph: WorkoutGlyph | null;
  /** One pace range per Daniels zone the session runs, slow to fast. */
  paces: PlanViewPace[];
  /** Planned running distance (km, 1 dp); null for rest and cross-training. */
  distanceKm: number | null;
  /** Progress status: matched sessions carry theirs; `pending` otherwise; null for rest. */
  status: PlanSessionStatus | 'pending' | null;
  /** The matched activity's id (for "View on Strava"), when there is one. */
  activityId: string | null;
}

export interface PlanViewDay {
  /** The plan day (`PlanDay.day`, 1..7 from the week start). */
  day: number;
  weekday: (typeof WEEKDAY_SHORT)[number];
  date: string;
  isToday: boolean;
  /** No running that day (rest, cross-training or nothing planned). */
  isRest: boolean;
  sessions: PlanViewSession[];
}

export interface PlanViewZoneRow {
  zone: VisualZone;
  zoneIndex: number;
  km: number;
  sharePct: number;
  sessionKm: number | null;
  capKm: number | null;
  status: WeekIntensityVsCaps['zones'][number]['status'];
  /** Bullet-row positions on the week's shared scale, 0..1: the binding session and its cap. */
  sessionPos: number | null;
  capPos: number | null;
}

export interface PlanViewWeek {
  weekNumber: number;
  phase: PlanPhase;
  danielsPhase: DanielsPhase | null;
  focus: string;
  startDate: string;
  endDate: string;
  plannedKm: number;
  completedKm: number;
  qualityLetters: QualityLetter[];
  isToday: boolean;
  isRaceWeek: boolean;
  /** Intensity vs caps; `zones` gain bullet positions. */
  caps: {
    weekKm: number;
    zones: PlanViewZoneRow[];
    long: (LongVsCap & { pos: number; capPos: number }) | null;
  };
  days: PlanViewDay[];
}

export interface PlanView {
  planId: string;
  asOf: string;
  units: Units;
  /** Pace unit: `/km` or `/mi`. */
  paceUnit: '/km' | '/mi';
  /** The computed sentence that names the plan view (accessible name). */
  summary: string;
  strip: SeasonStrip;
  weeks: PlanViewWeek[];
  /** The week to open first: today's, else the first week. */
  focusWeek: number | null;
  /** True when no week carries a Daniels phase (a legacy plan). */
  legacy: boolean;
  links: typeof PLAN_DOCS_LINKS;
}

function round(n: number, dp: number): number {
  const f = 10 ** dp;
  const r = Math.round(n * f) / f;
  return r === 0 ? 0 : r;
}

function isRun(s: WorkoutSuggestion): boolean {
  return s.type !== 'rest' && s.type !== 'cross_training';
}

const PACE_ZONES: readonly VisualZone[] = ['E', 'M', 'T', 'I', 'R'];

/**
 * A session's pace ranges per Daniels zone: from the steps' `paceRange`
 * (widest band per zone), or, without steps, its single `targetPaceSecPerKm`
 * under its quality letter (else E). Per km or per mile, whole seconds.
 */
export function sessionPaces(session: WorkoutSuggestion, units: Units): PlanViewPace[] {
  if (!isRun(session)) return [];
  const perUnit = (secPerKm: number) =>
    Math.round(units === 'imperial' ? (secPerKm * METERS_PER_MILE) / 1000 : secPerKm);
  const bands = new Map<VisualZone, { slow: number; fast: number }>();
  if (session.steps && session.steps.length > 0) {
    for (const step of flattenSteps(session.steps)) {
      const z = step.intensity;
      if (!step.paceRange || !(PACE_ZONES as readonly string[]).includes(z)) continue;
      const zone = z as VisualZone;
      const prev = bands.get(zone);
      const slow = step.paceRange.slowSecPerKm;
      const fast = step.paceRange.fastSecPerKm;
      bands.set(
        zone,
        prev
          ? { slow: Math.max(prev.slow, slow), fast: Math.min(prev.fast, fast) }
          : { slow, fast },
      );
    }
  } else if (session.targetPaceSecPerKm !== undefined && session.type !== 'race') {
    const p = session.targetPaceSecPerKm;
    bands.set(qualityLetter(session) ?? 'E', { slow: p, fast: p });
  }
  return PACE_ZONES.filter((z) => bands.has(z)).map((zone) => {
    const b = bands.get(zone) as { slow: number; fast: number };
    return {
      zone,
      zoneIndex: ZONE_INDEX[zone],
      label: formatPaceRange(perUnit(b.slow), perUnit(b.fast)),
    };
  });
}

/**
 * The plan view: the season strip, the accessible summary and, per week, its
 * caps rows (with bullet positions) and seven day lanes with the sessions'
 * glyphs, steps text, pace ranges and progress status.
 */
export function planView(
  stored: TrainingPlan,
  progress: PlanProgress | undefined,
  asOf: string,
  units: Units = 'metric',
): PlanView {
  const today = toDateKey(asOf);
  const usable = progress && progress.planId === stored.id ? progress : undefined;
  const plan = planAsShown(stored, usable);
  const strip = seasonStrip(plan, usable, asOf);
  const entries = new Map((usable?.entries ?? []).map((e) => [e.key, e]));
  const byNumber = new Map(plan.weeks.map((w) => [w.weekNumber, w]));
  const weeks: PlanViewWeek[] = strip.weeks.map((sw) => {
    const week = byNumber.get(sw.weekNumber);
    if (!week) throw new Error(`plan week ${sw.weekNumber} missing`);
    const { start } = planWeekRange(plan, week.weekNumber);
    const days: PlanViewDay[] = Array.from({ length: 7 }, (_, i) => {
      const dayNo = i + 1;
      const planDay = week.days.find((d) => d.day === dayNo);
      const date = planDay?.date ? toDateKey(planDay.date) : addDays(start, i);
      const weekday = weekdayOf(date);
      const sessions: PlanViewSession[] = (planDay?.sessions ?? []).map((s, index) => {
        const sDate = s.date ? toDateKey(s.date) : date;
        const rest = s.type === 'rest';
        const quality = qualityLetter(s);
        const key = rest ? null : `${sDate}.${index}`;
        const entry = key ? entries.get(key) : undefined;
        return {
          key,
          index,
          type: s.type,
          title: s.title,
          quality,
          qualityZoneIndex: quality === null ? null : ZONE_INDEX[quality],
          stepsText: s.steps && s.steps.length > 0 ? describeSteps(s.steps, units) : null,
          glyph: workoutGlyph(s.steps),
          paces: sessionPaces(s, units),
          distanceKm: isRun(s) ? round(sessionDistanceM(s) / 1000, 1) : null,
          status: rest ? null : (entry?.status ?? 'pending'),
          activityId: entry?.activityId ?? null,
        };
      });
      return {
        day: dayNo,
        weekday,
        date,
        isToday: date === today,
        isRest: !(planDay?.sessions ?? []).some(isRun),
        sessions,
      };
    });
    const caps = weekIntensityVsCaps(week);
    const scale = Math.max(0, ...caps.zones.flatMap((z) => [z.sessionKm ?? 0, z.capKm ?? 0]));
    const pos = (km: number | null) => (km === null || scale <= 0 ? null : round(km / scale, 4));
    const longScale = caps.long ? Math.max(caps.long.km, caps.long.capKm) : 0;
    return {
      weekNumber: sw.weekNumber,
      phase: week.phase,
      danielsPhase: sw.danielsPhase,
      focus: week.focus,
      startDate: sw.startDate,
      endDate: sw.endDate,
      plannedKm: sw.plannedKm,
      completedKm: sw.completedKm,
      qualityLetters: sw.qualityLetters,
      isToday: sw.isToday,
      isRaceWeek: sw.isRaceWeek,
      caps: {
        weekKm: caps.weekKm,
        zones: caps.zones.map((z) => ({
          ...z,
          sessionPos: z.zone === 'E' ? null : pos(z.sessionKm),
          capPos: z.zone === 'E' ? null : pos(z.capKm),
        })),
        long:
          caps.long && longScale > 0
            ? {
                ...caps.long,
                pos: round(caps.long.km / longScale, 4),
                capPos: round(caps.long.capKm / longScale, 4),
              }
            : null,
      },
      days,
    };
  });
  return {
    planId: plan.id,
    asOf: today,
    units,
    paceUnit: units === 'imperial' ? '/mi' : '/km',
    summary: planA11ySummary(plan, usable, asOf, units),
    strip,
    weeks,
    focusWeek: strip.todayWeek ?? strip.weeks[0]?.weekNumber ?? null,
    legacy: !plan.weeks.some((w) => w.danielsPhase !== undefined),
    links: PLAN_DOCS_LINKS,
  };
}
