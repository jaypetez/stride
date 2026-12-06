import { CoachContext as CoachContextSchema, HeatAdjustment } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  applyHeatToWorkout,
  buildCoachContext,
  detectRedFlags,
  formatContext,
  HEAT_EASY_FALLBACK_MIN,
  makeSession,
  suggestNextWorkout,
  validateNextWorkoutHeat,
} from '../src/coach/index';
import { DEMO_PROFILE, demoActivity, demoHistory } from '../src/fixtures';
import {
  celsiusToFahrenheit,
  HEAT_BANDS,
  heatAdjustmentPct,
  heatAdjustPace,
  heatConditionsError,
} from '../src/science/index';

/** °F -> °C, so a test can hit an exact °F sum with temp == dew point. */
const fToC = (f: number): number => ((f - 32) * 5) / 9;
/** Conditions whose temperature + dew point sum to `sumF` exactly (both halves equal). */
const atSum = (sumF: number) => heatAdjustmentPct(fToC(sumF / 2), fToC(sumF / 2));

describe('heatAdjustmentPct: the temperature + dew point table', () => {
  it('sums temperature and dew point in °F', () => {
    expect(celsiusToFahrenheit(0)).toBe(32);
    expect(celsiusToFahrenheit(100)).toBe(212);
    // 30 °C = 86 °F, 20 °C = 68 °F -> 154 °F.
    expect(heatAdjustmentPct(30, 20).sumF).toBe(154);
  });

  it.each([
    [60, 0],
    [100, 0],
    [105, 0.3], // 0.25 -> toFixed(1) "0.3"
    [110, 0.5],
    [115, 0.8],
    [120, 1],
    [130, 2],
    [140, 3],
    [150, 4.5],
    [155, 5.3],
    [160, 6],
    [165, 7],
    [170, 8],
    [175, 9],
    [180, 10],
  ])('band edge/midpoint: sum %d °F -> %d%%', (sumF, pct) => {
    const adj = atSum(sumF);
    expect(adj.sumF).toBe(sumF);
    expect(adj.notRecommended).toBe(false);
    expect(adj.pct).toBe(pct);
  });

  it('is 0% at or below 100 °F and only starts rising just above it', () => {
    expect(atSum(100).pct).toBe(0);
    expect(atSum(101).pct).toBeGreaterThan(0);
  });

  it('above 180 °F returns notRecommended with no percentage', () => {
    const adj = atSum(180.2);
    expect(adj).toMatchObject({ notRecommended: true, pct: null });
    expect(atSum(200)).toMatchObject({ notRecommended: true, pct: null });
    // 180 exactly is still the top band (10%).
    expect(atSum(180)).toMatchObject({ notRecommended: false, pct: 10 });
  });

  it('matches the documented band table exactly at every edge', () => {
    for (const [sumF, pct] of HEAT_BANDS) expect(atSum(sumF).pct).toBe(pct);
  });

  it('is monotonic (non-decreasing) in temperature for every dew point', () => {
    const rank = (t: number, d: number) => {
      const a = heatAdjustmentPct(t, d);
      return a.notRecommended ? Number.POSITIVE_INFINITY : (a.pct as number);
    };
    for (let d = -10; d <= 35; d += 1) {
      let prev = -1;
      for (let t = d; t <= 50; t += 0.5) {
        const r = rank(t, d);
        expect(r).toBeGreaterThanOrEqual(prev);
        prev = r;
      }
    }
  });

  it('is monotonic (non-decreasing) in dew point for every temperature', () => {
    const rank = (t: number, d: number) => {
      const a = heatAdjustmentPct(t, d);
      return a.notRecommended ? Number.POSITIVE_INFINITY : (a.pct as number);
    };
    for (let t = 0; t <= 50; t += 1) {
      let prev = -1;
      for (let d = -20; d <= t; d += 0.5) {
        const r = rank(t, d);
        expect(r).toBeGreaterThanOrEqual(prev);
        prev = r;
      }
    }
  });

  it('output parses against the schema', () => {
    expect(() => HeatAdjustment.parse(heatAdjustmentPct(28, 22))).not.toThrow();
    expect(() => HeatAdjustment.parse(heatAdjustmentPct(40, 30))).not.toThrow();
  });
});

describe('heat input validation', () => {
  it('rejects a dew point above the temperature', () => {
    expect(heatConditionsError(20, 21)).toMatch(/Dew point cannot be higher/);
    expect(() => heatAdjustmentPct(20, 21)).toThrow(RangeError);
    // Equal (100% humidity) is fine.
    expect(heatConditionsError(20, 20)).toBeNull();
  });

  it('rejects non-finite and out-of-range values', () => {
    expect(heatConditionsError(Number.NaN, 10)).toMatch(/Temperature/);
    expect(heatConditionsError(61, 10)).toMatch(/Temperature/);
    expect(heatConditionsError(-51, -55)).toMatch(/Temperature/);
    expect(heatConditionsError(20, Number.NaN)).toMatch(/Dew point/);
    expect(heatConditionsError(-40, -61)).toMatch(/Dew point/);
  });

  it('heatAdjustPace rejects a non-positive pace', () => {
    expect(() => heatAdjustPace(0, 25, 15)).toThrow(RangeError);
    expect(() => heatAdjustPace(Number.NaN, 25, 15)).toThrow(RangeError);
  });
});

describe('heatAdjustPace', () => {
  it('slows the pace by the percentage, rounded to whole seconds', () => {
    // 30/20 °C -> 154 °F -> 4.5 + 0.4*1.5 = 5.1%.
    const out = heatAdjustPace(300, 30, 20);
    expect(out.pct).toBe(5.1);
    expect(out.paceSecPerKm).toBe(Math.round(300 * 1.051));
  });

  it('leaves the pace unchanged in cool conditions', () => {
    expect(heatAdjustPace(300, 10, 5)).toMatchObject({ pct: 0, paceSecPerKm: 300 });
  });

  it('returns no pace when hard running is not recommended', () => {
    expect(heatAdjustPace(300, 40, 30)).toMatchObject({
      notRecommended: true,
      pct: null,
      paceSecPerKm: null,
    });
  });
});

describe('applyHeatToWorkout + heat guardrail', () => {
  const T = 3.33;
  const warm = heatAdjustmentPct(30, 20); // 5.1%
  const tooHot = heatAdjustmentPct(40, 30); // 194 °F

  it('without conditions the workout is unchanged', () => {
    const s = makeSession('threshold', 50, T);
    expect(applyHeatToWorkout(s, undefined)).toBe(s);
  });

  it('slows the pace, re-derives the distance and records the % applied', () => {
    const s = makeSession('threshold', 50, T);
    const out = applyHeatToWorkout(s, warm);
    const base = s.targetPaceSecPerKm as number;
    expect(out.targetPaceSecPerKm).toBe(Math.round(base * 1.051));
    expect(out.targetDistanceM).toBe(
      Math.round(((s.targetDurationSec as number) * 1000) / (out.targetPaceSecPerKm as number)),
    );
    expect(out.targetDistanceM).toBeLessThan(s.targetDistanceM as number);
    expect(out.targetDurationSec).toBe(s.targetDurationSec);
    expect(out.targetTss).toBe(s.targetTss);
    expect(out.heat).toMatchObject({ pct: 5.1, basePaceSecPerKm: base, notRecommended: false });
  });

  it.each(['tempo', 'threshold', 'interval', 'repetition', 'race', 'long'] as const)(
    'too hot: a %s session becomes a short easy run with no pace (guardrail)',
    (type) => {
      const s = makeSession(type, 60, T);
      expect(validateNextWorkoutHeat(s, tooHot).map((v) => v.rule)).toEqual([
        'heat-not-recommended-no-hard',
        'heat-not-recommended-no-pace',
      ]);
      const out = applyHeatToWorkout(s, tooHot);
      expect(out.type).toBe('easy');
      expect(out.targetDurationSec).toBe(HEAT_EASY_FALLBACK_MIN * 60);
      expect(out.targetPaceSecPerKm).toBeUndefined();
      expect(out.targetDistanceM).toBeUndefined();
      expect(out.heat?.notRecommended).toBe(true);
      expect(validateNextWorkoutHeat(out, tooHot)).toEqual([]);
    },
  );

  it.each(['easy', 'recovery', 'rest', 'cross_training'] as const)(
    'too hot: a %s session is always allowed after applying heat (guardrail)',
    (type) => {
      const s = makeSession(type, 40, T);
      const out = applyHeatToWorkout(s, tooHot);
      expect(out.type).toBe(type);
      expect(out.targetPaceSecPerKm).toBeUndefined();
      expect(validateNextWorkoutHeat(out, tooHot)).toEqual([]);
    },
  );

  it('edge cases: a run with no pace or no duration target', () => {
    const noPace = { ...makeSession('easy', 40, T), targetPaceSecPerKm: undefined };
    expect(applyHeatToWorkout(noPace, warm)).toMatchObject({ heat: { pct: 5.1 } });
    expect(applyHeatToWorkout(noPace, warm).heat?.basePaceSecPerKm).toBeUndefined();
    const hotNoPace = applyHeatToWorkout(noPace, tooHot);
    expect(hotNoPace.heat?.basePaceSecPerKm).toBeUndefined();
    expect(hotNoPace.targetPaceSecPerKm).toBeUndefined();
    const noDuration = { ...makeSession('easy', 40, T), targetDurationSec: undefined };
    const out = applyHeatToWorkout(noDuration, warm);
    expect(out.targetPaceSecPerKm).toBeGreaterThan(noDuration.targetPaceSecPerKm as number);
    expect(out.targetDistanceM).toBe(noDuration.targetDistanceM);
  });

  it('the guardrail allows anything when heat is fine', () => {
    expect(validateNextWorkoutHeat(makeSession('interval', 50, T), warm)).toEqual([]);
    expect(validateNextWorkoutHeat(makeSession('interval', 50, T), undefined)).toEqual([]);
  });
});

describe('safety layer + coach wiring', () => {
  it('detectRedFlags raises a heat warning only when not recommended', () => {
    const hot = detectRedFlags({ heat: heatAdjustmentPct(40, 30) });
    expect(hot).toHaveLength(1);
    expect(hot[0]).toMatchObject({ severity: 'warning', source: 'heat' });
    expect(hot[0].message).toMatch(/Heat warning/);
    expect(detectRedFlags({ heat: heatAdjustmentPct(30, 20) })).toEqual([]);
  });

  it('buildCoachContext computes heat from the conditions and the prompt carries only numbers', () => {
    const context = buildCoachContext({
      activities: [...demoHistory(), demoActivity()],
      profile: DEMO_PROFILE,
      asOfDate: '2026-07-09T00:00:00Z',
      conditions: { tempC: 30, dewPointC: 20 },
    });
    expect(context.heat).toMatchObject({ sumF: 154, pct: 5.1, notRecommended: false });
    expect(() => CoachContextSchema.parse(context)).not.toThrow();
    expect(formatContext(context)).toContain('Target paces are slowed by 5.1% for the heat.');
  });

  it('suggestNextWorkout applies the heat adjustment and flags extreme heat', async () => {
    const base = {
      activities: [...demoHistory(), demoActivity()],
      profile: DEMO_PROFILE,
      asOfDate: '2026-07-09T00:00:00Z',
    };
    const cool = await suggestNextWorkout({
      context: buildCoachContext(base),
      profile: DEMO_PROFILE,
    });
    const warm = await suggestNextWorkout({
      context: buildCoachContext({ ...base, conditions: { tempC: 30, dewPointC: 20 } }),
      profile: DEMO_PROFILE,
    });
    expect(warm.heat?.pct).toBe(5.1);
    if (cool.targetPaceSecPerKm) {
      expect(warm.targetPaceSecPerKm).toBe(Math.round(cool.targetPaceSecPerKm * 1.051));
      expect(warm.heat?.basePaceSecPerKm).toBe(cool.targetPaceSecPerKm);
    }
    expect(warm.flags.some((f) => /Heat warning/.test(f))).toBe(false);

    const hot = await suggestNextWorkout({
      context: buildCoachContext({ ...base, conditions: { tempC: 40, dewPointC: 30 } }),
      profile: DEMO_PROFILE,
    });
    expect(hot.flags.some((f) => /Heat warning/.test(f))).toBe(true);
    expect(hot.targetPaceSecPerKm).toBeUndefined();
    expect(validateNextWorkoutHeat(hot, hot.heat)).toEqual([]);
  });
});
