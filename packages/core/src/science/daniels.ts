/**
 * Jack Daniels' training paces from VDOT (PLAN-001), pinned to *Daniels'
 * Running Formula* 4th ed. ch. 5, Table 5.2 (VDOT 30-85) and Table 5.3
 * (marathon pace below VDOT 30).
 *
 * Everything is computed from the Daniels-Gilbert oxygen-cost curve
 * (`vo2FromVelocity`): a pace is the velocity whose oxygen cost is a fixed
 * fraction of VDOT. The fractions and the small low-VDOT corrections below are
 * the ones that reproduce the printed table (see `test/daniels-paces.test.ts`).
 *
 * This replaces the fixed-fraction `trainingSpeeds` (kept unchanged because the
 * Kotlin port pins its golden output).
 */
import { predictRaceTimeSec, velocityAtPercentVo2 } from './vdot';

/** Lowest VDOT the tables cover (Table 5.3 starts here). */
export const DANIELS_MIN_VDOT = 20;
/** Highest VDOT Table 5.2 covers. */
export const DANIELS_MAX_VDOT = 85;

const METERS_PER_MILE = 1609.344;
const MARATHON_M = 42195;

/** Fraction of VDOT for each pace (E fast end varies with VDOT, see below). */
const T_FRACTION = 0.88;
const I_KM_FRACTION = 0.975;
const I_400_FRACTION = 0.98;
const E_SLOW_FRACTION = 0.63;

/**
 * Low-VDOT M correction in s/km (Table 5.2 sits slower than the pure race
 * prediction for slow marathoners). Linear between the anchors; 0 from VDOT 46.
 */
const M_OFFSET: ReadonlyArray<readonly [number, number]> = [
  [30, 11],
  [31, 11],
  [32, 9],
  [33, 8],
  [34, 7],
  [35, 6],
  [36, 5],
  [37, 5],
  [38, 4],
  [39, 4],
  [40, 2.5],
  [41, 2],
  [42, 2],
  [43, 1.4],
  [44, 1.3],
  [45, 0.9],
  [46, 0],
];

/** Table 5.3 marathon pace (s/km) below VDOT 30: 20 -> 9:34, 25 -> 8:10. */
const M_TABLE_5_3: ReadonlyArray<readonly [number, number]> = [
  [20, 574],
  [25, 490],
];

/**
 * R pace is I-per-400 minus this many seconds per 400 m: 8 up to VDOT 47,
 * 7 at 48-49, 6 from 50. Linear between 47-48 and 49-50 so the pace never
 * gets slower as VDOT rises between table rows.
 */
const R_OFFSET: ReadonlyArray<readonly [number, number]> = [
  [47, 8],
  [48, 7],
  [49, 7],
  [50, 6],
];

/**
 * First VDOT at which the book prints each split. Below it the rep would break
 * the bout limits (an I rep at most ~5 min, an R rep at most ~2 min), so the
 * split is `null` where Table 5.2 leaves it blank.
 */
export const DANIELS_SPLIT_FROM_VDOT = {
  i1000: 37,
  i1200: 46,
  iMile: 66,
  r400: 34,
  r600: 56,
  r800: 77,
} as const;

/** One pace in the three units the tables print. */
export interface PaceSet {
  secPerKm: number;
  secPerMile: number;
  secPer400: number;
}

export interface DanielsSplits {
  /** T splits, whole seconds. */
  threshold: { m400: number; m1000: number; mile: number };
  /** I splits, whole seconds; `null` where the bout limit blanks them. */
  interval: { m400: number; m1000: number | null; m1200: number | null; mile: number | null };
  /** R splits, whole seconds; `null` where the bout limit blanks them. */
  repetition: {
    m200: number;
    m300: number;
    m400: number | null;
    m600: number | null;
    m800: number | null;
  };
}

export interface DanielsPaces {
  /** VDOT the paces were computed for (clamped to 20-85). */
  vdot: number;
  /** True when the input VDOT was outside 20-85 and was clamped. */
  outOfTable: boolean;
  /** Easy pace is a range: `fast` is the quick end, `slow` the gentle end. */
  easy: { fast: PaceSet; slow: PaceSet };
  marathon: PaceSet;
  threshold: PaceSet;
  /** `secPer400` is the 400 m rep pace (slightly quicker than per km). */
  interval: PaceSet;
  repetition: PaceSet;
  splits: DanielsSplits;
}

/**
 * Velocity (m/min) whose Daniels-Gilbert oxygen cost is `vo2` ml/kg/min: the
 * inverse of `vo2FromVelocity`,
 * (-0.182258 + sqrt(0.182258^2 + 4 * 0.000104 * (vo2 + 4.6))) / (2 * 0.000104).
 */
export function velocityAtVo2(vo2: number): number {
  return velocityAtPercentVo2(vo2, 1);
}

/** Linear interpolation over sorted [x, y] anchors, holding the end values. */
function interpolate(anchors: ReadonlyArray<readonly [number, number]>, x: number): number {
  const first = anchors[0] as readonly [number, number];
  const lastAnchor = anchors[anchors.length - 1] as readonly [number, number];
  if (x <= first[0]) return first[1];
  if (x >= lastAnchor[0]) return lastAnchor[1];
  for (let i = 1; i < anchors.length; i++) {
    const [x1, y1] = anchors[i] as readonly [number, number];
    const [x0, y0] = anchors[i - 1] as readonly [number, number];
    if (x <= x1) return y0 + ((y1 - y0) * (x - x0)) / (x1 - x0);
  }
  return lastAnchor[1];
}

/** Round to whole seconds, halves down (Table 5.2 prints R 87/2 as 43). */
function roundHalfDown(x: number): number {
  return Math.ceil(x - 0.5);
}

function fromSecPerKm(secPerKm: number): PaceSet {
  return {
    secPerKm,
    secPerMile: (secPerKm * METERS_PER_MILE) / 1000,
    secPer400: secPerKm * 0.4,
  };
}

/** s/km at the velocity costing `fraction` of VDOT. */
function secPerKmAt(vdot: number, fraction: number): number {
  return 60000 / velocityAtVo2(fraction * vdot);
}

/** Marathon pace (s/km): race prediction plus the low-VDOT offset; Table 5.3 below 30. */
function marathonSecPerKm(vdot: number): number {
  const predicted = (v: number) => predictRaceTimeSec(v, MARATHON_M) / (MARATHON_M / 1000);
  if (vdot >= 30) return predicted(vdot) + interpolate(M_OFFSET, vdot);
  // Table 5.3 anchors at 20 and 25, joined to the Table 5.2 value at 30 so the
  // pace is continuous.
  const at30 = predicted(30) + interpolate(M_OFFSET, 30);
  return interpolate([...M_TABLE_5_3, [30, at30]], vdot);
}

/**
 * Slow end of the easy range. 63 % of VDOT matches Table 5.2 from VDOT 35 up;
 * below that the book's gentle end is a little quicker, so the fraction rises
 * linearly to 0.636 at VDOT 30 and holds there.
 */
function easySlowFraction(vdot: number): number {
  return E_SLOW_FRACTION + 0.0012 * Math.min(5, Math.max(0, 35 - vdot));
}

/**
 * Daniels E/M/T/I/R training paces and rep splits for a VDOT, reproducing
 * Table 5.2 (VDOT 30-85) and Table 5.3 (M below 30). VDOT outside 20-85 is
 * clamped and flagged `outOfTable`. Throws a `RangeError` on NaN.
 */
export function danielsPaces(vdot: number): DanielsPaces {
  if (Number.isNaN(vdot)) throw new RangeError('danielsPaces: VDOT is NaN');
  const v = Math.min(DANIELS_MAX_VDOT, Math.max(DANIELS_MIN_VDOT, vdot));
  const outOfTable = v !== vdot;

  const easyFast = secPerKmAt(v, 0.717 + 0.00028 * v);
  const easySlow = secPerKmAt(v, easySlowFraction(v));
  const marathon = marathonSecPerKm(v);
  const threshold = secPerKmAt(v, T_FRACTION);
  const intervalKm = secPerKmAt(v, I_KM_FRACTION);
  const interval400 = secPerKmAt(v, I_400_FRACTION) * 0.4;
  const rep400 = interval400 - interpolate(R_OFFSET, v);

  const r400 = Math.round(rep400);
  const from = (key: keyof typeof DANIELS_SPLIT_FROM_VDOT, value: number): number | null =>
    v >= DANIELS_SPLIT_FROM_VDOT[key] ? value : null;

  return {
    vdot: v,
    outOfTable,
    easy: { fast: fromSecPerKm(easyFast), slow: fromSecPerKm(easySlow) },
    marathon: fromSecPerKm(marathon),
    threshold: fromSecPerKm(threshold),
    interval: { ...fromSecPerKm(intervalKm), secPer400: interval400 },
    repetition: fromSecPerKm(rep400 * 2.5),
    splits: {
      threshold: {
        m400: Math.round(threshold * 0.4),
        m1000: Math.round(threshold),
        mile: Math.round((threshold * METERS_PER_MILE) / 1000),
      },
      interval: {
        m400: Math.round(interval400),
        m1000: from('i1000', Math.round(intervalKm)),
        // The book's 1200 tracks the 400 rep pace, not the per-km pace.
        m1200: from('i1200', Math.round(interval400 * 3)),
        mile: from('iMile', Math.round((intervalKm * METERS_PER_MILE) / 1000)),
      },
      repetition: {
        m200: roundHalfDown(r400 / 2),
        m300: roundHalfDown(r400 * 0.75),
        m400: from('r400', r400),
        m600: from('r600', roundHalfDown(r400 * 1.5)),
        m800: from('r800', r400 * 2),
      },
    },
  };
}
