/**
 * Plan visual data (PLAN-040): the deterministic view models behind the
 * "Lanes and splits" plan views on web, CLI and Android.
 *
 * Every number a drawing needs is computed here, never in a component, so the
 * surfaces draw identical shapes (compute-in-code; golden-pinned in
 * `contracts/science-golden/plan-visuals.json`):
 * - {@link workoutGlyph}: a session's shape as an SVG path; width is time,
 *   height one of six fixed intensity levels.
 * - {@link seasonStrip}: per-week planned vs completed km, Daniels phase,
 *   quality letters, today and race-week flags, plus phase bands.
 * - {@link weekIntensityVsCaps}: a week's km per zone against Daniels'
 *   per-session caps, reusing the guardrail's cap functions.
 * - {@link paceLadder}: the five Daniels paces on one shared pace axis.
 * - {@link planA11ySummary}: the computed sentence that names the plan view.
 *
 * Colour is left to the renderers: each zone carries `zoneIndex`, the index
 * into the Night track `chart.zones` tokens (E, M, T, I, R), and always its
 * letter, so colour never carries meaning alone. Formatting follows the design
 * rules: `m:ss`, an en dash for ranges, units kept apart from numerals.
 */
import type {
  DanielsPhase,
  PlanProgress,
  PlanWeek,
  StepIntensity,
  TrainingPlan,
  Units,
  WorkoutStep,
  WorkoutSuggestion,
  WorkoutType,
} from '@stride/schemas';
import { danielsPaces } from '../science/daniels';
import { addDays, toDateKey } from '../science/dates';
import {
  CAP_TOLERANCE_M,
  danielsVolumeCaps,
  longRunLimits,
  sessionDistanceM,
  sessionEffectiveCaps,
  sessionWorkVolume,
} from './guardrail-daniels';
import { planDayDate } from './replan';
import { flattenSteps, sessionTotals, stepAmount } from './steps';

const METERS_PER_MILE = 1609.344;

/** The five Daniels zones, slow to fast (the order of `chart.zones`). */
export type VisualZone = 'E' | 'M' | 'T' | 'I' | 'R';
export const VISUAL_ZONES: readonly VisualZone[] = ['E', 'M', 'T', 'I', 'R'];
/** A quality letter: the main work intensity of a quality session. */
export type QualityLetter = 'M' | 'T' | 'I' | 'R';
const WORK_ZONES: readonly QualityLetter[] = ['M', 'T', 'I', 'R'];

/** Index into the Night track `chart.zones` tokens (E 0, M 1, T 2, I 3, R 4). */
export const ZONE_INDEX: Readonly<Record<VisualZone, number>> = { E: 0, M: 1, T: 2, I: 3, R: 4 };

// --- Formatting -------------------------------------------------------------

/** Seconds as `m:ss` (whole seconds, rounded). */
export function formatMinSec(sec: number): string {
  const s = Math.max(0, Math.round(sec));
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}

/** A pace range `slow–fast` in `m:ss` with an en dash; one value when they round equal. */
export function formatPaceRange(slowSec: number, fastSec: number): string {
  const a = formatMinSec(slowSec);
  const b = formatMinSec(fastSec);
  return a === b ? a : `${a}–${b}`;
}

/** Round to `dp` decimals (avoids `-0`). */
function round(n: number, dp: number): number {
  const f = 10 ** dp;
  const r = Math.round(n * f) / f;
  return r === 0 ? 0 : r;
}

/** A number for an SVG path: at most 2 decimals, no trailing zeros. */
function svgNum(n: number): string {
  return String(round(n, 2));
}

// --- Workout glyph ------------------------------------------------------------

/** A glyph segment's zone: a Daniels pace, `recovery` (jog/walk) or `rest`. */
export type GlyphZone = VisualZone | 'recovery' | 'rest';

/**
 * The six fixed glyph levels: jog/walk 1, E 2, M 3, T 4, I 5, R 6 (of
 * {@link GLYPH_LEVELS}). Standing rest is level 0: it takes time but draws nothing.
 */
export const GLYPH_LEVEL: Readonly<Record<StepIntensity, number>> = {
  rest: 0,
  walk: 1,
  jog: 1,
  E: 2,
  M: 3,
  T: 4,
  I: 5,
  R: 6,
};
export const GLYPH_LEVELS = 6;
/** Default glyph box (design units), per the PLAN-040 spec. */
export const GLYPH_DEFAULT_WIDTH = 64;
export const GLYPH_DEFAULT_HEIGHT = 20;
/** Gap between segments, in design units (PLAN-040 spec). */
export const GLYPH_GAP = 1;
/**
 * Engineering default: the gaps never take more than half the glyph width; a
 * session with very many segments gets narrower gaps instead of no bars.
 */
export const GLYPH_MAX_GAP_SHARE = 0.5;

export interface GlyphSegment {
  zone: GlyphZone;
  /** `chart.zones` index for E..R; null for recovery and rest. */
  zoneIndex: number | null;
  level: number;
  /** Time of the segment (s); merged neighbours at the same level are summed. */
  durationSec: number;
  x: number;
  y: number;
  w: number;
  h: number;
}

export interface WorkoutGlyph {
  width: number;
  height: number;
  /** SVG path data: one bottom-aligned rectangle per segment with a level above 0. */
  d: string;
  segments: GlyphSegment[];
  /** Total time drawn (s); 0 when the glyph is weighted by distance instead. */
  durationSec: number;
}

function glyphZone(i: StepIntensity): GlyphZone {
  if (i === 'jog' || i === 'walk') return 'recovery';
  return i;
}

/**
 * A session's shape: width is time, height one of six fixed levels
 * ({@link GLYPH_LEVEL}), bars bottom-aligned with a {@link GLYPH_GAP} gap.
 * Repeats are expanded; neighbouring steps at the same level merge into one
 * segment. Steps are weighted by time ({@link stepAmount}); when no step has a
 * time they are weighted by distance. Returns `null` without steps (or when
 * nothing has a time or distance): no canned glyph per workout type.
 * A pure function of `steps`.
 */
export function workoutGlyph(
  steps: readonly WorkoutStep[] | undefined,
  opts: { width?: number; height?: number } = {},
): WorkoutGlyph | null {
  if (!steps || steps.length === 0) return null;
  const width = opts.width ?? GLYPH_DEFAULT_WIDTH;
  const height = opts.height ?? GLYPH_DEFAULT_HEIGHT;
  const leaves = flattenSteps(steps).map((s) => ({ step: s, amount: stepAmount(s) }));
  const totalSec = leaves.reduce((a, l) => a + l.amount.durationSec, 0);
  const byTime = totalSec > 0;
  const raw: Array<{ zone: GlyphZone; level: number; weight: number; sec: number }> = [];
  for (const { step, amount } of leaves) {
    const weight = byTime ? amount.durationSec : amount.distanceM;
    if (weight <= 0) continue;
    const level = GLYPH_LEVEL[step.intensity];
    const zone = glyphZone(step.intensity);
    const prev = raw[raw.length - 1];
    if (prev && prev.level === level && prev.zone === zone) {
      prev.weight += weight;
      prev.sec += amount.durationSec;
    } else {
      raw.push({ zone, level, weight, sec: amount.durationSec });
    }
  }
  const total = raw.reduce((a, r) => a + r.weight, 0);
  if (raw.length === 0 || total <= 0) return null;

  const n = raw.length;
  const gap = n > 1 ? Math.min(GLYPH_GAP, (width * GLYPH_MAX_GAP_SHARE) / (n - 1)) : 0;
  const avail = width - gap * (n - 1);
  let cursor = 0;
  let d = '';
  const segments: GlyphSegment[] = raw.map((r) => {
    const x0 = cursor;
    const x1 = x0 + (r.weight / total) * avail;
    cursor = x1 + gap;
    const h = (height * r.level) / GLYPH_LEVELS;
    const y = height - h;
    if (r.level > 0) {
      d += `M${svgNum(x0)} ${svgNum(y)}H${svgNum(x1)}V${svgNum(height)}H${svgNum(x0)}Z`;
    }
    return {
      zone: r.zone,
      zoneIndex: r.zone === 'recovery' || r.zone === 'rest' ? null : ZONE_INDEX[r.zone],
      level: r.level,
      durationSec: r.sec,
      x: round(x0, 2),
      y: round(y, 2),
      w: round(x1 - x0, 2),
      h: round(h, 2),
    };
  });
  return { width, height, d, segments, durationSec: byTime ? totalSec : 0 };
}

// --- Season strip -------------------------------------------------------------

function isRun(s: WorkoutSuggestion): boolean {
  return s.type !== 'rest' && s.type !== 'cross_training';
}

/** Legacy quality types without steps or an M/T/I/R label. */
const TYPE_LETTER: Partial<Record<WorkoutType, QualityLetter>> = {
  tempo: 'T',
  threshold: 'T',
  interval: 'I',
  repetition: 'R',
};

/**
 * A session's quality letter, or null when it is not a quality session.
 * Structured sessions: the M/T/I/R intensity with the most work time (strides
 * and recoveries left out, as in the caps); a tie goes to the faster one.
 * Unstructured sessions: an M/T/I/R `label`, else the legacy quality type.
 * Races and rest are never quality sessions.
 */
export function qualityLetter(session: WorkoutSuggestion): QualityLetter | null {
  if (!isRun(session) || session.type === 'race') return null;
  if (session.steps && session.steps.length > 0) {
    const vol = sessionWorkVolume(session.steps);
    let best: QualityLetter | null = null;
    for (const z of WORK_ZONES) {
      if (vol[z].volumeM <= 0 && vol[z].durationSec <= 0) continue;
      if (best === null || vol[z].durationSec >= vol[best].durationSec) best = z;
    }
    return best;
  }
  const label = session.label;
  if (label === 'M' || label === 'T' || label === 'I' || label === 'R') return label;
  return TYPE_LETTER[session.type] ?? null;
}

/** The dates a plan week covers: `startDate + 7 × (weekNumber − 1)` and six days on. */
export function planWeekRange(
  plan: TrainingPlan,
  weekNumber: number,
): { start: string; end: string } {
  const start = addDays(toDateKey(plan.startDate), (weekNumber - 1) * 7);
  return { start, end: addDays(start, 6) };
}

function sortedDays(week: PlanWeek) {
  return [...week.days].sort((a, b) => a.day - b.day);
}

function weekRunM(week: PlanWeek): number {
  let m = 0;
  for (const day of week.days) for (const s of day.sessions) if (isRun(s)) m += sessionDistanceM(s);
  return m;
}

export interface SeasonStripWeek {
  weekNumber: number;
  danielsPhase: DanielsPhase | null;
  startDate: string;
  endDate: string;
  plannedKm: number;
  /** Completed and partial sessions' actual distance (0 without progress). */
  completedKm: number;
  /** One letter per quality session, in day order. */
  qualityLetters: QualityLetter[];
  isToday: boolean;
  isRaceWeek: boolean;
}

export interface PhaseBand {
  phase: DanielsPhase;
  fromWeek: number;
  toWeek: number;
}

export interface SeasonStrip {
  weeks: SeasonStripWeek[];
  /** Runs of consecutive weeks in the same Daniels phase (weeks without one are left out). */
  bands: PhaseBand[];
  /** The largest planned or completed km: the shared y-axis top. */
  maxKm: number;
  /** The week holding `asOf`, if any. */
  todayWeek: number | null;
  /** The first race week, if any. */
  raceWeek: number | null;
}

/**
 * The season strip: per week its Daniels phase, planned km (run sessions,
 * {@link sessionDistanceM}), completed km (the actual distance of `completed`
 * and `partial` progress entries dated in the week), quality letters
 * ({@link qualityLetter}), whether it holds `asOf` and whether it is a race
 * week (a `race` session, or the goal date, falls in it). km are rounded to
 * 1 decimal. Weeks are in `weekNumber` order.
 */
export function seasonStrip(
  plan: TrainingPlan,
  progress: PlanProgress | undefined,
  asOf: string,
): SeasonStrip {
  const today = toDateKey(asOf);
  const goalDate = plan.goal.date ? toDateKey(plan.goal.date) : undefined;
  const tuneUps = new Set(plan.tuneUps?.map((t) => toDateKey(t.date)));
  const weeks = [...plan.weeks].sort((a, b) => a.weekNumber - b.weekNumber);
  const out: SeasonStripWeek[] = weeks.map((week) => {
    const { start, end } = planWeekRange(plan, week.weekNumber);
    const inWeek = (date: string) => date >= start && date <= end;
    const letters: QualityLetter[] = [];
    let race = goalDate !== undefined && inWeek(goalDate);
    for (const day of sortedDays(week)) {
      for (const s of day.sessions) {
        // A tune-up race is not the plan's race week.
        if (s.type === 'race' && !tuneUps.has(planDayDate(plan, week, day))) race = true;
        const q = qualityLetter(s);
        if (q) letters.push(q);
      }
    }
    let completedM = 0;
    for (const e of progress?.entries ?? []) {
      if ((e.status === 'completed' || e.status === 'partial') && inWeek(toDateKey(e.date))) {
        completedM += e.actualDistanceM ?? 0;
      }
    }
    return {
      weekNumber: week.weekNumber,
      danielsPhase: week.danielsPhase ?? null,
      startDate: start,
      endDate: end,
      plannedKm: round(weekRunM(week) / 1000, 1),
      completedKm: round(completedM / 1000, 1),
      qualityLetters: letters,
      isToday: inWeek(today),
      isRaceWeek: race,
    };
  });
  const bands: PhaseBand[] = [];
  for (const w of out) {
    if (w.danielsPhase === null) continue;
    const last = bands[bands.length - 1];
    if (last && last.phase === w.danielsPhase && last.toWeek === w.weekNumber - 1) {
      last.toWeek = w.weekNumber;
    } else {
      bands.push({ phase: w.danielsPhase, fromWeek: w.weekNumber, toWeek: w.weekNumber });
    }
  }
  return {
    weeks: out,
    bands,
    maxKm: out.reduce((a, w) => Math.max(a, w.plannedKm, w.completedKm), 0),
    todayWeek: out.find((w) => w.isToday)?.weekNumber ?? null,
    raceWeek: out.find((w) => w.isRaceWeek)?.weekNumber ?? null,
  };
}

// --- Intensity vs caps ----------------------------------------------------------

export type CapStatus = 'under' | 'at' | 'over';

/**
 * Engineering default: a session at 90% or more of a cap (and not over it) is
 * drawn as `at` the cap. Daniels gives no such band; it only marks "near the
 * limit" so the caps bar can warn before a repair would trim.
 */
export const CAP_AT_FRACTION = 0.9;

export interface ZoneVsCap {
  zone: VisualZone;
  zoneIndex: number;
  /** The week's running at this pace (km, from step totals; strides count as R). */
  km: number;
  /** `km` as a share of the week's running, percent (1 dp). */
  sharePct: number;
  /** The binding session's cap volume (km), as the guardrail counts it; null for E. */
  sessionKm: number | null;
  /** That session's cap (km): the guardrail's effective cap; the base cap when no session works this zone. Null for E. */
  capKm: number | null;
  status: CapStatus | null;
}

export interface LongVsCap {
  km: number;
  capKm: number;
  durationSec: number;
  capSec: number;
  status: CapStatus;
}

export interface WeekIntensityVsCaps {
  weekNumber: number;
  weekKm: number;
  zones: ZoneVsCap[];
  /** The longest `long` run against the long-run cap; null without one. */
  long: LongVsCap | null;
}

function capStatus(value: number, cap: number, tolerance: number): CapStatus {
  if (value > cap + tolerance) return 'over';
  if (value >= cap * CAP_AT_FRACTION && value > 0) return 'at';
  return 'under';
}

const BASE_CAP_KEY: Record<QualityLetter, 'mM' | 'tM' | 'iM' | 'rM'> = {
  M: 'mM',
  T: 'tM',
  I: 'iM',
  R: 'rM',
};

/**
 * A week's intensity against Daniels' per-session caps (the caps bars).
 * Per zone E/M/T/I/R: the week's km and share of its running; for M/T/I/R the
 * binding session (highest volume-to-cap ratio) with its volume and cap from
 * the guardrail's own {@link sessionWorkVolume} and {@link sessionEffectiveCaps}
 * (no duplicated cap maths), and a status: `over` exactly when
 * `sessionCapFindings` reports the zone's volume cap, `at` from
 * {@link CAP_AT_FRACTION} of it. Unstructured sessions count toward their
 * quality letter's zone (else E) and carry no cap. Also the long run against
 * {@link longRunLimits}.
 */
export function weekIntensityVsCaps(week: PlanWeek): WeekIntensityVsCaps {
  const weeklyM = weekRunM(week);
  const zoneM: Record<VisualZone, number> = { E: 0, M: 0, T: 0, I: 0, R: 0 };
  const binding = new Map<QualityLetter, { vol: number; cap: number; ratio: number }>();
  let long: { m: number; sec: number } | null = null;
  for (const day of sortedDays(week)) {
    for (const s of day.sessions) {
      if (!isRun(s)) continue;
      const total = sessionDistanceM(s);
      if (s.type === 'long') {
        const sec = s.targetDurationSec ?? (s.steps ? sessionTotals(s.steps).durationSec : 0);
        if (!long || total > long.m) long = { m: total, sec };
      }
      if (!s.steps || s.steps.length === 0) {
        zoneM[qualityLetter(s) ?? 'E'] += total;
        continue;
      }
      const { byIntensity } = sessionTotals(s.steps);
      let work = 0;
      for (const z of WORK_ZONES) {
        zoneM[z] += byIntensity[z].distanceM;
        work += byIntensity[z].distanceM;
      }
      zoneM.E += Math.max(0, total - work);
      const vol = sessionWorkVolume(s.steps);
      const caps = sessionEffectiveCaps(s.steps, weeklyM);
      for (const z of WORK_ZONES) {
        const v = vol[z].volumeM;
        if (v <= 0) continue;
        const ratio = caps[z] > 0 ? v / caps[z] : Number.POSITIVE_INFINITY;
        const prev = binding.get(z);
        if (!prev || ratio > prev.ratio) binding.set(z, { vol: v, cap: caps[z], ratio });
      }
    }
  }
  const base = danielsVolumeCaps(weeklyM);
  const zones: ZoneVsCap[] = VISUAL_ZONES.map((zone) => {
    const km = round(zoneM[zone] / 1000, 1);
    const sharePct = weeklyM > 0 ? round((zoneM[zone] / weeklyM) * 100, 1) : 0;
    if (zone === 'E') {
      return {
        zone,
        zoneIndex: ZONE_INDEX.E,
        km,
        sharePct,
        sessionKm: null,
        capKm: null,
        status: null,
      };
    }
    const b = binding.get(zone);
    const vol = b?.vol ?? 0;
    const cap = b?.cap ?? base[BASE_CAP_KEY[zone]];
    return {
      zone,
      zoneIndex: ZONE_INDEX[zone],
      km,
      sharePct,
      sessionKm: round(vol / 1000, 1),
      capKm: round(cap / 1000, 1),
      status: capStatus(vol, cap, CAP_TOLERANCE_M),
    };
  });
  let longOut: LongVsCap | null = null;
  if (long) {
    const limits = longRunLimits(weeklyM, week.extraLongRun === true);
    const distance = capStatus(long.m, limits.maxM, CAP_TOLERANCE_M);
    const time = capStatus(long.sec, limits.maxSec, 0);
    const rank: Record<CapStatus, number> = { under: 0, at: 1, over: 2 };
    longOut = {
      km: round(long.m / 1000, 1),
      capKm: round(limits.maxM / 1000, 1),
      durationSec: Math.round(long.sec),
      capSec: limits.maxSec,
      status: rank[time] > rank[distance] ? time : distance,
    };
  }
  return { weekNumber: week.weekNumber, weekKm: round(weeklyM / 1000, 1), zones, long: longOut };
}

// --- Pace ladder ----------------------------------------------------------------

/** Pace-axis tick spacing (s per unit): every 30 s (engineering default, readable on a phone). */
export const LADDER_TICK_SEC = 30;

export interface PaceLane {
  zone: VisualZone;
  zoneIndex: number;
  /** Whole seconds per km (or per mile); `slowSec === fastSec` except for E. */
  slowSec: number;
  fastSec: number;
  /** `m:ss`, E as `slow–fast` with an en dash. */
  label: string;
  per400SlowSec: number;
  per400FastSec: number;
  per400Label: string;
  /** Positions on the shared axis, 0 (slow end) to 1 (fast end); `from <= to`. */
  from: number;
  to: number;
}

export interface PaceLadder {
  vdot: number;
  units: Units;
  /** Unit after the pace label: `/km` or `/mi`. */
  unit: '/km' | '/mi';
  per400Unit: '/400 m';
  axis: {
    slowSec: number;
    fastSec: number;
    ticks: Array<{ sec: number; label: string; pos: number }>;
  };
  lanes: PaceLane[];
}

/**
 * The pace ladder: five lanes E/M/T/I/R from {@link danielsPaces} (VDOT clamped
 * to the table), each per km (or per mile) and per 400 m in whole seconds, on
 * one shared axis from the E slow end, rounded out to a {@link LADDER_TICK_SEC}
 * tick, to the R pace, rounded out likewise. Per 400 m uses the book's 400 m
 * paces (I uses its 400 m rep pace, R its 400 m split).
 */
export function paceLadder(vdot: number, units: Units = 'metric'): PaceLadder {
  const p = danielsPaces(vdot);
  const perUnit = (s: { secPerKm: number; secPerMile: number }) =>
    Math.round(units === 'imperial' ? s.secPerMile : s.secPerKm);
  const sets: Record<VisualZone, [typeof p.marathon, typeof p.marathon]> = {
    E: [p.easy.slow, p.easy.fast],
    M: [p.marathon, p.marathon],
    T: [p.threshold, p.threshold],
    I: [p.interval, p.interval],
    R: [p.repetition, p.repetition],
  };
  const raw = VISUAL_ZONES.map((zone) => {
    const [slow, fast] = sets[zone];
    return {
      zone,
      slowSec: perUnit(slow),
      fastSec: perUnit(fast),
      per400SlowSec: Math.round(slow.secPer400),
      per400FastSec: Math.round(fast.secPer400),
    };
  });
  const slowest = Math.max(...raw.map((l) => l.slowSec));
  const fastest = Math.min(...raw.map((l) => l.fastSec));
  const axisSlow = Math.ceil(slowest / LADDER_TICK_SEC) * LADDER_TICK_SEC;
  const axisFast = Math.floor(fastest / LADDER_TICK_SEC) * LADDER_TICK_SEC;
  const span = axisSlow - axisFast;
  const pos = (sec: number) => round((axisSlow - sec) / span, 4);
  const ticks: PaceLadder['axis']['ticks'] = [];
  for (let sec = axisSlow; sec >= axisFast; sec -= LADDER_TICK_SEC) {
    ticks.push({ sec, label: formatMinSec(sec), pos: pos(sec) });
  }
  return {
    vdot: p.vdot,
    units,
    unit: units === 'imperial' ? '/mi' : '/km',
    per400Unit: '/400 m',
    axis: { slowSec: axisSlow, fastSec: axisFast, ticks },
    lanes: raw.map((l) => ({
      zone: l.zone,
      zoneIndex: ZONE_INDEX[l.zone],
      slowSec: l.slowSec,
      fastSec: l.fastSec,
      label: formatPaceRange(l.slowSec, l.fastSec),
      per400SlowSec: l.per400SlowSec,
      per400FastSec: l.per400FastSec,
      per400Label: formatPaceRange(l.per400SlowSec, l.per400FastSec),
      from: pos(l.slowSec),
      to: pos(l.fastSec),
    })),
  };
}

// --- Accessible summary -----------------------------------------------------------

const NUMBER_WORDS = [
  'no',
  'one',
  'two',
  'three',
  'four',
  'five',
  'six',
  'seven',
  'eight',
  'nine',
  'ten',
];

function countPhrase(n: number, noun: string): string {
  const word = NUMBER_WORDS[n] ?? String(n);
  return `${word} ${noun}${n === 1 ? '' : 's'}`;
}

/**
 * The computed sentence that names the plan view, e.g. "Week 9 of 17, phase
 * III, 58 of 62 km done, two quality sessions." Distances are whole km (or
 * miles); "done" appears only with `progress`. Before the plan starts it names
 * week 1 and its start date; after the last week it sums the season.
 */
export function planA11ySummary(
  plan: TrainingPlan,
  progress: PlanProgress | undefined,
  asOf: string,
  units: Units = 'metric',
): string {
  const strip = seasonStrip(plan, progress, asOf);
  const n = strip.weeks.length;
  if (n === 0) return 'The plan has no weeks.';
  const unit = units === 'imperial' ? 'mi' : 'km';
  const dist = (km: number) =>
    Math.round(units === 'imperial' ? (km * 1000) / METERS_PER_MILE : km);
  const volume = (planned: number, done: number) =>
    progress
      ? `${dist(done)} of ${dist(planned)} ${unit} done`
      : `${dist(planned)} ${unit} planned`;
  const today = toDateKey(asOf);
  const first = strip.weeks[0] as SeasonStripWeek;
  const last = strip.weeks[n - 1] as SeasonStripWeek;
  if (today > last.endDate) {
    const planned = strip.weeks.reduce((a, w) => a + w.plannedKm, 0);
    const done = strip.weeks.reduce((a, w) => a + w.completedKm, 0);
    return `Plan complete: ${n} weeks, ${volume(planned, done)}.`;
  }
  const before = today < first.startDate;
  const w = before ? first : (strip.weeks.find((x) => x.isToday) ?? first);
  const head = before
    ? `Week ${w.weekNumber} of ${n} starts ${w.startDate}`
    : `Week ${w.weekNumber} of ${n}`;
  const parts = [head];
  if (w.danielsPhase) parts.push(`phase ${w.danielsPhase}`);
  parts.push(volume(w.plannedKm, w.completedKm));
  parts.push(countPhrase(w.qualityLetters.length, 'quality session'));
  if (w.isRaceWeek) parts.push('race week');
  return `${parts.join(', ')}.`;
}
