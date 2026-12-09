import { describe, expect, it } from 'vitest';
import {
  DANIELS_SPLIT_FROM_VDOT,
  type DanielsPaces,
  danielsPaces,
  predictRaceTimeSec,
  trainingSpeeds,
  velocityAtVo2,
  vo2FromVelocity,
} from '../src/index';

/**
 * PLAN-001: Daniels training paces pinned to Daniels' Running Formula (4th ed.)
 * Table 5.2. Fixture rows are metric splits as printed: "m:ss" or seconds.
 */

/** "4:56" -> 296, "93" -> 93, "–" -> null. */
function sec(s: string): number | null {
  if (s === '–') return null;
  const parts = s.split(':').map(Number);
  return parts.length === 2
    ? (parts[0] as number) * 60 + (parts[1] as number)
    : (parts[0] as number);
}

// VDOT | E /km | M /km | T 400 | T /km | I 400 | I /km | R 200 | R 400
const TABLE_5_2 = `
30 | 7:27–8:14 | 7:03 | 2:33 | 6:24 | 2:22 | – | 67 | –
35 | 6:36–7:21 | 6:10 | 2:16 | 5:40 | 2:05 | – | 58 | 1:57
40 | 5:56–6:38 | 5:29 | 2:02 | 5:06 | 1:52 | 4:42 | 52 | 1:44
45 | 5:23–6:03 | 4:57 | 1:51 | 4:38 | 1:42 | 4:16 | 47 | 94
50 | 4:56–5:34 | 4:31 | 1:41 | 4:15 | 93 | 3:55 | 43 | 87
51 | 4:52–5:29 | 4:27 | 1:40 | 4:11 | 92 | 3:51 | 43 | 86
55 | 4:34–5:10 | 4:10 | 94 | 3:56 | 87 | 3:37 | 40 | 81
60 | 4:15–4:49 | 3:52 | 88 | 3:40 | 81 | 3:23 | 37 | 75
65 | 3:59–4:31 | 3:37 | 82 | 3:26 | 76 | 3:10 | 35 | 70
70 | 3:44–4:15 | 3:24 | 77 | 3:14 | 71 | 2:59 | 32 | 65
75 | 3:32–4:01 | 3:12 | 74 | 3:04 | 67 | 2:49 | 30 | 61
80 | 3:21–3:49 | 3:01 | 70 | 2:54 | 64 | 2:41 | 29 | 58
85 | 3:11–3:38 | 2:52 | 66 | 2:46 | 61 | 2:33 | 27 | 55
`
  .trim()
  .split('\n')
  .map((line) => {
    const [vdot, e, m, t400, tKm, i400, iKm, r200, r400] = line.split('|').map((c) => c.trim()) as [
      string,
      string,
      string,
      string,
      string,
      string,
      string,
      string,
      string,
    ];
    const [eFast, eSlow] = e.split('–') as [string, string];
    return {
      vdot: Number(vdot),
      eFast: sec(eFast) as number,
      eSlow: sec(eSlow) as number,
      m: sec(m) as number,
      t400: sec(t400) as number,
      tKm: sec(tKm) as number,
      i400: sec(i400) as number,
      iKm: sec(iKm),
      r200: sec(r200) as number,
      r400: sec(r400),
    };
  });

/** Tolerances from the issue: T and I ±1 s (per km and per 400), E ±2 s/km, M ±1 s/km. */
const TOL = { T: 1, I: 1, E: 2, M: 1, R: 1 } as const;

function within(actual: number, expected: number, tol: number, what: string): void {
  expect(
    Math.abs(actual - expected),
    `${what}: got ${actual}, book ${expected}`,
  ).toBeLessThanOrEqual(tol);
}

/** Book R offset at an integer VDOT. */
const rOffset = (vdot: number) => (vdot >= 50 ? 6 : vdot >= 48 ? 7 : 8);

describe('velocityAtVo2', () => {
  it('inverts vo2FromVelocity', () => {
    for (const vo2 of [10, 25.5, 44, 72.3]) {
      expect(vo2FromVelocity(velocityAtVo2(vo2))).toBeCloseTo(vo2, 9);
    }
  });

  it('matches the closed form in the issue', () => {
    const x = 0.88 * 50;
    const closed =
      (-0.182258 + Math.sqrt(0.182258 ** 2 + 4 * 0.000104 * (x + 4.6))) / (2 * 0.000104);
    expect(velocityAtVo2(x)).toBeCloseTo(closed, 9);
  });
});

describe('danielsPaces vs Table 5.2', () => {
  it.each(TABLE_5_2)('VDOT $vdot', (row) => {
    const p = danielsPaces(row.vdot);
    const v = row.vdot;
    expect(p.vdot).toBe(v);
    expect(p.outOfTable).toBe(false);

    within(p.easy.fast.secPerKm, row.eFast, TOL.E, `E fast @${v}`);
    within(p.easy.slow.secPerKm, row.eSlow, TOL.E, `E slow @${v}`);
    within(p.marathon.secPerKm, row.m, TOL.M, `M @${v}`);

    within(p.threshold.secPerKm, row.tKm, TOL.T, `T /km @${v}`);
    within(p.splits.threshold.m1000, row.tKm, TOL.T, `T 1000 @${v}`);
    within(p.splits.threshold.m400, row.t400, TOL.T, `T 400 @${v}`);

    within(p.interval.secPer400, row.i400, TOL.I, `I /400 @${v}`);
    within(p.splits.interval.m400, row.i400, TOL.I, `I 400 @${v}`);
    if (row.iKm === null) {
      expect(p.splits.interval.m1000).toBeNull();
    } else {
      within(p.interval.secPerKm, row.iKm, TOL.I, `I /km @${v}`);
      within(p.splits.interval.m1000 as number, row.iKm, TOL.I, `I 1000 @${v}`);
    }

    // R: the book's I 400 minus the offset; our I 400 is within ±1 s of the book's.
    within(p.splits.repetition.m200, row.r200, TOL.R, `R 200 @${v}`);
    if (row.r400 === null) {
      expect(p.splits.repetition.m400).toBeNull();
    } else {
      within(p.splits.repetition.m400 as number, row.r400, TOL.R, `R 400 @${v}`);
    }
  });

  it('applies the R offset rule exactly at every integer VDOT 30-85', () => {
    for (let v = 30; v <= 85; v++) {
      const s = danielsPaces(v).splits;
      const r400 = s.interval.m400 - rOffset(v);
      if (v >= DANIELS_SPLIT_FROM_VDOT.r400) expect(s.repetition.m400).toBe(r400);
      // Whole seconds, halves rounded down as the book prints them (87/2 -> 43).
      expect(s.repetition.m200).toBe(Math.ceil(r400 / 2 - 0.5));
      expect(s.repetition.m300).toBe(Math.ceil(r400 * 0.75 - 0.5));
      if (v >= DANIELS_SPLIT_FROM_VDOT.r600)
        expect(s.repetition.m600).toBe(Math.ceil(r400 * 1.5 - 0.5));
      if (v >= DANIELS_SPLIT_FROM_VDOT.r800) expect(s.repetition.m800).toBe(r400 * 2);
    }
  });

  it('reproduces the VDOT 51 worked example (E 4:52–5:29, M 4:27, T 4:11, I 3:51, R 86/400)', () => {
    const p = danielsPaces(51);
    within(p.easy.fast.secPerKm, 292, TOL.E, 'E fast');
    within(p.easy.slow.secPerKm, 329, TOL.E, 'E slow');
    within(p.marathon.secPerKm, 267, TOL.M, 'M');
    within(p.threshold.secPerKm, 251, TOL.T, 'T');
    within(p.interval.secPerKm, 231, TOL.I, 'I');
    expect(p.splits.repetition.m400).toBe(86);
  });

  it('matches the per-mile paces and longer splits the book prints', () => {
    const p50 = danielsPaces(50);
    const mile = 1.609344;
    within(p50.easy.fast.secPerMile, sec('7:57') as number, TOL.E * mile, 'E fast /mi @50');
    within(p50.easy.slow.secPerMile, sec('8:58') as number, TOL.E * mile, 'E slow /mi @50');
    within(p50.marathon.secPerMile, sec('7:17') as number, TOL.M * mile, 'M /mi @50');
    within(p50.threshold.secPerMile, sec('6:50') as number, TOL.T * mile, 'T /mi @50');
    within(p50.splits.threshold.mile, sec('6:50') as number, TOL.T * mile, 'T mile @50');
    within(p50.splits.interval.m1200 as number, sec('4:40') as number, TOL.I, 'I 1200 @50');
    within(
      danielsPaces(60).splits.interval.m1200 as number,
      sec('4:03') as number,
      TOL.I,
      'I 1200 @60',
    );
    expect(danielsPaces(60).splits.repetition.m600).toBe(sec('1:52'));
  });

  it('keeps the units consistent', () => {
    const p = danielsPaces(57.3);
    for (const set of [p.easy.fast, p.easy.slow, p.marathon, p.threshold, p.repetition]) {
      expect(set.secPerMile).toBeCloseTo(set.secPerKm * 1.609344, 9);
      expect(set.secPer400).toBeCloseTo(set.secPerKm * 0.4, 9);
    }
    // I per 400 is the (quicker) 400 m rep pace, not per-km pace / 2.5.
    expect(p.interval.secPer400).toBeLessThan(p.interval.secPerKm * 0.4);
    expect(p.interval.secPerMile).toBeCloseTo(p.interval.secPerKm * 1.609344, 9);
  });
});

describe('bout-limit blanks', () => {
  const cases: Array<[keyof typeof DANIELS_SPLIT_FROM_VDOT, number, (p: DanielsPaces) => unknown]> =
    [
      ['i1000', 37, (p) => p.splits.interval.m1000],
      ['i1200', 46, (p) => p.splits.interval.m1200],
      ['iMile', 66, (p) => p.splits.interval.mile],
      ['r400', 34, (p) => p.splits.repetition.m400],
      ['r600', 56, (p) => p.splits.repetition.m600],
      ['r800', 77, (p) => p.splits.repetition.m800],
    ];

  it.each(cases)('%s first printed at VDOT %i', (key, from, get) => {
    expect(DANIELS_SPLIT_FROM_VDOT[key]).toBe(from);
    expect(get(danielsPaces(from - 1))).toBeNull();
    expect(get(danielsPaces(from - 0.5))).toBeNull();
    expect(typeof get(danielsPaces(from))).toBe('number');
    expect(typeof get(danielsPaces(85))).toBe('number');
  });

  it('a printed split respects the bout limit (I ≲ 5 min, R ≲ 2 min)', () => {
    for (let v = 20; v <= 85; v += 0.5) {
      const s = danielsPaces(v).splits;
      for (const x of [s.interval.m1000, s.interval.m1200])
        if (x !== null) expect(x).toBeLessThanOrEqual(300);
      for (const x of [s.repetition.m400, s.repetition.m600, s.repetition.m800])
        if (x !== null) expect(x).toBeLessThanOrEqual(120);
    }
  });

  it('never blanks T splits, I 400 or R 200/300', () => {
    const s = danielsPaces(20).splits;
    for (const x of [
      s.threshold.m400,
      s.threshold.m1000,
      s.threshold.mile,
      s.interval.m400,
      s.repetition.m200,
      s.repetition.m300,
    ]) {
      expect(typeof x).toBe('number');
    }
  });
});

describe('marathon pace at low VDOT', () => {
  const predictedM = (v: number) => predictRaceTimeSec(v, 42195) / 42.195;

  it.each([
    [20, 574],
    [25, 490],
    [30, 423],
  ])('Table 5.3 / 5.2 at VDOT %i -> %i s/km', (vdot, m) => {
    within(danielsPaces(vdot).marathon.secPerKm, m, TOL.M, `M @${vdot}`);
  });

  it.each([
    [30, 11],
    [35, 6],
    [40, 2.5],
    [45, 0.9],
    [46, 0],
    [60, 0],
  ])('VDOT %i adds the %d s/km low-VDOT offset to the race prediction', (vdot, offset) => {
    expect(danielsPaces(vdot).marathon.secPerKm).toBeCloseTo(predictedM(vdot) + offset, 9);
  });

  it('interpolates the offset linearly between table rows', () => {
    // 40 -> 2.5, 41 -> 2
    expect(danielsPaces(40.5).marathon.secPerKm).toBeCloseTo(predictedM(40.5) + 2.25, 9);
  });

  it('is continuous across VDOT 30', () => {
    const below = danielsPaces(29.999).marathon.secPerKm;
    const at = danielsPaces(30).marathon.secPerKm;
    expect(Math.abs(below - at)).toBeLessThan(0.05);
  });
});

describe('range handling', () => {
  it.each([
    [10, 20],
    [19.9, 20],
    [90, 85],
    [Number.POSITIVE_INFINITY, 85],
    [Number.NEGATIVE_INFINITY, 20],
  ])('clamps VDOT %d to %i and flags outOfTable', (input, clamped) => {
    const p = danielsPaces(input);
    expect(p.vdot).toBe(clamped);
    expect(p.outOfTable).toBe(true);
    expect(p).toEqual({ ...danielsPaces(clamped), outOfTable: true });
  });

  it.each([20, 85, 52.7])('VDOT %d is in the table', (v) => {
    expect(danielsPaces(v).outOfTable).toBe(false);
  });

  it('rejects NaN', () => {
    expect(() => danielsPaces(Number.NaN)).toThrow(RangeError);
  });
});

describe('monotonicity: higher VDOT -> every pace faster', () => {
  const paces = (p: DanielsPaces): Record<string, number> => ({
    eFast: p.easy.fast.secPerKm,
    eSlow: p.easy.slow.secPerKm,
    m: p.marathon.secPerKm,
    t: p.threshold.secPerKm,
    iKm: p.interval.secPerKm,
    i400: p.interval.secPer400,
    r: p.repetition.secPer400,
  });
  const splits = (p: DanielsPaces): Record<string, number | null> => ({
    ...Object.fromEntries(Object.entries(p.splits.threshold).map(([k, x]) => [`T${k}`, x])),
    ...Object.fromEntries(Object.entries(p.splits.interval).map(([k, x]) => [`I${k}`, x])),
    ...Object.fromEntries(Object.entries(p.splits.repetition).map(([k, x]) => [`R${k}`, x])),
  });

  it('for VDOT 20-85 in 0.5 steps', () => {
    for (let v = 20.5; v <= 85; v += 0.5) {
      const prev = danielsPaces(v - 0.5);
      const cur = danielsPaces(v);
      const a = paces(prev);
      const b = paces(cur);
      for (const k of Object.keys(b)) {
        expect(b[k] as number, `${k} @${v}`).toBeLessThan(a[k] as number);
      }
      // Splits are whole seconds, so they may tie but never get slower.
      const sa = splits(prev);
      const sb = splits(cur);
      for (const k of Object.keys(sb)) {
        if (sa[k] !== null && sb[k] !== null) {
          expect(sb[k] as number, `${k} @${v}`).toBeLessThanOrEqual(sa[k] as number);
        }
        if (sa[k] !== null) expect(sb[k], `${k} reappears blank @${v}`).not.toBeNull();
      }
      // Easy range stays a range, slowest to fastest: E > M > T > I > R.
      expect(b.eSlow).toBeGreaterThan(b.eFast as number);
      expect(b.eFast).toBeGreaterThan(b.m as number);
      expect(b.m).toBeGreaterThan(b.t as number);
      expect(b.t).toBeGreaterThan(b.iKm as number);
      expect((b.i400 as number) * 2.5).toBeGreaterThan((b.r as number) * 2.5);
    }
  });
});

describe('trainingSpeeds (deprecated) is unchanged', () => {
  it('still uses fixed 70/84/88/98/110 % fractions', () => {
    const s = trainingSpeeds(50);
    expect(s.E).toBeCloseTo(velocityAtVo2(0.7 * 50) / 60, 12);
    expect(s.M).toBeCloseTo(velocityAtVo2(0.84 * 50) / 60, 12);
    expect(s.T).toBeCloseTo(velocityAtVo2(0.88 * 50) / 60, 12);
    expect(s.I).toBeCloseTo(velocityAtVo2(0.98 * 50) / 60, 12);
    expect(s.R).toBeCloseTo(velocityAtVo2(1.1 * 50) / 60, 12);
  });
});
