import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import {
  ALTITUDE_I_PACE_SEC_PER_KM,
  ALTITUDE_RACE_TABLE,
  ALTITUDE_T_PACE_SEC_PER_KM,
  altitudeRaceAdjustmentSec,
  altitudeTrainingPaceAdjust,
  danielsMarathonHeatFactor,
  detrainingFactor,
  easyDaysAfterRace,
  easyDaysBeforeRace,
  heatAdjustmentPct,
  normalizeVdotForConditions,
  predictRaceTimeSec,
  RETURN_LONG_BLOCKS,
  returnToRunPlan,
  vdotFromEffort,
  weightAdjustedVdot,
} from '../src/science/index';

const KM_PER_MILE = 1.609344;

describe('detrainingFactor: DRF4 Table 9.1', () => {
  // [days, FVDOT-1 (no cross-training), FVDOT-2 (cross-training)]
  const TABLE_9_1: Array<[number, number, number]> = [
    [0, 1, 1],
    [5, 1, 1],
    [6, 0.997, 0.998],
    [7, 0.994, 0.997],
    [10, 0.985, 0.992],
    [14, 0.973, 0.986],
    [21, 0.952, 0.976],
    [28, 0.931, 0.965],
    [35, 0.91, 0.955],
    [42, 0.889, 0.944], // book value; the V.O2 web page's .994 is an erratum
    [49, 0.868, 0.934],
    [56, 0.847, 0.923],
    [63, 0.826, 0.913],
    [70, 0.805, 0.902],
    [72, 0.8, 0.9],
    [100, 0.8, 0.9],
    [365, 0.8, 0.9],
  ];

  it.each(TABLE_9_1)('%i days -> %d / %d (exact)', (days, f1, f2) => {
    expect(detrainingFactor(days)).toBe(f1);
    expect(detrainingFactor(days, { crossTraining: false })).toBe(f1);
    expect(detrainingFactor(days, { crossTraining: true })).toBe(f2);
  });

  it('is monotonically non-increasing in days (both columns)', () => {
    for (const crossTraining of [false, true]) {
      let prev = Number.POSITIVE_INFINITY;
      for (let d = 0; d <= 200; d++) {
        const f = detrainingFactor(d, { crossTraining });
        expect(f).toBeLessThanOrEqual(prev);
        prev = f;
      }
    }
  });

  it('cross-training never loses more than running nothing', () => {
    for (let d = 0; d <= 120; d++) {
      expect(detrainingFactor(d, { crossTraining: true })).toBeGreaterThanOrEqual(
        detrainingFactor(d),
      );
    }
  });

  it('floors fractional days and rejects bad input', () => {
    expect(detrainingFactor(42.9, { crossTraining: true })).toBe(0.944);
    expect(() => detrainingFactor(-1)).toThrow(RangeError);
    expect(() => detrainingFactor(Number.NaN)).toThrow(RangeError);
  });
});

describe('weightAdjustedVdot: DRF4 Figure 9.2', () => {
  it('reproduces the book example 50 * 60 / 63.1 = 47.5', () => {
    expect(weightAdjustedVdot(50, 60, 63.1)).toBeCloseTo(47.5, 1);
  });
  it('rejects non-positive input', () => {
    expect(() => weightAdjustedVdot(50, 0, 60)).toThrow(RangeError);
    expect(() => weightAdjustedVdot(50, 60, -1)).toThrow(RangeError);
    expect(() => weightAdjustedVdot(0, 60, 60)).toThrow(RangeError);
  });
});

describe('returnToRunPlan: DRF4 Table 9.2', () => {
  const split = (days: number) => returnToRunPlan(days, 80).phases.map((p) => p.days);
  const loads = (days: number) => returnToRunPlan(days, 80).phases.map((p) => p.loadFraction);

  it.each([
    [1, [5], [1]],
    [5, [5], [1]],
    [6, [3, 3], [0.5, 0.75]],
    [7, [3, 4], [0.5, 0.75]],
    [28, [14, 14], [0.5, 0.75]],
    [29, [9, 10, 10], [1 / 3, 0.5, 0.75]],
    [56, [18, 19, 19], [1 / 3, 0.5, 0.75]],
    [57, [21, 21, 21, 21, 21], [1 / 3, 0.5, 0.7, 0.85, 1]],
  ])('%i days off -> %j days at %j', (days, expectedSplit, expectedLoads) => {
    expect(split(days)).toEqual(expectedSplit);
    expect(loads(days)).toEqual(expectedLoads);
  });

  it('lasts as long as the break up to 8 weeks, five 3-week blocks beyond', () => {
    for (let d = 6; d <= 56; d++) expect(returnToRunPlan(d, 50).returnDays).toBe(d);
    expect(returnToRunPlan(3, 50).returnDays).toBe(5);
    expect(returnToRunPlan(120, 50).returnDays).toBe(105);
    expect(returnToRunPlan(0, 50)).toMatchObject({ returnDays: 0, phases: [] });
  });

  it('reproduces the book example: 6 weeks off, 60 mi/week, cross-training', () => {
    expect(detrainingFactor(42, { crossTraining: true })).toBe(0.944);
    const plan = returnToRunPlan(42, 60 * KM_PER_MILE);
    expect(plan.phases.map((p) => p.days)).toEqual([14, 14, 14]);
    const miles = plan.phases.map((p) => p.weeklyKm / KM_PER_MILE);
    expect(miles[0]).toBeCloseTo(20, 9);
    expect(miles[1]).toBeCloseTo(30, 9);
    expect(miles[2]).toBeCloseTo(45, 9);
    expect(plan.phases.map((p) => p.quality)).toEqual([[], [], ['strides']]);
  });

  it('per-day fractions follow the phases', () => {
    const plan = returnToRunPlan(6, 50);
    expect(plan.dailyLoadFractions).toEqual([0.5, 0.5, 0.5, 0.75, 0.75, 0.75]);
    expect(plan.phases.map((p) => p.startDay)).toEqual([1, 4]);
  });

  it('caps the long-break blocks at 48/64/97/121/145 km a week', () => {
    const plan = returnToRunPlan(90, 200);
    expect(plan.phases.map((p) => p.weeklyKmCap)).toEqual([48, 64, 97, 121, 145]);
    expect(plan.phases.map((p) => p.weeklyKm)).toEqual([48, 64, 97, 121, 145]);
    expect(plan.phases.map((p) => p.quality)).toEqual(RETURN_LONG_BLOCKS.map((b) => b.quality));
    // Under the caps, the fraction rules.
    const small = returnToRunPlan(90, 60);
    expect(small.phases.map((p) => p.weeklyKm)).toEqual([20, 30, 42, 51, 60]);
  });

  it('load never decreases within a return period', () => {
    for (const d of [1, 6, 17, 28, 29, 44, 56, 57, 200]) {
      const f = returnToRunPlan(d, 70).dailyLoadFractions;
      for (let i = 1; i < f.length; i++) expect(f[i]).toBeGreaterThanOrEqual(f[i - 1]);
    }
  });

  it('rejects bad input', () => {
    expect(() => returnToRunPlan(-1, 50)).toThrow(RangeError);
    expect(() => returnToRunPlan(10, -5)).toThrow(RangeError);
    expect(() => returnToRunPlan(10, Number.NaN)).toThrow(RangeError);
  });
});

describe('easy days around races', () => {
  it.each([
    ['5k', 5000, 2],
    ['10k', 10000, 3],
    ['15k', 15000, 5],
    ['half', 21097.5, 7],
    ['marathon', 42195, 14],
  ])('%s -> %i easy days after', (_label, distanceM, days) => {
    expect(easyDaysAfterRace(distanceM)).toBe(days);
  });

  it('2 easy days before an ordinary race, 3 before an important one', () => {
    expect(easyDaysBeforeRace()).toBe(2);
    expect(easyDaysBeforeRace({ important: true })).toBe(3);
  });

  it('rejects a negative distance', () => {
    expect(() => easyDaysAfterRace(-1)).toThrow(RangeError);
  });
});

describe('altitudeRaceAdjustmentSec: DRF4 Table 6.1', () => {
  // [altitude m, seconds added to a sea-level race of 5 / 10 / 20 / 30 min]
  const TABLE_6_1: Array<[number, number, number, number, number]> = [
    [1000, 1.5, 4.25, 9.75, 15.25],
    [1500, 3.75, 12.5, 30.0, 47.5],
    [2000, 6.0, 21.0, 51.0, 81.0],
    [2250, 7.75, 25.5, 61.0, 96.5],
  ];
  const cells = TABLE_6_1.flatMap(([alt, ...secs]) =>
    [5, 10, 20, 30].map((min, j) => [alt, min, secs[j]] as const),
  );

  it.each(cells)('%i m, %i min -> +%d s (to 0.01 s)', (alt, min, added) => {
    const r = altitudeRaceAdjustmentSec(min * 60, alt);
    expect(Math.abs(r.addedSec - added)).toBeLessThan(0.005);
    expect(r.adjustedSec).toBeCloseTo(min * 60 + added, 2);
    expect(r.outsideSource).toBe(false);
    expect(r.extrapolated).toBe(false);
  });

  it('interpolates bilinearly inside the table', () => {
    // 1750 m, 15 min: rows 1500 (3.75 + 1.75*10 = 21.25) and 2000 (6 + 3*10 = 36) -> 28.625.
    expect(altitudeRaceAdjustmentSec(15 * 60, 1750).addedSec).toBeCloseTo(28.625, 9);
    // 1250 m, 10 min: halfway between 4.25 and 12.5.
    expect(altitudeRaceAdjustmentSec(600, 1250).addedSec).toBeCloseTo(8.375, 9);
  });

  it('is 0 at or below 750 m and rises linearly to the 1000 m row', () => {
    expect(altitudeRaceAdjustmentSec(1200, 0).addedSec).toBe(0);
    expect(altitudeRaceAdjustmentSec(1200, 750).addedSec).toBe(0);
    // 875 m is halfway from 750 to 1000: half of 9.75.
    expect(altitudeRaceAdjustmentSec(1200, 875).addedSec).toBeCloseTo(4.875, 9);
  });

  it('clamps above 2250 m with outsideSource', () => {
    const r = altitudeRaceAdjustmentSec(1200, 3000);
    expect(r.outsideSource).toBe(true);
    expect(r.addedSec).toBeCloseTo(61, 9);
  });

  it('extends linearly beyond 30 min with extrapolated', () => {
    const r = altitudeRaceAdjustmentSec(60 * 60, 2000);
    expect(r.extrapolated).toBe(true);
    expect(r.addedSec).toBeCloseTo(6 + 3 * 55, 9);
  });

  it('scales below 5 min linearly from 0, flagged extrapolated', () => {
    const r = altitudeRaceAdjustmentSec(150, 2000);
    expect(r.extrapolated).toBe(true);
    expect(r.addedSec).toBeCloseTo(3, 9);
  });

  it('does not slow races of 800 m or shorter', () => {
    expect(altitudeRaceAdjustmentSec(120, 2250, { distanceM: 800 }).addedSec).toBe(0);
    expect(altitudeRaceAdjustmentSec(240, 2250, { distanceM: 1500 }).addedSec).toBeGreaterThan(0);
  });

  it('is non-decreasing in altitude and race time', () => {
    for (const min of [3, 5, 12, 30, 45]) {
      let prev = -1;
      for (let alt = 0; alt <= 3000; alt += 50) {
        const a = altitudeRaceAdjustmentSec(min * 60, alt).addedSec;
        expect(a).toBeGreaterThanOrEqual(prev);
        prev = a;
      }
    }
    for (const row of ALTITUDE_RACE_TABLE) {
      let prev = -1;
      for (let s = 60; s <= 4 * 3600; s += 60) {
        const a = altitudeRaceAdjustmentSec(s, row.altitudeM).addedSec;
        expect(a).toBeGreaterThanOrEqual(prev);
        prev = a;
      }
    }
  });

  it('rejects bad input', () => {
    expect(() => altitudeRaceAdjustmentSec(0, 1000)).toThrow(RangeError);
    expect(() => altitudeRaceAdjustmentSec(600, Number.NaN)).toThrow(RangeError);
  });
});

describe('altitudeTrainingPaceAdjust: DRF4 ch. 6', () => {
  const paces = { E: 330, L: 330, M: 290, T: 270, I: 248, R: 230 };

  it('at 2100 m and above: I +3.5 s/400 m, T +9 s/km, the rest unchanged', () => {
    for (const alt of [2100, 2250]) {
      const r = altitudeTrainingPaceAdjust(paces, alt);
      expect(r.scale).toBe(1);
      expect(r.paces).toEqual({ ...paces, T: 279, I: 248 + 8.75 });
      expect(r.outsideSource).toBe(false);
    }
    expect(ALTITUDE_I_PACE_SEC_PER_KM).toBe(8.75);
    expect(ALTITUDE_T_PACE_SEC_PER_KM).toBe(9);
    expect(altitudeTrainingPaceAdjust(paces, 2500).outsideSource).toBe(true);
  });

  it('scales linearly from 0 at 750 m', () => {
    expect(altitudeTrainingPaceAdjust(paces, 500).paces).toEqual(paces);
    expect(altitudeTrainingPaceAdjust(paces, 750).scale).toBe(0);
    const mid = altitudeTrainingPaceAdjust(paces, 1425);
    expect(mid.scale).toBeCloseTo(0.5, 12);
    expect(mid.addedSecPerKm.T).toBeCloseTo(4.5, 12);
  });

  it('keeps only the keys it was given and rejects bad paces', () => {
    expect(altitudeTrainingPaceAdjust({ T: 270 }, 2100).paces).toEqual({ T: 279 });
    expect(() => altitudeTrainingPaceAdjust({ T: 0 }, 2100)).toThrow(RangeError);
  });
});

describe('danielsMarathonHeatFactor: DRF4 Table 6.2 (cross-check only)', () => {
  it('adds 0.278% per °C above 12.8 °C, clamped at 32.2 °C', () => {
    expect(danielsMarathonHeatFactor(10)).toBe(1);
    expect(danielsMarathonHeatFactor(12.8)).toBe(1);
    expect(danielsMarathonHeatFactor(22.8)).toBeCloseTo(1.0278, 12);
    expect(danielsMarathonHeatFactor(40)).toBe(danielsMarathonHeatFactor(32.2));
  });

  it('agrees with the temperature + dew point model within 1% at dew point <= 5 °C (marathon, 5-16 °C)', () => {
    // The two models diverge in warmer dry air (Daniels is temperature-only and
    // more cautious there); this documents where they agree.
    const marathonSec = 3 * 3600;
    for (let dew = -10; dew <= 5; dew += 1) {
      for (let temp = Math.max(dew, 5); temp <= 16; temp += 0.5) {
        const daniels = marathonSec * danielsMarathonHeatFactor(temp);
        const pct = heatAdjustmentPct(temp, dew).pct ?? 0;
        const stride = marathonSec * (1 + pct / 100);
        expect(Math.abs(daniels / stride - 1)).toBeLessThan(0.01);
      }
    }
  });

  it('no production code path calls it (so nothing applies both heat models)', () => {
    const srcDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../src');
    const callers: string[] = [];
    const walk = (dir: string) => {
      for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
        const p = path.join(dir, e.name);
        if (e.isDirectory()) walk(p);
        else if (e.name.endsWith('.ts')) {
          const text = fs.readFileSync(p, 'utf8');
          const calls = text.match(/danielsMarathonHeatFactor\(/g)?.length ?? 0;
          const defs = text.match(/function danielsMarathonHeatFactor\(/g)?.length ?? 0;
          if (calls > defs) callers.push(path.relative(srcDir, p));
        }
      }
    };
    walk(srcDir);
    expect(callers).toEqual([]);
  });
});

describe('normalizeVdotForConditions: DRF4 ch. 5', () => {
  it('returns raw unchanged and normalized = raw with no conditions', () => {
    expect(normalizeVdotForConditions(50)).toEqual({ raw: 50, normalized: 50, adjustments: [] });
  });

  it('removes the Table 6.1 altitude cost and keeps the raw value', () => {
    const r = normalizeVdotForConditions(50, { altitudeM: 2000, distanceM: 5000 });
    expect(r.raw).toBe(50);
    expect(r.normalized).toBeGreaterThan(50);
    const [alt] = r.adjustments;
    expect(alt).toMatchObject({ kind: 'altitude', applied: true });
    // The altitude-free time plus the table's added seconds reproduces the raced time.
    const raced = predictRaceTimeSec(50, 5000);
    const sea = raced - alt.addedSec;
    expect(altitudeRaceAdjustmentSec(sea, 2000).addedSec).toBeCloseTo(alt.addedSec, 6);
    expect(vdotFromEffort(5000, sea)).toBeCloseTo(r.normalized, 9);
  });

  it('no altitude cost below 750 m or for an 800 m race', () => {
    const low = normalizeVdotForConditions(50, { altitudeM: 500 });
    expect(low.normalized).toBe(50);
    expect(low.adjustments[0]).toMatchObject({ kind: 'altitude', applied: false, addedSec: 0 });
    expect(normalizeVdotForConditions(50, { altitudeM: 2000, distanceM: 800 }).normalized).toBe(50);
  });

  it('applies heat only with both temperature and dew point (Stride model)', () => {
    const tempOnly = normalizeVdotForConditions(50, { tempC: 30 });
    expect(tempOnly.normalized).toBe(50);
    expect(tempOnly.adjustments).toEqual([
      expect.objectContaining({ kind: 'heat', applied: false, addedSec: 0 }),
    ]);
    const hot = normalizeVdotForConditions(50, { tempC: 30, dewPointC: 20, distanceM: 42195 });
    expect(hot.normalized).toBeGreaterThan(50);
    expect(hot.adjustments[0]).toMatchObject({ kind: 'heat', applied: true });
    const tooHot = normalizeVdotForConditions(50, { tempC: 40, dewPointC: 30 });
    expect(tooHot.normalized).toBe(50);
    expect(tooHot.adjustments[0]).toMatchObject({ applied: false, outsideSource: true });
  });

  it('combines altitude and heat, each removing its own cost', () => {
    const both = normalizeVdotForConditions(45, { altitudeM: 1800, tempC: 28, dewPointC: 18 });
    const alt = normalizeVdotForConditions(45, { altitudeM: 1800 });
    expect(both.normalized).toBeGreaterThan(alt.normalized);
    expect(both.adjustments.map((a) => a.kind)).toEqual(['altitude', 'heat']);
  });

  it('rejects bad input', () => {
    expect(() => normalizeVdotForConditions(0)).toThrow(RangeError);
    expect(() => normalizeVdotForConditions(50, { distanceM: -1 })).toThrow(RangeError);
  });
});
