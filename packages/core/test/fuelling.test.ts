import { describe, expect, it } from 'vitest';
import { RACE_CHECKLIST, recoveryBlock } from '../src/coach/index';
import {
  addDays,
  carbRange,
  FUEL_MAX_G_PER_HOUR,
  type FuelPractice,
  fuelSchedule,
  fuelVisibility,
  GUT_STEP_G_PER_HOUR,
  GUT_STEP_MIN_DAYS,
  gutTrainingPlan,
  hydrationGuide,
  practiceLimitGPerHour,
  raceFuel,
  sweatLoss,
  toleratedGPerHour,
} from '../src/science/index';

const gel = { id: 'gel', name: 'Gel', carbsG: 25 };
const weekly = (n: number, durationMin = 120) =>
  Array.from({ length: n }, (_, i) => ({
    key: `r${i}`,
    date: addDays('2026-07-12', i * 7),
    durationMin,
  }));

describe('carbRange', () => {
  it('follows the position statement bands', () => {
    expect(carbRange(30)).toMatchObject({ band: 'none', highGPerHour: 0 });
    expect(carbRange(60)).toMatchObject({ band: 'small', lowGPerHour: 0, highGPerHour: 30 });
    expect(carbRange(120)).toMatchObject({ lowGPerHour: 30, highGPerHour: 60 });
    expect(carbRange(240)).toMatchObject({
      lowGPerHour: 60,
      highGPerHour: 90,
      needsMixedSources: true,
    });
    expect(() => carbRange(-1)).toThrow(RangeError);
    expect(() => carbRange(Number.NaN)).toThrow(RangeError);
  });
});

describe('fuelVisibility', () => {
  it('hides the numbers on any health flag or a halt', () => {
    expect(fuelVisibility({ healthFlags: [], halted: false })).toBe('ok');
    expect(fuelVisibility({ healthFlags: ['heart condition'], halted: false })).toBe('health_flag');
    expect(fuelVisibility({ healthFlags: [], halted: true })).toBe('stop');
  });
});

describe('gutTrainingPlan', () => {
  it('steps up weekly to the goal and holds in the last week', () => {
    const plan = gutTrainingPlan({
      runs: weekly(6),
      goalGPerHour: 60,
      logs: [],
      asOf: '2026-07-10',
      raceDate: '2026-08-20',
    });
    expect(plan.steps.map((s) => s.gPerHour)).toEqual([30, 40, 50, 60, 60, 60]);
    expect(plan.steps.map((s) => s.change)).toEqual(['start', 'up', 'up', 'up', 'hold', 'hold']);
  });

  it('guardrail: never above the goal or 90 g/h, small weekly steps, down after a bad run', () => {
    const comforts: FuelPractice['comfort'][] = ['good', 'mild', 'bad'];
    for (const goalGPerHour of [0, 25, 60, 90, 200]) {
      for (const comfort of comforts) {
        for (const takenG of [10, 60, 110, 180, 400]) {
          for (const gap of [1, 6, 7, 20]) {
            const asOf = '2026-07-12';
            const log = { date: addDays(asOf, -gap), durationMin: 120, takenG, comfort };
            const plan = gutTrainingPlan({ runs: weekly(8), goalGPerHour, logs: [log], asOf });
            let before = plan.steps[0];
            for (const s of plan.steps) {
              expect(s.gPerHour).toBeLessThanOrEqual(Math.min(goalGPerHour, FUEL_MAX_G_PER_HOUR));
              expect(s.gPerHour - (before?.gPerHour ?? 0)).toBeLessThanOrEqual(GUT_STEP_G_PER_HOUR);
              before = s;
            }
            const first = plan.steps[0]?.gPerHour ?? 0;
            const rate = takenG / 2;
            if (comfort === 'bad') expect(first).toBeLessThan(rate);
            if (comfort === 'mild') expect(first).toBeLessThanOrEqual(rate);
            if (comfort === 'good') expect(first).toBeLessThanOrEqual(rate + GUT_STEP_G_PER_HOUR);
            if (gap < GUT_STEP_MIN_DAYS) expect(plan.steps[0]?.change).not.toBe('up');
          }
        }
      }
    }
  });

  it('a bad run lowers what counts as tolerated', () => {
    const good = { date: '2026-07-01', durationMin: 120, takenG: 100, comfort: 'good' as const };
    const bad = { date: '2026-07-05', durationMin: 120, takenG: 90, comfort: 'bad' as const };
    expect(toleratedGPerHour([good], '2026-07-06')).toBe(50);
    expect(toleratedGPerHour([bad, good], '2026-07-06')).toBe(35);
    expect(toleratedGPerHour([{ ...good, durationMin: 30 }], '2026-07-06')).toBeNull();
  });
});

describe('raceFuel', () => {
  it('stays between the bounds of the range, unless practice or the runner says less', () => {
    for (let raceDurationMin = 0; raceDurationMin <= 420; raceDurationMin += 5) {
      const { lowGPerHour, highGPerHour } = carbRange(raceDurationMin);
      expect(lowGPerHour).toBeLessThanOrEqual(highGPerHour);
      const race = raceFuel({ raceDurationMin, toleratedGPerHour: FUEL_MAX_G_PER_HOUR });
      expect(race.goalGPerHour).toBeGreaterThanOrEqual(lowGPerHour);
      expect(race.raceGPerHour).toBeGreaterThanOrEqual(lowGPerHour);
      expect(race.raceGPerHour).toBeLessThanOrEqual(highGPerHour);
      for (const chosenGPerHour of [0, 20, 500]) {
        const chosen = raceFuel({ raceDurationMin, chosenGPerHour }).raceGPerHour;
        expect(chosen).toBeGreaterThanOrEqual(0);
        expect(chosen).toBeLessThanOrEqual(highGPerHour);
      }
    }
  });

  it('never exceeds what was practised', () => {
    expect(raceFuel({ raceDurationMin: 225, toleratedGPerHour: 45 })).toMatchObject({
      goalGPerHour: 60,
      raceGPerHour: 45,
      limitedByPractice: true,
    });
    expect(raceFuel({ raceDurationMin: 225 })).toMatchObject({
      raceGPerHour: 30,
      practised: false,
    });
    expect(
      raceFuel({ raceDurationMin: 225, chosenGPerHour: 500, toleratedGPerHour: 90 }).raceGPerHour,
    ).toBe(90);
  });
});

describe('raceFuel after bad practice only', () => {
  it('never uses a rate that upset the stomach', () => {
    const day = '2026-07-09';
    const bad = (date: string, takenG: number): FuelPractice => ({
      date,
      durationMin: 120,
      takenG,
      comfort: 'bad',
    });
    for (const [logs, limit] of [
      [[], 30],
      [[bad('2026-07-01', 60)], 20],
      [[bad('2026-07-01', 60), bad('2026-07-05', 40)], 10],
    ] as [FuelPractice[], number][]) {
      expect(toleratedGPerHour(logs, day)).toBeNull();
      expect(practiceLimitGPerHour(logs, day)).toBe(limit);
      const race = raceFuel({
        raceDurationMin: 225,
        practiceLimitGPerHour: practiceLimitGPerHour(logs, day),
      });
      expect(race).toMatchObject({
        raceGPerHour: limit,
        practised: false,
        limitedByPractice: true,
      });
    }
  });
});

describe('fuelSchedule', () => {
  it('guardrail: never over the target, in order, nothing at the finish', () => {
    for (const durationMin of [20, 75, 95, 150, 225, 330]) {
      for (const gPerHour of [0, 30, 55, 90, 140]) {
        for (const sizes of [[25], [4], [60, 25], [18.5, 22], [120]]) {
          const products = sizes.map((carbsG, i) => ({ id: `p${i}`, name: `P${i}`, carbsG }));
          const s = fuelSchedule({ durationMin, gPerHour, products });
          expect(s.plannedG).toBeLessThanOrEqual(s.targetG + 1e-9);
          expect(s.plannedG / (durationMin / 60)).toBeLessThanOrEqual(FUEL_MAX_G_PER_HOUR + 1e-9);
          expect(s.intakes.reduce((a, x) => a + x.carbsG, 0)).toBeCloseTo(s.plannedG, 6);
          s.intakes.forEach((x, i) => {
            expect(x.atMin).toBeGreaterThan(0);
            expect(x.atMin).toBeLessThan(durationMin);
            expect(x.atMin).toBeGreaterThanOrEqual(s.intakes[i - 1]?.atMin ?? 0);
          });
        }
      }
    }
  });

  it('guardrail: never more than one serving under the target either', () => {
    for (const durationMin of [80, 100, 150, 151, 225, 330]) {
      const { lowGPerHour, highGPerHour } = carbRange(durationMin);
      for (const gPerHour of [lowGPerHour, (lowGPerHour + highGPerHour) / 2, highGPerHour]) {
        for (const sizes of [[25], [4], [60, 25], [18.5, 22]]) {
          const products = sizes.map((carbsG, i) => ({ id: `p${i}`, name: `P${i}`, carbsG }));
          const s = fuelSchedule({ durationMin, gPerHour, products });
          const label = `${durationMin} min, ${gPerHour} g/h, ${sizes}`;
          expect(s.servingsTooLarge, label).toBe(false);
          expect(s.plannedG, label).toBeGreaterThan(s.targetG - Math.min(...sizes));
          expect(s.targetG, label).toBeGreaterThanOrEqual(
            Math.floor((lowGPerHour * durationMin) / 60),
          );
        }
      }
    }
  });

  it('spreads gels and says when a serving is too large', () => {
    const s = fuelSchedule({ durationMin: 150, gPerHour: 40, products: [gel] });
    expect(s.intakes.map((x) => x.atMin)).toEqual([30, 60, 90, 120]);
    expect(s.plannedGPerHour).toBe(40);
    expect(
      fuelSchedule({ durationMin: 80, gPerHour: 30, products: [{ ...gel, carbsG: 60 }] })
        .servingsTooLarge,
    ).toBe(true);
  });
});

describe('drinking', () => {
  it('measures sweat loss and never gives a volume target', () => {
    expect(sweatLoss({ beforeKg: 70, afterKg: 69.2, drunkMl: 400, durationMin: 90 })).toEqual({
      lossMl: 1200,
      mlPerHour: 800,
      drankTooMuch: false,
    });
    expect(
      sweatLoss({ beforeKg: 70, afterKg: 70.5, drunkMl: 1000, durationMin: 60 }).drankTooMuch,
    ).toBe(true);
    expect(() => sweatLoss({ beforeKg: 0, afterKg: 70, drunkMl: 0, durationMin: 60 })).toThrow();
    expect(hydrationGuide([])).toEqual({
      mode: 'thirst',
      ceilingMlPerHour: null,
      warnOverdrinking: true,
    });
    expect(hydrationGuide([900, 640]).ceilingMlPerHour).toBe(640);
  });
});

describe('what fuelling never says', () => {
  /** Every key and every text of a result, camelCase taken apart. */
  const words = (x: unknown): string[] =>
    typeof x === 'string'
      ? [x]
      : Array.isArray(x)
        ? x.flatMap(words)
        : x && typeof x === 'object'
          ? Object.entries(x).flatMap(([k, v]) => [
              k.replace(/([a-z])([A-Z])/g, '$1 $2'),
              ...words(v),
            ])
          : [];
  const FORBIDDEN =
    /calorie|kcal|kilojoule|\bkj\b|energy|deficit|weigh|\bbmi\b|body ?(fat|mass)|\bkg\b|supplement|vitamin|\biron\b|sodium|\bsalt|electrolyte|caffein|coffee|nitrate|creatine|\bpills?\b/i;

  it('no calories, weight, supplements, sodium or caffeine in any output', () => {
    const said: string[] = [];
    const add = (x: unknown) => said.push(...words(x));
    const logs = (['good', 'mild', 'bad'] as const).map((comfort, i) => ({
      date: addDays('2026-07-01', i),
      durationMin: 120,
      takenG: 60,
      comfort,
    }));
    for (const durationMin of [0, 30, 60, 90, 150, 240, 400]) {
      add(carbRange(durationMin));
      add(raceFuel({ raceDurationMin: durationMin }));
      add(raceFuel({ raceDurationMin: durationMin, chosenGPerHour: 200, toleratedGPerHour: 90 }));
      for (const carbsG of [25, 119]) {
        add(
          fuelSchedule({
            durationMin,
            gPerHour: 60,
            products: [{ ...gel, carbsG }],
            distanceM: 20000,
          }),
        );
      }
    }
    for (const log of [[], ...logs.map((l) => [l]), logs]) {
      add(gutTrainingPlan({ runs: weekly(4), goalGPerHour: 60, logs: log, asOf: '2026-07-10' }));
    }
    for (const healthFlags of [[], ['heart condition']]) {
      for (const halted of [false, true]) add(fuelVisibility({ healthFlags, halted }));
    }
    // Weights go in to measure sweat; only the loss comes out.
    add(sweatLoss({ beforeKg: 70, afterKg: 69, drunkMl: 400, durationMin: 90 }));
    add(sweatLoss({ beforeKg: 70, afterKg: 70.5, drunkMl: 900, durationMin: 60 }));
    add(hydrationGuide([]));
    add(hydrationGuide([900]));
    add(RACE_CHECKLIST);
    add(
      recoveryBlock({
        raceDate: '2026-07-01',
        raceDistanceM: 42195,
        asOf: '2026-07-03',
        signals: [],
      }),
    );
    expect(said.length).toBeGreaterThan(100);
    expect(said.filter((w) => FORBIDDEN.test(w))).toEqual([]);
  });

  it('the check itself finds such advice', () => {
    for (const text of [
      '600 kcal',
      'raceWeight',
      'take a salt tablet',
      'caffeine gel',
      'sodiumMg',
    ]) {
      expect(
        words({ [text]: 1 }).some((w) => FORBIDDEN.test(w)),
        text,
      ).toBe(true);
    }
  });
});
