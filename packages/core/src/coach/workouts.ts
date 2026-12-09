/**
 * Deterministic Daniels workout library (PLAN-011), from *Daniels' Running
 * Formula* 4th ed. ch. 4, Tables 4.1-4.4 (M, T, I/H and R sessions per weekly
 * mileage bracket) plus the chapter's combination workouts and strides.
 *
 * Every session is a fixed template; {@link danielsWorkout} only fills in
 * paces (from {@link danielsPaces}), resolves rep-count ranges and applies the
 * bout limits. The LLM may pick a library id but never invents structure
 * (compute-in-code).
 *
 * Table values were transcribed from page images (see PLAN-002 for the human
 * check); every entry cites its table id in `source`. Miles are converted to
 * km; a bracket's upper bound is the next bracket's lower bound, so a weekly
 * volume always falls in exactly one bracket of a table.
 */
import type {
  IntensityLabel,
  SimpleStep,
  StepIntensity,
  StepKind,
  Units,
  WorkoutStep,
  WorkoutSuggestion,
  WorkoutType,
} from '@stride/schemas';
import { DANIELS_SPLIT_FROM_VDOT, type DanielsPaces, danielsPaces } from '../science/daniels';
import { thresholdSpeedFromVdot } from '../science/vdot';
import { describeSteps, withSteps } from './steps';

const METERS_PER_MILE = 1609.344;

/** Longest single I rep (s): longer distance reps switch to the time ("H") version. */
export const I_BOUT_LIMIT_SEC = 300;
/** Longest single R rep (s): longer distance reps are not offered. */
export const R_BOUT_LIMIT_SEC = 120;

/** Library families: the four tables, the combination sessions and strides. */
export type DanielsWorkoutFamily = 'M' | 'T' | 'I' | 'R' | 'combo' | 'strides';

/** A count or amount that is either fixed or a `[lower, upper]` range. */
export type RangeValue = number | readonly [number, number];

/**
 * One leaf of a template. Exactly one amount: `min`/`sec` (time), `m` (a track
 * distance, same in both unit systems), `mi` (an exact-mile rep) or `roadMi`
 * (a road distance in miles: exact miles in imperial, rounded to 0.5 km in
 * metric). `pace` picks the Daniels pace; `jog` recoveries use the E range.
 */
export interface TemplateLeaf {
  kind: StepKind;
  pace: 'E' | 'M' | 'T' | 'I' | 'R' | 'jog';
  min?: RangeValue;
  sec?: RangeValue;
  m?: number;
  mi?: number;
  roadMi?: number;
  /** A time-based I rep from Table 4.3 ("H"). */
  hard?: boolean;
}

export interface TemplateRepeat {
  repeat: RangeValue;
  steps: readonly TemplateLeaf[];
}

export type TemplateStep = TemplateLeaf | TemplateRepeat;

/**
 * Weekly-volume bracket in km: eligible when `minKm <= weeklyKm < maxKm`
 * (or above `maxKm` too when the entry is `openEnded`, the top of its table).
 * Ranges resolve on the midpoint `(minKm + maxKm) / 2`.
 */
export interface WorkoutBracket {
  minKm: number;
  maxKm: number;
  openEnded?: boolean;
}

export interface DanielsWorkoutDef {
  id: string;
  family: DanielsWorkoutFamily;
  type: WorkoutType;
  label: IntensityLabel;
  title: string;
  /** Citation, e.g. "DRF4 Table 4.2 B3". */
  source: string;
  bracket: WorkoutBracket;
  /** Add the default warm-up (10 min E + 4 strides) and 10 min E cool-down. */
  warmup: boolean;
  steps: readonly TemplateStep[];
}

// ---------------------------------------------------------------------------
// Template shorthands
// ---------------------------------------------------------------------------

const e = (min: RangeValue, kind: StepKind = 'steady'): TemplateLeaf => ({ kind, pace: 'E', min });
const eMi = (roadMi: number, kind: StepKind = 'steady'): TemplateLeaf => ({
  kind,
  pace: 'E',
  roadMi,
});
const work = (pace: 'M' | 'T' | 'I' | 'R', amount: Omit<TemplateLeaf, 'kind' | 'pace'>) =>
  ({ kind: 'work', pace, ...amount }) as TemplateLeaf;
const jogMin = (min: number): TemplateLeaf => ({ kind: 'recovery', pace: 'jog', min });
const jogSec = (sec: RangeValue): TemplateLeaf => ({ kind: 'recovery', pace: 'jog', sec });
const jogM = (m: number): TemplateLeaf => ({ kind: 'recovery', pace: 'jog', m });
const reps = (repeat: RangeValue, ...steps: TemplateLeaf[]): TemplateRepeat => ({ repeat, steps });

/** n × time at a pace with a time jog. */
const timeReps = (
  repeat: RangeValue,
  pace: 'T' | 'I',
  min: number,
  jog: TemplateLeaf,
): TemplateRepeat =>
  reps(repeat, { ...work(pace, { min }), ...(pace === 'I' ? { hard: true } : {}) }, jog);

/** n × distance at a pace with a recovery. */
const distReps = (
  repeat: RangeValue,
  pace: 'I' | 'R',
  m: number,
  jog: TemplateLeaf,
): TemplateRepeat => reps(repeat, work(pace, { m }), jog);

const MILE = 1;

// ---------------------------------------------------------------------------
// Brackets (km/week)
// ---------------------------------------------------------------------------

const T_BRACKETS = {
  A: { minKm: 0, maxKm: 66 },
  B: { minKm: 66, maxKm: 114 },
  C: { minKm: 114, maxKm: 138 },
  D: { minKm: 138, maxKm: 161, openEnded: true },
} as const;
const I_BRACKETS = {
  A: { minKm: 0, maxKm: 48 },
  B: { minKm: 48, maxKm: 64 },
  C: { minKm: 64, maxKm: 74 },
  D: { minKm: 74, maxKm: 90 },
  E: { minKm: 90, maxKm: 114, openEnded: true },
} as const;
const R_BRACKETS = {
  A: { minKm: 0, maxKm: 50 },
  B: { minKm: 50, maxKm: 66 },
  C: { minKm: 66, maxKm: 82 },
  D: { minKm: 82, maxKm: 97, openEnded: true },
} as const;
/**
 * Table 4.1 prints no mileage per column; columns A-D follow the Table 4.2
 * brackets and E (a long run with an M finish) is offered from 114 km/week.
 */
const M_BRACKETS = {
  A: { minKm: 0, maxKm: 66 },
  B: { minKm: 66, maxKm: 114 },
  C: { minKm: 114, maxKm: 138 },
  D: { minKm: 138, maxKm: 161, openEnded: true },
  E: { minKm: 114, maxKm: 161, openEnded: true },
} as const;

// ---------------------------------------------------------------------------
// Catalogue
// ---------------------------------------------------------------------------

const defs: DanielsWorkoutDef[] = [];

function add(def: Omit<DanielsWorkoutDef, 'label' | 'type'> & Partial<DanielsWorkoutDef>): void {
  const byFamily: Record<DanielsWorkoutFamily, [WorkoutType, IntensityLabel]> = {
    M: ['tempo', 'M'],
    T: ['threshold', 'T'],
    I: ['interval', 'I'],
    R: ['repetition', 'R'],
    combo: ['threshold', 'T'],
    strides: ['easy', 'E'],
  };
  const [type, label] = byFamily[def.family];
  defs.push({ type, label, ...def });
}

// Table 4.1: marathon-pace sessions (minutes).
for (const [col, eMins, mMin, coolMin] of [
  ['A', [15, 35, 60], 50, 10],
  ['B', [15, 35, 55], 60, 15],
  ['C', [15, 35, 45], 75, 15],
] as const) {
  eMins.forEach((eMin, i) => {
    add({
      id: `M-${col}${i + 1}`,
      family: 'M',
      title: `${eMin} min E + ${mMin} min M + ${coolMin} min E`,
      source: `DRF4 Table 4.1 ${col}${i + 1}`,
      bracket: M_BRACKETS[col],
      warmup: false,
      steps: [e(eMin, 'warmup'), work('M', { min: mMin }), e(coolMin, 'cooldown')],
    });
  });
}
add({
  id: 'M-D1',
  family: 'M',
  title: '15 E + 30 M + 5 T + 30 M + 5 T + 5 M + 10 E (min)',
  source: 'DRF4 Table 4.1 D1',
  bracket: M_BRACKETS.D,
  warmup: false,
  steps: [
    e(15, 'warmup'),
    work('M', { min: 30 }),
    work('T', { min: 5 }),
    work('M', { min: 30 }),
    work('T', { min: 5 }),
    work('M', { min: 5 }),
    e(10, 'cooldown'),
  ],
});
[30, 40, 50, 60].forEach((mMin, i) => {
  add({
    id: `M-E${i + 1}`,
    family: 'M',
    title: `60 min E + ${mMin} min M + 10 min E`,
    source: `DRF4 Table 4.1 E${i + 1}`,
    bracket: M_BRACKETS.E,
    warmup: false,
    steps: [e(60, 'warmup'), work('M', { min: mMin }), e(10, 'cooldown')],
  });
});

// Table 4.2: threshold sessions.
const tTable: Array<[keyof typeof T_BRACKETS, string, string, TemplateStep[]]> = [
  ['A', 'A1', '20 min steady T', [work('T', { min: 20 })]],
  ['B', 'B1', '5-6 × 6 min T w/1 min', [timeReps([5, 6], 'T', 6, jogMin(1))]],
  [
    'B',
    'B2',
    '2 × 12 min T w/2 min + 2 × 5 min T w/1 min',
    [timeReps(2, 'T', 12, jogMin(2)), timeReps(2, 'T', 5, jogMin(1))],
  ],
  ['B', 'B3', '3 × 12 min T w/2 min', [timeReps(3, 'T', 12, jogMin(2))]],
  ['B', 'B4', '2 × 15 min T w/3 min', [timeReps(2, 'T', 15, jogMin(3))]],
  [
    'B',
    'B5',
    '15 min T + 3 min jg + 10 min T + 2 min jg + 5 min T',
    [work('T', { min: 15 }), jogMin(3), work('T', { min: 10 }), jogMin(2), work('T', { min: 5 })],
  ],
  [
    'B',
    'B6',
    '20 min T + 4 min jg + 10 min T',
    [work('T', { min: 20 }), jogMin(4), work('T', { min: 10 })],
  ],
  ['C', 'C1', '8 × 5 min T w/1 min', [timeReps(8, 'T', 5, jogMin(1))]],
  ['C', 'C2', '5 × 8 min T w/90 s', [timeReps(5, 'T', 8, jogSec(90))]],
  ['C', 'C3', '4 × 10 min T w/2 min', [timeReps(4, 'T', 10, jogMin(2))]],
  [
    'C',
    'C4',
    '20 min T + 3 min jg + 2 × 10 min T w/2 min + 5 min T',
    [work('T', { min: 20 }), jogMin(3), timeReps(2, 'T', 10, jogMin(2)), work('T', { min: 5 })],
  ],
  ['D', 'D1', '10 × 5 min T w/1 min', [timeReps(10, 'T', 5, jogMin(1))]],
  ['D', 'D2', '6 × 8 min T w/90 s', [timeReps(6, 'T', 8, jogSec(90))]],
  ['D', 'D3', '5 × 10 min T w/2 min', [timeReps(5, 'T', 10, jogMin(2))]],
  [
    'D',
    'D4',
    '2 × 15 min T w/3 min + 2 × 10 min T w/2 min',
    [timeReps(2, 'T', 15, jogMin(3)), timeReps(2, 'T', 10, jogMin(2))],
  ],
];
for (const [col, cell, title, steps] of tTable) {
  add({
    id: `T-${cell}`,
    family: 'T',
    title,
    source: `DRF4 Table 4.2 ${cell}`,
    bracket: T_BRACKETS[col],
    warmup: true,
    steps,
  });
}
add({
  id: 'T-CRUISE-1MI',
  family: 'T',
  title: 'Cruise intervals: 5 × 1 mile T w/1 min',
  source: 'DRF4 ch. 4 (cruise intervals, Table 4.2)',
  bracket: { minKm: 80, maxKm: 138, openEnded: true },
  warmup: true,
  steps: [reps(5, work('T', { mi: MILE }), jogMin(1))],
});
add({
  id: 'T-CRUISE-2MI',
  family: 'T',
  title: 'Cruise intervals: 3 × 2 miles T w/2 min',
  source: 'DRF4 ch. 4 (cruise intervals, Table 4.2)',
  bracket: { minKm: 97, maxKm: 161, openEnded: true },
  warmup: true,
  steps: [reps(3, work('T', { mi: 2 * MILE }), jogMin(2))],
});

// Table 4.3: interval (I) and hard-by-time (H) sessions.
const iTable: Array<[keyof typeof I_BRACKETS, string, string, TemplateStep[]]> = [
  ['A', 'A1', '5-6 × 2 min H w/1 min jg', [timeReps([5, 6], 'I', 2, jogMin(1))]],
  ['A', 'A2', '4 × 3 min H w/2 min jg', [timeReps(4, 'I', 3, jogMin(2))]],
  ['A', 'A3', '3 × 4 min H w/3 min jg', [timeReps(3, 'I', 4, jogMin(3))]],
  ['A', 'A4', '4-5 × 800 m I w/2 min jg', [distReps([4, 5], 'I', 800, jogMin(2))]],
  ['B', 'B1', '7-8 × 2 min H w/1 min jg', [timeReps([7, 8], 'I', 2, jogMin(1))]],
  ['B', 'B2', '5 × 3 min H w/2 min jg', [timeReps(5, 'I', 3, jogMin(2))]],
  ['B', 'B3', '4 × 4 min H w/3 min jg', [timeReps(4, 'I', 4, jogMin(3))]],
  ['B', 'B4', '5-6 × 800 m I w/2 min jg', [distReps([5, 6], 'I', 800, jogMin(2))]],
  ['B', 'B5', '4-5 × 1000 m I w/3 min jg', [distReps([4, 5], 'I', 1000, jogMin(3))]],
  ['C', 'C1', '6 × 800 m I w/2 min jg', [distReps(6, 'I', 800, jogMin(2))]],
  ['C', 'C2', '6 × 3 min H w/2 min jg', [timeReps(6, 'I', 3, jogMin(2))]],
  ['C', 'C3', '5 × 1000 m I w/3 min jg', [distReps(5, 'I', 1000, jogMin(3))]],
  ['C', 'C4', '4-5 × 1200 m I w/3 min jg', [distReps([4, 5], 'I', 1200, jogMin(3))]],
  ['C', 'C5', '3-4 × 5 min H w/4 min jg', [timeReps([3, 4], 'I', 5, jogMin(4))]],
  ['D', 'D1', '5-6 × 1000 m I w/3 min jg', [distReps([5, 6], 'I', 1000, jogMin(3))]],
  ['D', 'D2', '4-5 × 1200 m I w/3 min jg', [distReps([4, 5], 'I', 1200, jogMin(3))]],
  [
    'D',
    'D3',
    '4 × 1 mile I (or 5 min H) w/4 min jg',
    [reps(4, work('I', { mi: MILE }), jogMin(4))],
  ],
  ['D', 'D4', '5 × 4 min H w/3 min jg', [timeReps(5, 'I', 4, jogMin(3))]],
  ['D', 'D5', '7 × 3 min H w/2 min jg', [timeReps(7, 'I', 3, jogMin(2))]],
  ['D', 'D6', '10 × 2 min H w/1 min jg', [timeReps(10, 'I', 2, jogMin(1))]],
  ['E', 'E1', '6-8 × 1000 m I w/3 min jg', [distReps([6, 8], 'I', 1000, jogMin(3))]],
  ['E', 'E2', '5-6 × 1200 m I w/3 min jg', [distReps([5, 6], 'I', 1200, jogMin(3))]],
  ['E', 'E3', '5 × 5 min H w/4 min jg', [timeReps(5, 'I', 5, jogMin(4))]],
];
for (const [col, cell, title, steps] of iTable) {
  add({
    id: `I-${cell}`,
    family: 'I',
    title,
    source: `DRF4 Table 4.3 ${cell}`,
    bracket: I_BRACKETS[col],
    warmup: true,
    steps,
  });
}

// Table 4.4: repetition sessions (recoveries are equal-distance jogs).
const rTable: Array<[keyof typeof R_BRACKETS, string, string, TemplateStep[]]> = [
  ['A', 'A1', '8 × 200 m R w/200 m jg', [distReps(8, 'R', 200, jogM(200))]],
  [
    'A',
    'A4',
    '4 × 300 m R w/300 m jg + 1 × 400 m R',
    [distReps(4, 'R', 300, jogM(300)), work('R', { m: 400 })],
  ],
  ['A', 'A5', '4 × 400 m R w/400 m jg', [distReps(4, 'R', 400, jogM(400))]],
  [
    'B',
    'B1',
    '2 × (6 × 200 m R w/200 m jg) w/400 m jg',
    [distReps(6, 'R', 200, jogM(200)), jogM(400), distReps(6, 'R', 200, jogM(200))],
  ],
  ['B', 'B4', '6 × 400 m R w/400 m jg', [distReps(6, 'R', 400, jogM(400))]],
  [
    'C',
    'C1',
    '2 × (8 × 200 m R w/200 m jg) w/800 m jg',
    [distReps(8, 'R', 200, jogM(200)), jogM(800), distReps(8, 'R', 200, jogM(200))],
  ],
  [
    'C',
    'C4',
    '4 × 400 m R w/400 m jg + 8 × 200 m R w/200 m jg',
    [distReps(4, 'R', 400, jogM(400)), distReps(8, 'R', 200, jogM(200))],
  ],
  ['C', 'C5', '8 × 400 m R w/400 m jg', [distReps(8, 'R', 400, jogM(400))]],
  [
    'D',
    'D1',
    '2 × (10 × 200 m R w/200 m jg) w/800 m jg',
    [distReps(10, 'R', 200, jogM(200)), jogM(800), distReps(10, 'R', 200, jogM(200))],
  ],
  ['D', 'D6', '10 × 400 m R w/400 m jg', [distReps(10, 'R', 400, jogM(400))]],
  ['D', 'D7', '6 × 600 m R w/600 m jg', [distReps(6, 'R', 600, jogM(600))]],
  ['D', 'D12', '5 × 800 m R w/800 m jg', [distReps(5, 'R', 800, jogM(800))]],
];
for (const [col, cell, title, steps] of rTable) {
  add({
    id: `R-${cell}`,
    family: 'R',
    title,
    source: `DRF4 Table 4.4 ${cell}`,
    bracket: R_BRACKETS[col],
    warmup: true,
    steps,
  });
}

// Combination sessions (DRF4 ch. 4). Distances given in miles in the book.
const strides = (repeat: RangeValue, sec: RangeValue, jog: RangeValue): TemplateRepeat =>
  reps(repeat, work('R', { sec }), jogSec(jog));
add({
  id: 'COMBO-ETE',
  family: 'combo',
  title: 'E + T + E: 2 mi E + 3 × 1 mile T w/1 min + 2 mi E',
  source: 'DRF4 ch. 4 (combination workouts: E+T+E)',
  bracket: { minKm: 48, maxKm: 114, openEnded: true },
  warmup: false,
  steps: [eMi(2, 'warmup'), reps(3, work('T', { mi: MILE }), jogMin(1)), eMi(2, 'cooldown')],
});
add({
  id: 'COMBO-TR',
  family: 'combo',
  title: 'T then R finish: 20 min T + 4 × 200 m R w/200 m jg',
  source: 'DRF4 ch. 4 (combination workouts: T then R)',
  bracket: { minKm: 48, maxKm: 114, openEnded: true },
  warmup: true,
  steps: [work('T', { min: 20 }), jogMin(3), distReps(4, 'R', 200, jogM(200))],
});
add({
  id: 'COMBO-RTR',
  family: 'combo',
  type: 'repetition',
  label: 'R',
  title: 'R + T + R: 4 × 200 m R + 2 × 1 mile T w/1 min + 4 × 200 m R',
  source: 'DRF4 ch. 4 (combination workouts: R+T+R)',
  bracket: { minKm: 50, maxKm: 114, openEnded: true },
  warmup: true,
  steps: [
    distReps(4, 'R', 200, jogM(200)),
    reps(2, work('T', { mi: MILE }), jogMin(1)),
    distReps(4, 'R', 200, jogM(200)),
  ],
});
add({
  id: 'COMBO-TLT',
  family: 'combo',
  type: 'long',
  title: 'T-L-T: 2 mi E + 2 × 1 mile T + 30-60 min E + 2 × 1 mile T + 2 mi E',
  source: 'DRF4 ch. 4 (combination workouts: T-L-T)',
  bracket: { minKm: 80, maxKm: 138, openEnded: true },
  warmup: false,
  steps: [
    eMi(2, 'warmup'),
    reps(2, work('T', { mi: MILE }), jogMin(1)),
    e([30, 60]),
    reps(2, work('T', { mi: MILE }), jogMin(1)),
    eMi(2, 'cooldown'),
  ],
});
add({
  id: 'COMBO-MT',
  family: 'combo',
  type: 'tempo',
  label: 'M',
  title: 'M with T surges: 3 mi E + 4 mi M + 1 mi T + 1 mi M + 2 mi E',
  source: 'DRF4 ch. 4 (combination workouts: M with T)',
  bracket: { minKm: 48, maxKm: 114, openEnded: true },
  warmup: false,
  steps: [
    eMi(3, 'warmup'),
    work('M', { roadMi: 4 }),
    work('T', { roadMi: 1 }),
    work('M', { roadMi: 1 }),
    eMi(2, 'cooldown'),
  ],
});
add({
  id: 'COMBO-SPLITM',
  family: 'combo',
  type: 'tempo',
  label: 'M',
  title: 'Split M: 1 mi E + 8 mi M + 1 mi E + 6 mi M + 1 mi E',
  source: 'DRF4 ch. 4 (combination workouts: split M)',
  bracket: { minKm: 114, maxKm: 161, openEnded: true },
  warmup: false,
  steps: [
    eMi(1, 'warmup'),
    work('M', { roadMi: 8 }),
    eMi(1),
    work('M', { roadMi: 6 }),
    eMi(1, 'cooldown'),
  ],
});
add({
  id: 'COMBO-IR',
  family: 'combo',
  type: 'interval',
  label: 'I',
  title: 'I + R: 6 mi E + 5 × 3 min H w/2 min jg + 4 × 1 min R w/2 min jg + 2 mi E',
  source: 'DRF4 ch. 4 (combination workouts: I+R)',
  bracket: { minKm: 64, maxKm: 114, openEnded: true },
  warmup: false,
  steps: [
    eMi(6, 'warmup'),
    timeReps(5, 'I', 3, jogMin(2)),
    reps(4, work('R', { min: 1 }), jogMin(2)),
    eMi(2, 'cooldown'),
  ],
});
add({
  id: 'STRIDES',
  family: 'strides',
  title: 'Easy run + 6-8 × 15-20 s strides w/45-60 s',
  source: 'DRF4 ch. 4 (strides)',
  bracket: { minKm: 0, maxKm: 66, openEnded: true },
  warmup: false,
  steps: [e(20, 'warmup'), strides([6, 8], [15, 20], [45, 60]), e(5, 'cooldown')],
});

/** The library, keyed by id, in catalogue order (M, T, I, R, combinations, strides). */
export const DANIELS_WORKOUTS: Readonly<Record<string, DanielsWorkoutDef>> = Object.freeze(
  Object.fromEntries(defs.map((d) => [d.id, d])),
);

/** Every library id, in catalogue order. */
export const DANIELS_WORKOUT_IDS: readonly string[] = defs.map((d) => d.id);

// ---------------------------------------------------------------------------
// Resolution
// ---------------------------------------------------------------------------

/** Default warm-up: 10 min E + 4 × 20 s strides w/40 s jog. */
const WARMUP: readonly TemplateStep[] = [e(10, 'warmup'), strides(4, 20, 40)];
const COOLDOWN: readonly TemplateStep[] = [e(10, 'cooldown')];

function isRepeatTemplate(step: TemplateStep): step is TemplateRepeat {
  return 'repeat' in step;
}

/** True when `weeklyKm` falls in the bracket (see {@link WorkoutBracket}). */
export function inBracket(bracket: WorkoutBracket, weeklyKm: number): boolean {
  return weeklyKm >= bracket.minKm && (weeklyKm < bracket.maxKm || bracket.openEnded === true);
}

/**
 * Resolve a range: the lower value below the bracket midpoint, else the upper.
 * Daniels' "equal time under stress": a lower-volume runner does fewer reps.
 */
export function resolveRange(value: RangeValue, bracket: WorkoutBracket, weeklyKm: number): number {
  if (typeof value === 'number') return value;
  return weeklyKm < (bracket.minKm + bracket.maxKm) / 2 ? value[0] : value[1];
}

/** Whole-second paces (s/km) for each template pace. */
interface StepPaces {
  E: { fastSecPerKm: number; slowSecPerKm: number };
  M: number;
  T: number;
  I: number;
  R: number;
}

function stepPaces(p: DanielsPaces): StepPaces {
  return {
    E: {
      fastSecPerKm: Math.round(p.easy.fast.secPerKm),
      slowSecPerKm: Math.round(p.easy.slow.secPerKm),
    },
    M: Math.round(p.marathon.secPerKm),
    T: Math.round(p.threshold.secPerKm),
    I: Math.round(p.interval.secPerKm),
    R: Math.round(p.repetition.secPerKm),
  };
}

/** The printed-split key for a rep distance, when Table 5.2 has one. */
function splitKey(
  pace: 'I' | 'R',
  distanceM: number,
): keyof typeof DANIELS_SPLIT_FROM_VDOT | undefined {
  if (pace === 'I') {
    if (distanceM === 1000) return 'i1000';
    if (distanceM === 1200) return 'i1200';
    if (distanceM === METERS_PER_MILE) return 'iMile';
    return undefined;
  }
  if (distanceM === 400) return 'r400';
  if (distanceM === 600) return 'r600';
  if (distanceM === 800) return 'r800';
  return undefined;
}

/**
 * True when a distance rep at I or R pace breaks the bout limit at this VDOT:
 * Table 5.2 leaves the split blank, or the rep at the whole-second step pace
 * would take longer than {@link I_BOUT_LIMIT_SEC} / {@link R_BOUT_LIMIT_SEC}.
 */
export function breaksBoutLimit(pace: 'I' | 'R', distanceM: number, vdot: number): boolean {
  const p = danielsPaces(vdot);
  const key = splitKey(pace, distanceM);
  if (key && p.vdot < DANIELS_SPLIT_FROM_VDOT[key]) return true;
  // The prescribed step uses the whole-second pace, so check that too (the
  // book's 1200 m split at VDOT 46 is 5:00 from the 400 m pace; at the per-km
  // pace it would be 5:01).
  const secPerKm = pace === 'I' ? p.interval.secPerKm : p.repetition.secPerKm;
  const limit = pace === 'I' ? I_BOUT_LIMIT_SEC : R_BOUT_LIMIT_SEC;
  return Math.round((distanceM * Math.round(secPerKm)) / 1000) > limit;
}

function leafDistanceM(leaf: TemplateLeaf, units: Units): number | undefined {
  if (leaf.m !== undefined) return leaf.m;
  if (leaf.mi !== undefined) return leaf.mi * METERS_PER_MILE;
  if (leaf.roadMi !== undefined) {
    return units === 'imperial'
      ? leaf.roadMi * METERS_PER_MILE
      : (Math.round(((leaf.roadMi * METERS_PER_MILE) / 1000) * 2) / 2) * 1000;
  }
  return undefined;
}

function templateLeaves(steps: readonly TemplateStep[]): TemplateLeaf[] {
  return steps.flatMap((s) => (isRepeatTemplate(s) ? [...s.steps] : [s]));
}

/**
 * Whether the library offers `id` at this VDOT: false when one of its R
 * distance reps breaks the R bout limit (e.g. 600 m R below VDOT 56). I reps
 * that break the limit are still offered, switched to the time ("H") version.
 * Throws a `RangeError` for an unknown id.
 */
export function danielsWorkoutOffered(id: string, vdot: number): boolean {
  const def = lookup(id);
  return !templateLeaves(def.steps).some((leaf) => {
    if (leaf.pace !== 'R') return false;
    const d = leafDistanceM(leaf, 'metric');
    return d !== undefined && breaksBoutLimit('R', d, vdot);
  });
}

function lookup(id: string): DanielsWorkoutDef {
  const def = DANIELS_WORKOUTS[id];
  if (!def) throw new RangeError(`danielsWorkout: unknown library id "${id}"`);
  return def;
}

interface ResolveCtx {
  def: DanielsWorkoutDef;
  weeklyKm: number;
  units: Units;
  paces: StepPaces;
  vdot: number;
}

const PACE_INTENSITY: Record<TemplateLeaf['pace'], StepIntensity> = {
  E: 'E',
  M: 'M',
  T: 'T',
  I: 'I',
  R: 'R',
  jog: 'jog',
};

function resolveLeaf(leaf: TemplateLeaf, ctx: ResolveCtx): SimpleStep {
  const { paces, def, weeklyKm, units } = ctx;
  const paceRange =
    leaf.pace === 'E' || leaf.pace === 'jog'
      ? { ...paces.E }
      : { fastSecPerKm: paces[leaf.pace], slowSecPerKm: paces[leaf.pace] };
  const step: SimpleStep = { kind: leaf.kind, intensity: PACE_INTENSITY[leaf.pace], paceRange };
  const distanceM = leafDistanceM(leaf, units);
  if (distanceM !== undefined) {
    if (leaf.pace === 'I' && breaksBoutLimit('I', distanceM, ctx.vdot)) {
      // Too long for an I bout at this VDOT: run the time ("H") version.
      const repSec = (distanceM * paces.I) / 1000;
      const durationSec = Math.min(
        I_BOUT_LIMIT_SEC,
        Math.max(I_BOUT_LIMIT_SEC - 60, Math.floor(repSec / 60) * 60),
      );
      return {
        ...step,
        durationSec,
        note: `H: ${Math.round(distanceM)} m exceeds the I bout limit`,
      };
    }
    return { ...step, distanceM };
  }
  const sec =
    leaf.sec !== undefined
      ? resolveRange(leaf.sec, def.bracket, weeklyKm)
      : resolveRange(leaf.min ?? 0, def.bracket, weeklyKm) * 60;
  return { ...step, durationSec: sec, ...(leaf.hard ? { note: 'H' } : {}) };
}

function resolveSteps(steps: readonly TemplateStep[], ctx: ResolveCtx): WorkoutStep[] {
  return steps.map((s) =>
    isRepeatTemplate(s)
      ? {
          repeat: resolveRange(s.repeat, ctx.def.bracket, ctx.weeklyKm),
          steps: s.steps.map((l) => resolveLeaf(l, ctx)),
        }
      : resolveLeaf(s, ctx),
  );
}

const RATIONALE: Record<DanielsWorkoutFamily, string> = {
  M: 'Marathon-pace running builds race-specific endurance and pace confidence.',
  T: 'Threshold running raises the pace you can hold comfortably hard for about an hour.',
  I: 'Interval (I/H) work stresses aerobic power (VO2max); each bout stays within the bout limit.',
  R: 'Repetitions build speed and economy with full recoveries.',
  combo: 'A combination session works two systems in one outing.',
  strides: 'Strides keep leg speed and form sharp without adding fatigue.',
};

export interface DanielsWorkoutOptions {
  vdot: number;
  /** Current weekly volume (km); resolves rep-count ranges against the bracket midpoint. */
  weeklyKm: number;
  /** Units for the description (road-mile segments resolve per unit system). Default metric. */
  units?: Units;
}

/**
 * Build library session `id` at this VDOT and weekly volume: structured
 * `steps` paced from {@link danielsPaces} (whole s/km; E and jog recoveries use
 * the E range), totals equal `sessionTotals(steps)`, plus `libraryId`,
 * `source`, `vdot` (clamped to the table) and `thresholdSpeedMps`.
 *
 * Throws a `RangeError` for an unknown id, a non-finite or negative
 * `weeklyKm`, a NaN VDOT, or a session that is not offered at this VDOT
 * (see {@link danielsWorkoutOffered}).
 */
export function danielsWorkout(id: string, options: DanielsWorkoutOptions): WorkoutSuggestion {
  const def = lookup(id);
  const { weeklyKm, units = 'metric' } = options;
  if (!Number.isFinite(weeklyKm) || weeklyKm < 0) {
    throw new RangeError(`danielsWorkout: weeklyKm must be >= 0 (got ${weeklyKm})`);
  }
  const p = danielsPaces(options.vdot);
  if (!danielsWorkoutOffered(id, p.vdot)) {
    throw new RangeError(
      `danielsWorkout: ${id} is not offered at VDOT ${p.vdot} (an R rep breaks the bout limit)`,
    );
  }
  const paces = stepPaces(p);
  const ctx: ResolveCtx = { def, weeklyKm, units, paces, vdot: p.vdot };
  const template = def.warmup ? [...WARMUP, ...def.steps, ...COOLDOWN] : def.steps;
  const steps = resolveSteps(template, ctx);
  const mainPace =
    def.label === 'E'
      ? Math.round((paces.E.fastSecPerKm + paces.E.slowSecPerKm) / 2)
      : paces[def.label];
  const base: WorkoutSuggestion = {
    type: def.type,
    label: def.label,
    title: def.title,
    description: describeSteps(steps, units),
    targetPaceSecPerKm: mainPace,
    rationale: RATIONALE[def.family],
    vdot: p.vdot,
    thresholdSpeedMps: thresholdSpeedFromVdot(p.vdot),
    libraryId: def.id,
    source: def.source,
  };
  return withSteps(base, steps);
}

export interface WorkoutsForOptions {
  /** When given, drop sessions not offered at this VDOT (R bout limit). */
  vdot?: number;
}

/**
 * Library ids of `family` eligible at `weeklyKm` (bracket membership, see
 * {@link inBracket}), in catalogue order. With `vdot`, sessions that are not
 * offered at that VDOT are left out.
 */
export function workoutsFor(
  family: DanielsWorkoutFamily,
  weeklyKm: number,
  options: WorkoutsForOptions = {},
): string[] {
  return defs
    .filter((d) => d.family === family && inBracket(d.bracket, weeklyKm))
    .filter((d) => options.vdot === undefined || danielsWorkoutOffered(d.id, options.vdot))
    .map((d) => d.id);
}
