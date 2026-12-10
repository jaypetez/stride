/**
 * Plan text (PLAN-046): the plain-text renderings of a plan that the CLI and
 * the iCalendar export share, built on the PLAN-040 view models and the
 * PLAN-010 step helpers. Every number (pace conversions, bar heights, glyph
 * columns, dates, distances) is computed here so the surfaces only lay text
 * out, and the Android ICS port (PLAN-067) can mirror one format.
 *
 * Browser-safe: `ics.ts` imports this module, and the web dashboard imports
 * `@stride/core/ics` directly.
 */
import type {
  PlanDay,
  PlanWeek,
  SimpleStep,
  StepIntensity,
  StepKind,
  StepPaceRange,
  TrainingPlan,
  Units,
  WorkoutStep,
  WorkoutSuggestion,
} from '@stride/schemas';
import { addDays, toDateKey } from '../science/dates';
import { formatRaceTime } from '../science/predictions';
import { formatDuration } from '../science/util';
import {
  formatPaceRange,
  GLYPH_LEVELS,
  planWeekRange,
  type SeasonStrip,
  type WorkoutGlyph,
} from './plan-visuals';
import { describeSteps, STEP_LABEL } from './steps';

const METERS_PER_MILE = 1609.344;

/** The plan's display units: miles when the goal's preferences say so (the same rule as `planUnits`, kept here so the ICS module stays light). */
export function planDisplayUnits(plan: TrainingPlan): Units {
  return plan.goal.preferences?.units === 'mi' ? 'imperial' : 'metric';
}

// --- Dates --------------------------------------------------------------------

const WEEKDAY_SHORT = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'] as const;

/** `2026-07-30` → `Thu 07-30` (UTC calendar day). */
export function shortDayLabel(dateKey: string): string {
  const key = toDateKey(dateKey);
  const [y, m, d] = key.split('-').map(Number);
  const weekday = WEEKDAY_SHORT[new Date(Date.UTC(y, (m ?? 1) - 1, d ?? 1)).getUTCDay()];
  return `${weekday} ${key.slice(5)}`;
}

/**
 * The calendar date of a session: its own date, else its day's, else the
 * plan start + (week − 1) × 7 + (day − 1). Shared by the CLI and the ICS export.
 */
export function sessionDateKey(
  plan: TrainingPlan,
  week: Pick<PlanWeek, 'weekNumber'>,
  day: Pick<PlanDay, 'day' | 'date'>,
  session: Pick<WorkoutSuggestion, 'date'>,
): string {
  const explicit = session.date ?? day.date;
  if (explicit) return toDateKey(explicit);
  return addDays(planWeekRange(plan, week.weekNumber).start, day.day - 1);
}

// --- Distances and paces --------------------------------------------------------

/** Metres as `9.8 km` (or `6.1 mi`), one decimal. */
export function formatPlanDistance(m: number, units: Units = 'metric'): string {
  return units === 'imperial'
    ? `${(m / METERS_PER_MILE).toFixed(1)} mi`
    : `${(m / 1000).toFixed(1)} km`;
}

/** A stored km figure (e.g. `PlanWeek.targetDistanceKm`) as `52.5 km` or `32.6 mi`. */
export function formatPlanKm(km: number, units: Units = 'metric'): string {
  return formatPlanDistance(km * 1000, units);
}

/** Seconds per km in the display unit (per km or per mile), whole seconds. */
export function paceInUnits(secPerKm: number, units: Units = 'metric'): number {
  return Math.round(units === 'imperial' ? (secPerKm * METERS_PER_MILE) / 1000 : secPerKm);
}

/** The unit suffix of a pace: `/km` or `/mi`. */
export function paceUnit(units: Units = 'metric'): '/km' | '/mi' {
  return units === 'imperial' ? '/mi' : '/km';
}

/** A step pace range, slow–fast as on the pace ladder, e.g. `5:43–5:04/km` (one value when they round equal). */
export function formatStepPace(range: StepPaceRange, units: Units = 'metric'): string {
  const slow = paceInUnits(range.slowSecPerKm, units);
  const fast = paceInUnits(range.fastSecPerKm, units);
  return `${formatPaceRange(slow, fast)}${paceUnit(units)}`;
}

/** A single target pace (s/km) as `5:49/km` (or `/mi`). */
export function formatTargetPace(secPerKm: number, units: Units = 'metric'): string {
  const sec = paceInUnits(secPerKm, units);
  return `${formatPaceRange(sec, sec)}${paceUnit(units)}`;
}

function isRepeat(step: WorkoutStep): step is Extract<WorkoutStep, { repeat: number }> {
  return 'repeat' in step;
}

/** The pace-bearing intensities, slow to fast, in the order paces are listed. */
const PACE_ORDER: readonly StepIntensity[] = ['E', 'M', 'T', 'I', 'R'];

/** Each intensity's first pace range in `steps`, by intensity. */
function firstRanges(steps: readonly SimpleStep[]): Map<StepIntensity, StepPaceRange> {
  const out = new Map<StepIntensity, StepPaceRange>();
  for (const s of steps)
    if (s.paceRange && !out.has(s.intensity)) out.set(s.intensity, s.paceRange);
  return out;
}

function leaves(steps: readonly WorkoutStep[]): SimpleStep[] {
  return steps.flatMap((s) => (isRepeat(s) ? s.steps : [s]));
}

/**
 * A session's pace ranges, one per Daniels intensity it runs, slow to fast,
 * e.g. `E 5:43–5:04/km · R 3:43/km`. Recoveries are left out. A session
 * without steps shows its single target pace (with its label when it has one).
 * Null when the session has no pace at all.
 */
export function sessionPaceText(
  session: WorkoutSuggestion,
  units: Units = 'metric',
): string | null {
  if (session.steps && session.steps.length > 0) {
    const ranges = firstRanges(leaves(session.steps));
    const parts = PACE_ORDER.flatMap((i) => {
      const r = ranges.get(i);
      return r ? [`${i} ${formatStepPace(r, units)}`] : [];
    });
    if (parts.length > 0) return parts.join(' · ');
  }
  if (session.targetPaceSecPerKm !== undefined && session.targetPaceSecPerKm > 0) {
    const pace = formatTargetPace(session.targetPaceSecPerKm, units);
    return session.label ? `${session.label} ${pace}` : pace;
  }
  return null;
}

const KIND_PREFIX: Record<StepKind, string> = {
  warmup: 'Warm-up: ',
  cooldown: 'Cool-down: ',
  recovery: 'Recovery: ',
  work: '',
  steady: '',
};

/**
 * One line per top-level step with its pace range, e.g.
 * `Warm-up: 10 min E @ 5:43–5:04/km` or
 * `5 × 1 km I w/3 min jg @ I 4:02/km, jg 5:43–5:04/km`.
 * Step notation is `describeSteps` (PLAN-010); empty without steps.
 */
export function sessionStepLines(
  steps: readonly WorkoutStep[] | undefined,
  units: Units = 'metric',
): string[] {
  if (!steps) return [];
  return steps.map((step) => {
    const text = describeSteps([step], units);
    if (isRepeat(step)) {
      const ranges = firstRanges(step.steps);
      const paces = [...ranges].map(([i, r]) => `${STEP_LABEL[i]} ${formatStepPace(r, units)}`);
      return paces.length > 0 ? `${text} @ ${paces.join(', ')}` : text;
    }
    const pace = step.paceRange ? ` @ ${formatStepPace(step.paceRange, units)}` : '';
    return `${KIND_PREFIX[step.kind]}${text}${pace}`;
  });
}

/** `9.8 km · 48 min`: the session's total distance and time, when it has them. */
export function sessionTotalsText(
  session: WorkoutSuggestion,
  units: Units = 'metric',
): string | null {
  const parts: string[] = [];
  if (session.targetDistanceM !== undefined && session.targetDistanceM > 0)
    parts.push(formatPlanDistance(session.targetDistanceM, units));
  if (session.targetDurationSec !== undefined && session.targetDurationSec > 0)
    parts.push(formatDuration(session.targetDurationSec));
  return parts.length > 0 ? parts.join(' · ') : null;
}

/** An event title: the session title plus its total distance, e.g. `20 min steady T · 9.1 km`. */
export function sessionSummaryText(session: WorkoutSuggestion, units: Units = 'metric'): string {
  if (session.targetDistanceM !== undefined && session.targetDistanceM > 0) {
    return `${session.title} · ${formatPlanDistance(session.targetDistanceM, units)}`;
  }
  return session.title;
}

// --- Glyphs and the season strip --------------------------------------------------

/** Block characters for glyph levels 1..6 (jog/walk, E, M, T, I, R). Level 0 is a space. */
export const GLYPH_BLOCKS = ['▁', '▂', '▄', '▆', '▇', '█'] as const;
/** Default text-glyph width in terminal columns. */
export const GLYPH_TEXT_COLS = 12;

/**
 * A {@link WorkoutGlyph} as a row of block characters `cols` wide. Each column
 * shows the highest level among the segments it overlaps, so a short fast rep
 * is never lost between recoveries. Null for a null glyph (no steps).
 */
export function glyphText(
  glyph: WorkoutGlyph | null,
  cols: number = GLYPH_TEXT_COLS,
): string | null {
  if (!glyph || cols <= 0) return null;
  let out = '';
  for (let c = 0; c < cols; c++) {
    const from = (c * glyph.width) / cols;
    const to = ((c + 1) * glyph.width) / cols;
    let level = 0;
    for (const s of glyph.segments) {
      if (s.w > 0 && s.x < to && s.x + s.w > from) level = Math.max(level, s.level);
    }
    out += level > 0 ? GLYPH_BLOCKS[Math.min(level, GLYPH_LEVELS) - 1] : ' ';
  }
  return out;
}

/** Block characters for season-strip bars, eighths. */
export const STRIP_BLOCKS = ['▁', '▂', '▃', '▄', '▅', '▆', '▇', '█'] as const;

/** A bar for `km` on a 0..`maxKm` axis: eighths, at least ▁ for any volume, a space for none. */
export function stripBar(km: number, maxKm: number): string {
  if (km <= 0 || maxKm <= 0) return ' ';
  const level = Math.min(STRIP_BLOCKS.length, Math.max(1, Math.ceil((km / maxKm) * 8)));
  return STRIP_BLOCKS[level - 1];
}

export interface SeasonStripTextWeek {
  weekNumber: number;
  /** The Daniels phase, shown at the first week of its band; '' elsewhere. */
  phaseLabel: string;
  planned: string;
  /** Completed km as a bar on the same axis; '·' when nothing is done. */
  done: string;
  qualityLetters: string;
  isToday: boolean;
  isRaceWeek: boolean;
}

/** The season strip as text cells: bars on the strip's shared km axis. */
export function seasonStripText(strip: SeasonStrip): SeasonStripTextWeek[] {
  const bandStarts = new Map(strip.bands.map((b) => [b.fromWeek, b.phase]));
  return strip.weeks.map((w) => ({
    weekNumber: w.weekNumber,
    phaseLabel: bandStarts.get(w.weekNumber) ?? '',
    planned: stripBar(w.plannedKm, strip.maxKm),
    done: w.completedKm > 0 ? stripBar(w.completedKm, strip.maxKm) : '·',
    qualityLetters: w.qualityLetters.join(''),
    isToday: w.isToday,
    isRaceWeek: w.isRaceWeek,
  }));
}

// --- Header plate -------------------------------------------------------------------

/**
 * The plan's header plate, segment by segment: the race, the dates, the goal
 * time and the VDOT with its source. `vdotPlate` is the PLAN-044 provenance
 * plate (`pacesProvenance(...).plate`); without it the plan's own VDOT is shown.
 */
export function planHeaderPlate(
  plan: TrainingPlan,
  opts: { vdotPlate?: readonly string[] | null; vdot?: number | null } = {},
): string[] {
  const n = plan.weeks.length;
  const race = plan.kind === 'build' ? 'Fitness build' : (plan.goal.name ?? plan.goal.distance);
  const start = toDateKey(plan.startDate);
  const end = plan.goal.date ?? plan.endDate;
  const dates = end ? `${n} weeks · ${start} → ${toDateKey(end)}` : `${n} weeks from ${start}`;
  const parts = [race, dates];
  if (plan.kind !== 'build') {
    parts.push(
      plan.goal.goalTimeSec !== undefined
        ? `Goal ${formatRaceTime(plan.goal.goalTimeSec)}`
        : 'No goal time',
    );
  }
  if (opts.vdotPlate && opts.vdotPlate.length > 0) parts.push(opts.vdotPlate.join(' · '));
  else if (opts.vdot !== undefined && opts.vdot !== null)
    parts.push(`VDOT ${opts.vdot.toFixed(1)}`);
  return parts;
}
