import type { DailyLoad } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { danielsPaces } from '../src/science/daniels';
import { addDays } from '../src/science/dates';
import {
  FUSION_SD_FLOOR,
  FUSION_SD_INEXPERIENCE,
  FUSION_Z,
  fusePredictions,
  INDIVIDUAL_RIEGEL_MAX,
  INDIVIDUAL_RIEGEL_MIN,
  INDIVIDUAL_RIEGEL_PRIOR,
  individualRiegelExponent,
  MARATHON_M,
  marathonTrainingPaceSecPerKm,
  milesPerWeek,
  tandaMarathon,
  trainingVolume,
  vickersModel1,
  vickersModel2,
} from '../src/science/marathon';
import { predictRaceTimeSec, vdotFromEffort } from '../src/science/vdot';

const HALF = 21_097.5;
const hms = (h: number, m: number, s: number) => h * 3600 + m * 60 + s;
/** PLAN-005 fixtures must reproduce within 1 s. */
const within1 = (actual: number, expected: number) =>
  expect(Math.abs(actual - expected)).toBeLessThanOrEqual(1);

describe('PLAN-005 fixtures (within 1 s)', () => {
  it('half 1:45:00: VDOT marathon 3:37:50 (the optimistic bound)', () => {
    within1(predictRaceTimeSec(vdotFromEffort(HALF, hms(1, 45, 0)), MARATHON_M), hms(3, 37, 50));
  });

  it.each([
    [hms(1, 45, 0), 30, hms(3, 54, 10)],
    [hms(1, 45, 0), 50, hms(3, 44, 34)],
    [hms(1, 30, 0), 40, hms(3, 20, 24)],
    [hms(2, 0, 0), 20, hms(4, 29, 41)],
    [hms(1, 15, 0), 70, hms(2, 42, 47)],
  ])('Vickers model 1: half %is at %i mi/week', (t, miles, expected) => {
    within1(vickersModel1(HALF, t, miles), expected);
  });

  it('Vickers model 2: 10k 45:00 + half 1:40:00 at 40 mi/week -> 3:40:24 (order-free)', () => {
    const tenK = { distanceM: 10_000, timeSec: 2700 };
    const half = { distanceM: HALF, timeSec: 6000 };
    within1(vickersModel2(tenK, half, 40), hms(3, 40, 24));
    within1(vickersModel2(half, tenK, 40), hms(3, 40, 24));
  });

  it.each([
    [50, 330, hms(3, 35, 12)],
    [70, 300, hms(3, 16, 0)],
    [100, 270, hms(2, 54, 25)],
  ])('Tanda: K %i km/week, P %i s/km', (k, p, expected) => {
    within1(Number(tandaMarathon(k, p)), expected);
  });
});

describe('individualRiegelExponent', () => {
  it('two races: ln(t2/t1)/ln(d2/d1), shrunk toward 1.08 with weight 2', () => {
    const k = Math.log(6000 / 2700) / Math.log(HALF / 10_000);
    const r = individualRiegelExponent([
      { distanceM: 10_000, timeSec: 2700 },
      { distanceM: HALF, timeSec: 6000 },
    ]);
    expect(r?.n).toBe(2);
    expect(r?.rawExponent).toBeCloseTo(k, 10);
    expect(r?.exponent).toBeCloseTo((2 * k + 2 * INDIVIDUAL_RIEGEL_PRIOR) / 4, 10);
  });

  it('clamps the raw exponent to 1.02-1.20 before shrinking', () => {
    const fast = individualRiegelExponent([
      { distanceM: 5000, timeSec: 1200 },
      { distanceM: 10_000, timeSec: 2300 }, // k < 1
    ]);
    expect(fast?.rawExponent).toBe(INDIVIDUAL_RIEGEL_MIN);
    expect(fast?.exponent).toBeCloseTo((2 * 1.02 + 2 * 1.08) / 4, 10);
    const slow = individualRiegelExponent([
      { distanceM: 5000, timeSec: 1200 },
      { distanceM: 10_000, timeSec: 3000 }, // k ≈ 1.32
    ]);
    expect(slow?.rawExponent).toBe(INDIVIDUAL_RIEGEL_MAX);
    expect(slow?.exponent).toBeCloseTo((2 * 1.2 + 2 * 1.08) / 4, 10);
  });

  it('three races: the least-squares slope, n = 3', () => {
    const r = individualRiegelExponent([
      { distanceM: 5000, timeSec: 1200 },
      { distanceM: 10_000, timeSec: 1200 * 2 ** 1.1 },
      { distanceM: 20_000, timeSec: 1200 * 4 ** 1.1 },
    ]);
    expect(r?.rawExponent).toBeCloseTo(1.1, 10);
    expect(r?.exponent).toBeCloseTo((3 * 1.1 + 2 * 1.08) / 5, 10);
  });

  it('null with fewer than two distinct distances, or races outside 6 months', () => {
    expect(individualRiegelExponent([{ distanceM: 5000, timeSec: 1200 }])).toBeNull();
    expect(
      individualRiegelExponent([
        { distanceM: 5000, timeSec: 1200 },
        { distanceM: 5000, timeSec: 1190 },
      ]),
    ).toBeNull();
    const old = [
      { distanceM: 5000, timeSec: 1200, date: '2026-07-01' },
      { distanceM: 10_000, timeSec: 2500, date: '2025-12-01' },
    ];
    expect(individualRiegelExponent(old, '2026-07-09')).toBeNull();
    expect(individualRiegelExponent(old, '2026-03-01')).toBeNull();
    expect(individualRiegelExponent(old)).not.toBeNull();
  });
});

describe('tandaMarathon suppression', () => {
  it('suppressed outside 30-150 km/week', () => {
    expect(tandaMarathon(29.9, 330)).toBeNull();
    expect(tandaMarathon(150.1, 240)).toBeNull();
    expect(tandaMarathon(30, 300)).not.toBeNull();
  });

  it('suppressed when the result falls outside 2:45-3:40', () => {
    expect(tandaMarathon(40, 400)).toBeNull(); // slower than 3:40
    expect(tandaMarathon(140, 220)).toBeNull(); // faster than 2:45
    expect(tandaMarathon(40, 0)).toBeNull();
  });
});

describe('fusePredictions', () => {
  it('one estimator: its time is the median, the SD floors at 2.5%', () => {
    const r = fusePredictions([{ timeSec: 10_000, relSd: 0.01 }]);
    expect(r).toMatchObject({ medianSec: 10_000, coverage: 0.8, sigma: FUSION_SD_FLOOR });
    expect(r?.lowSec).toBe(Math.round(10_000 * Math.exp(-FUSION_Z * FUSION_SD_FLOOR)));
    expect(r?.highSec).toBe(Math.round(10_000 * Math.exp(FUSION_Z * FUSION_SD_FLOOR)));
  });

  it('log-time inverse-variance mean, inflated for correlation 0.5', () => {
    // Two equal-SD estimators: geometric mean, σ = σ₁·sqrt(3/4).
    const r = fusePredictions([
      { timeSec: 10_000, relSd: 0.04 },
      { timeSec: 12_100, relSd: 0.04 },
    ]);
    expect(r?.medianSec).toBe(11_000);
    expect(r?.sigma).toBeCloseTo(0.04 * Math.sqrt(0.75), 4);
    // The tighter estimator pulls harder.
    const w = fusePredictions([
      { timeSec: 10_000, relSd: 0.03 },
      { timeSec: 12_000, relSd: 0.06 },
    ]);
    expect(w?.medianSec).toBe(Math.round(Math.exp((4 * Math.log(10_000) + Math.log(12_000)) / 5)));
  });

  it('adds the inexperience points after the floor; null without input', () => {
    const r = fusePredictions([{ timeSec: 10_000, relSd: 0.03 }], {
      extraSd: FUSION_SD_INEXPERIENCE,
    });
    expect(r?.sigma).toBe(0.05);
    expect(fusePredictions([])).toBeNull();
    expect(fusePredictions([{ timeSec: 0, relSd: 0.03 }])).toBeNull();
  });
});

describe('trainingVolume', () => {
  const loads = (days: number, km: number, pace: number, end = '2026-07-09'): DailyLoad[] =>
    Array.from({ length: days }, (_, i) => ({
      date: addDays(end, -i),
      tss: 50,
      durationSec: km * pace,
      distanceM: km * 1000,
      method: 'rtss' as const,
      activityIds: [],
    }));

  it('mean weekly km and pace over the 8 weeks ending as-of', () => {
    const v = trainingVolume(loads(70, 10, 300), '2026-07-09');
    expect(v?.weeklyKm).toBeCloseTo(70, 10);
    expect(v?.paceSecPerKm).toBeCloseTo(300, 10);
    expect(v?.from).toBe('2026-05-15');
  });

  it('null when the series has nothing in the window (unknown is not zero)', () => {
    expect(trainingVolume([], '2026-07-09')).toBeNull();
    expect(trainingVolume(loads(7, 10, 300, '2026-01-01'), '2026-07-09')).toBeNull();
  });
});

describe('marathonTrainingPaceSecPerKm', () => {
  const vdot = vdotFromEffort(HALF, hms(1, 45, 0));
  const danielsM = danielsPaces(vdot).marathon.secPerKm;
  const vickers = vickersModel1(HALF, hms(1, 45, 0), milesPerWeek(48));

  it('under 80 km/week: never faster than the Vickers marathon pace', () => {
    const pace = marathonTrainingPaceSecPerKm(vdot, { weeklyKm: 48, vickersMarathonSec: vickers });
    expect(pace).toBe(Math.max(danielsM, vickers / 42.195));
    expect(pace).toBeGreaterThan(danielsM);
  });

  it('Daniels M at 80+ km/week or without a Vickers time', () => {
    expect(marathonTrainingPaceSecPerKm(vdot, { weeklyKm: 80, vickersMarathonSec: vickers })).toBe(
      danielsM,
    );
    expect(marathonTrainingPaceSecPerKm(vdot, { weeklyKm: 48 })).toBe(danielsM);
    expect(marathonTrainingPaceSecPerKm(vdot)).toBe(danielsM);
  });
});
