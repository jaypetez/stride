import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { type DanielsPhase, PlanPreferences, RaceGoal } from '@stride/schemas';
import { afterEach, describe, expect, it } from 'vitest';
import {
  E_DAY_MIN_MINUTES,
  qualityCountForRunDays,
  RELAXATION_ORDER,
  STRIDES,
  stridesDue,
  templateSpacingViolations,
  type WeekTemplate,
  type WeekTemplateDay,
  weekTemplate,
} from '../src/coach/index';
import { resolvePlanGoal } from '../src/plan-goal';
import { LocalStore } from '../src/store/index';

const PHASES: DanielsPhase[] = ['I', 'II', 'III', 'IV'];
const slots = (t: WeekTemplate) => t.days.map((d) => d.slot).join(' ');
const isQ = (d: WeekTemplateDay) => /^Q\d$/.test(d.slot);

/** The invariants every template holds, whatever the preferences. */
function expectValid(t: WeekTemplate, unavailable: readonly number[] = []) {
  expect(t.days.map((d) => d.day)).toEqual([1, 2, 3, 4, 5, 6, 7]);
  expect(templateSpacingViolations(t.days)).toEqual([]);
  expect(t.days.filter((d) => d.slot === 'rest').length).toBeGreaterThanOrEqual(1);
  for (const d of unavailable) expect(t.days[d - 1]?.slot).toBe('rest');
  expect(t.days.filter((d) => d.slot === 'L').length).toBe(t.runDays > 0 ? 1 : 0);
  // Q1..Qn in calendar order.
  expect(t.days.filter(isQ).map((d) => d.slot)).toEqual(
    Array.from({ length: t.quality }, (_, i) => `Q${i + 1}`),
  );
  for (const d of t.days) {
    if (d.slot === 'E' || d.slot === 'E+strides') {
      expect(d.minMinutes).toBeGreaterThanOrEqual(E_DAY_MIN_MINUTES);
    }
  }
  const order = t.warnings.map((w) => RELAXATION_ORDER.indexOf(w.relaxed));
  expect(order).toEqual([...order].sort((a, b) => a - b));
}

describe('qualityCountForRunDays (science §2 default)', () => {
  it('is 1 for <= 3 runs, 2 for 4–6, 3 only for 7', () => {
    expect([3, 4, 5, 6, 7].map((r) => qualityCountForRunDays(r))).toEqual([1, 2, 2, 2, 3]);
  });
  it('caps a marathon at 2Q (DRF4 ch. 16)', () => {
    expect(qualityCountForRunDays(7, 'marathon')).toBe(2);
    expect(qualityCountForRunDays(3, 'marathon')).toBe(1);
  });
});

describe('stridesDue (DRF4 ch. 10, 16)', () => {
  it('starts in week 4 of phase I and stays on in later phases', () => {
    expect([1, 2, 3, 4, 5].map((w) => stridesDue('I', w))).toEqual([
      false,
      false,
      false,
      true,
      true,
    ]);
    expect(stridesDue('II')).toBe(true);
    expect(stridesDue('IV', 1)).toBe(true);
  });
});

describe('templateSpacingViolations (PLAN-013)', () => {
  const week = (s: string) =>
    s.split(' ').map((slot, i) => ({ day: i + 1, slot }) as WeekTemplateDay);
  it('accepts Q days 48 h apart and a Q the day after the long run', () => {
    expect(templateSpacingViolations(week('rest Q1 E Q2 E rest L'))).toEqual([]);
    expect(templateSpacingViolations(week('Q1 E Q2 E Q3 rest L'))).toEqual([]);
  });
  it('flags consecutive Q days and a long run the day after a Q', () => {
    expect(templateSpacingViolations(week('rest Q1 Q2 E E rest L'))).toHaveLength(1);
    expect(templateSpacingViolations(week('rest Q1 E E E Q2 L'))).toHaveLength(1);
  });
  it('checks across the week boundary (Sunday -> Monday)', () => {
    expect(templateSpacingViolations(week('Q1 E E L E rest Q2'))).toHaveLength(1);
    expect(templateSpacingViolations(week('L E Q1 E E rest Q2'))).toHaveLength(1);
  });
});

describe('weekTemplate: defaults', () => {
  it('5 days, Sunday long run: Q1 Tue, Q2 Thu, rest Mon and Sat', () => {
    const t = weekTemplate({}, 'II', '10k');
    expect(slots(t)).toBe('rest Q1 E+strides Q2 E+strides rest L');
    expect(t.warnings).toEqual([]);
    expect(t.days[2]?.strides).toEqual(STRIDES);
  });
  it('phase I before week 4 has no strides', () => {
    expect(slots(weekTemplate({}, 'I', '10k', { phaseWeek: 3 }))).toBe('rest Q1 E Q2 E rest L');
    expect(slots(weekTemplate({}, 'I', '10k', { phaseWeek: 4 }))).toBe(
      'rest Q1 E+strides Q2 E+strides rest L',
    );
  });
  it('is deterministic', () => {
    const prefs = { runDaysPerWeek: 4, longRunDay: 3, qualityDays: [5, 7] };
    expect(weekTemplate(prefs, 'III', 'half')).toEqual(weekTemplate(prefs, 'III', 'half'));
  });
});

describe('weekTemplate: exhaustive over runDays 3–7 × longRunDay 1–7 × phase I–IV', () => {
  for (const runDaysPerWeek of [3, 4, 5, 6, 7]) {
    for (const longRunDay of [1, 2, 3, 4, 5, 6, 7]) {
      for (const phase of PHASES) {
        for (const distance of ['5k', 'marathon'] as const) {
          it(`${runDaysPerWeek} days, long run day ${longRunDay}, phase ${phase}, ${distance}`, () => {
            for (const phaseWeek of [1, 4]) {
              const t = weekTemplate({ runDaysPerWeek, longRunDay }, phase, distance, {
                phaseWeek,
              });
              expectValid(t);
              // Spacing and quality count hold together.
              expect(t.quality).toBe(qualityCountForRunDays(runDaysPerWeek, distance));
              expect(t.targetQuality).toBe(t.quality);
              expect(t.days[longRunDay - 1]?.slot).toBe('L');
              expect(t.runDays).toBe(Math.min(runDaysPerWeek, 6));
              // Strides on two E days whenever due and there are two E days.
              const eDays = t.runDays - t.quality - 1;
              const withStrides = t.days.filter((d) => d.slot === 'E+strides').length;
              expect(withStrides).toBe(t.stridesDue ? Math.min(2, eDays) : 0);
              // Only the documented relaxations: the 7th day (weekly rest) and strides.
              const relaxed = t.warnings.map((w) => w.relaxed);
              expect(relaxed.includes('rest')).toBe(runDaysPerWeek === 7);
              expect(relaxed.includes('strides')).toBe(t.stridesDue && eDays < 2);
            }
          });
        }
      }
    }
  }
});

describe('weekTemplate: unsatisfiable preferences relax rest > strides > Q3 > Q2', () => {
  it('3 days with the only Q requested the day before the long run: Q moves, strides give', () => {
    const t = weekTemplate({ runDaysPerWeek: 3, longRunDay: 7, qualityDays: [6] }, 'II');
    expectValid(t);
    expect(t.days[5]?.slot).toBe('rest');
    expect(t.quality).toBe(1);
    expect(t.warnings.map((w) => w.relaxed)).toEqual(['rest', 'strides']);
  });

  it('honours quality days when they are legal', () => {
    const t = weekTemplate({ runDaysPerWeek: 5, longRunDay: 7, qualityDays: [3, 5] }, 'III');
    expect(slots(t)).toContain('Q1');
    expect(t.days[2]?.slot).toBe('Q1');
    expect(t.days[4]?.slot).toBe('Q2');
    expect(t.warnings).toEqual([]);
  });

  it('adjacent quality days: one moves (rest), both Q kept', () => {
    const t = weekTemplate({ runDaysPerWeek: 5, longRunDay: 7, qualityDays: [3, 4] }, 'II');
    expectValid(t);
    expect(t.quality).toBe(2);
    expect(t.warnings.map((w) => w.relaxed)).toEqual(['rest']);
  });

  it('7 days asked, every other day free: rest and strides give, all three Q kept', () => {
    const t = weekTemplate({ runDaysPerWeek: 7, longRunDay: 7, unavailableDays: [2, 4, 6] }, 'IV');
    expectValid(t, [2, 4, 6]);
    expect(t.runDays).toBe(4);
    expect(t.quality).toBe(3);
    expect(t.warnings.map((w) => w.relaxed)).toEqual(['rest', 'strides']);
  });

  it('only the weekend free: Q2 dropped, the long run moves to keep Q1', () => {
    const t = weekTemplate({ runDaysPerWeek: 5, unavailableDays: [1, 2, 3, 4, 5] }, 'II');
    expectValid(t, [1, 2, 3, 4, 5]);
    expect(slots(t)).toBe('rest rest rest rest rest L Q1');
    expect(t.warnings.map((w) => w.relaxed)).toEqual(['rest', 'rest', 'strides', 'Q2']);
  });

  it('three days in a row free with 7 asked: Q3 and Q2 dropped, Q1 kept', () => {
    const t = weekTemplate({ runDaysPerWeek: 7, unavailableDays: [1, 2, 3, 4] }, 'III');
    expectValid(t, [1, 2, 3, 4]);
    expect(t.quality).toBe(1);
    expect(t.warnings.map((w) => w.relaxed)).toEqual(['rest', 'strides', 'Q3', 'Q2']);
  });

  it('no available day: an all-rest week with every relaxation reported', () => {
    const t = weekTemplate({ unavailableDays: [1, 2, 3, 4, 5, 6, 7] }, 'II');
    expectValid(t, [1, 2, 3, 4, 5, 6, 7]);
    expect(t.runDays).toBe(0);
    expect(t.warnings.map((w) => w.relaxed)).toContain('Q1');
  });

  it('every availability mask × run days × quality preference yields a valid template', () => {
    for (let mask = 0; mask < 128; mask++) {
      const unavailableDays = [1, 2, 3, 4, 5, 6, 7].filter((d) => mask & (1 << (d - 1)));
      for (const runDaysPerWeek of [3, 5, 7]) {
        for (const qualityDays of [undefined, [1, 2], [6]]) {
          const t = weekTemplate(
            { runDaysPerWeek, longRunDay: 6, unavailableDays, qualityDays },
            'III',
          );
          expectValid(t, unavailableDays);
          const free = 7 - unavailableDays.length;
          expect(t.runDays).toBe(Math.min(runDaysPerWeek, free, 6));
          if (t.quality < t.targetQuality) {
            expect(t.warnings.some((w) => w.relaxed.startsWith('Q'))).toBe(true);
          }
        }
      }
    }
  });
});

describe('PlanPreferences: persisted with the goal', () => {
  let dir: string | undefined;
  afterEach(async () => {
    if (dir) await rm(dir, { recursive: true, force: true });
    dir = undefined;
  });

  it('defaults: 5 days, Sunday long run, km', () => {
    expect(PlanPreferences.parse({})).toEqual({ runDaysPerWeek: 5, longRunDay: 7, units: 'km' });
    expect(() => PlanPreferences.parse({ runDaysPerWeek: 2 })).toThrow();
    expect(() => PlanPreferences.parse({ longRunDay: 0 })).toThrow();
    expect(() => PlanPreferences.parse({ qualityDays: [8] })).toThrow();
  });

  it('a goal.json written before preferences loads, with defaults applied', async () => {
    dir = await mkdtemp(path.join(os.tmpdir(), 'stride-prefs-'));
    await writeFile(
      path.join(dir, 'goal.json'),
      JSON.stringify({ distance: 'half', name: 'half', date: '2027-04-04' }),
    );
    const store = new LocalStore(dir);
    const goal = await store.loadGoal();
    expect(goal?.preferences).toBeUndefined();
    expect(await store.loadPlanPreferences()).toEqual(PlanPreferences.parse({}));
  });

  it('no goal: defaults, and saving preferences needs a goal', async () => {
    dir = await mkdtemp(path.join(os.tmpdir(), 'stride-prefs-'));
    const store = new LocalStore(dir);
    expect(await store.loadPlanPreferences()).toEqual(PlanPreferences.parse({}));
    await expect(store.savePlanPreferences({ runDaysPerWeek: 4 })).rejects.toThrow(/goal/);
  });

  it('round-trips through the store and survives a goal rebuild', async () => {
    dir = await mkdtemp(path.join(os.tmpdir(), 'stride-prefs-'));
    const store = new LocalStore(dir);
    await store.saveGoal(RaceGoal.parse({ distance: '10k' }));
    const saved = await store.savePlanPreferences({
      runDaysPerWeek: 4,
      longRunDay: 6,
      unavailableDays: [1],
      units: 'mi',
    });
    expect(await new LocalStore(dir).loadPlanPreferences()).toEqual(saved);
    expect((await store.loadGoal())?.distance).toBe('10k');

    // A new plan request rebuilds the goal (even for a new race): prefs stay.
    const stored = await store.loadGoal();
    for (const build of [false, true]) {
      const resolved = resolvePlanGoal(stored, {
        build,
        today: '2026-07-01',
        race: 'marathon',
      });
      expect('goal' in resolved && resolved.goal.preferences).toEqual(saved);
    }
  });
});
