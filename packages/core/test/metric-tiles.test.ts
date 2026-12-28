import { readFileSync } from 'node:fs';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import type { DailyLoad, WellnessDay } from '@stride/schemas';
import { Activity, AthleteProfile, WellnessDay as WellnessSchema } from '@stride/schemas';
import { afterEach, describe, expect, it } from 'vitest';
import { MAX_WEEKLY_RAMP } from '../src/coach/guardrail';
import { DEMO_NOW_ISO, DEMO_PROFILE, demoWellness } from '../src/fixtures';
import {
  buildMetricInput,
  demoMetricInput,
  HRV_SD_FLOOR_MS,
  intensityDays,
  METRIC_CATALOGUE,
  METRIC_EMPTY_TEXT,
  METRIC_EXPLANATIONS,
  METRIC_GROUPS,
  METRIC_IDS,
  METRIC_METHOD_VALUES,
  METRIC_METHODS,
  METRIC_RANGE_DAYS,
  METRIC_RANGES,
  METRIC_SPARKLINE_DAILY_POINTS,
  METRIC_SPARKLINE_WEEKLY_POINTS,
  METRIC_STATUS_TONES,
  METRIC_STATUS_WORDS,
  METRIC_TONES,
  type MetricId,
  type MetricInput,
  metricDefinition,
  metricDetail,
  metricExplanation,
  metricMethodText,
  metricPrediction,
  metricTiles,
  renderMetricText,
  SLEEP_TARGET_HOURS,
} from '../src/metrics/index';
import { demoRacePredictionsView } from '../src/predictions-view';
import {
  addDays,
  buildAcwrSeries,
  buildPmcSeries,
  classifyForm,
  daysBetween,
  EASY_TARGET_PCT,
  FORM_BANDS,
  restingHrTrend,
  toDailyLoads,
  weeklyVolume,
} from '../src/science/index';
import { LocalStore } from '../src/store/index';

const NOW = DEMO_NOW_ISO;
const AS_OF = '2026-07-09';
const DEMO = demoMetricInput(NOW);

const EMPTY: MetricInput = {
  dailyLoads: [],
  wellness: [],
  intensity: [],
  experienceLevel: 'intermediate',
  vdotSteps: [],
  vdotNow: null,
  prediction: null,
};

function load(date: string, tss: number, distanceM = tss * 150): DailyLoad {
  return { date, tss, durationSec: tss * 60, distanceM, method: 'hrtss', activityIds: [] };
}

/** One load a day of `tss` for `days` days ending on `end`. */
function steady(end: string, days: number, tss: number): DailyLoad[] {
  return Array.from({ length: days }, (_, i) => load(addDays(end, -(days - 1) + i), tss));
}

const tile = (input: MetricInput, id: MetricId, asOf = AS_OF) => {
  const t = metricTiles(input, asOf).tiles.find((x) => x.id === id);
  if (!t) throw new Error(`no tile ${id}`);
  return t;
};

describe('the metric catalogue', () => {
  it('lists the thirteen metrics in four groups, in hub order', () => {
    expect(METRIC_CATALOGUE.map((d) => d.id)).toEqual([...METRIC_IDS]);
    expect(METRIC_GROUPS).toEqual(['formLoad', 'body', 'performance', 'history']);
    const byGroup = (g: string) => METRIC_CATALOGUE.filter((d) => d.group === g).map((d) => d.id);
    expect(byGroup('formLoad')).toEqual(['form', 'fitness', 'fatigue', 'loadRatio']);
    expect(byGroup('body')).toEqual(['restingHr', 'hrv', 'sleep']);
    expect(byGroup('performance')).toEqual(['vdot', 'racePrediction', 'trainingPaces']);
    expect(byGroup('history')).toEqual(['weeklyVolume', 'intensity', 'streak']);
  });

  it('has a status word and an explanation template for every status key', () => {
    for (const def of METRIC_CATALOGUE) {
      for (const key of def.statusKeys) {
        expect(METRIC_STATUS_WORDS[`${def.id}.${key}`], `${def.id}.${key}`).toBeTruthy();
        expect(METRIC_EXPLANATIONS[`${def.id}.${key}`], `${def.id}.${key}`).toBeTruthy();
      }
      expect([7, 28]).toContain(def.changeDays);
      for (const r of def.related) expect(METRIC_IDS).toContain(r);
      expect(def.related).not.toContain(def.id);
    }
    // No orphan keys.
    const keys = METRIC_CATALOGUE.flatMap((d) => d.statusKeys.map((k) => `${d.id}.${k}`)).sort();
    expect(Object.keys(METRIC_STATUS_WORDS).sort()).toEqual(keys);
    expect(Object.keys(METRIC_EXPLANATIONS).sort()).toEqual(keys);
  });

  it('gives every status key a tone from the fixed StatTone set', () => {
    const keys = METRIC_CATALOGUE.flatMap((d) => d.statusKeys.map((k) => `${d.id}.${k}`)).sort();
    expect(Object.keys(METRIC_STATUS_TONES).sort()).toEqual(keys);
    for (const tone of Object.values(METRIC_STATUS_TONES)) expect(METRIC_TONES).toContain(tone);
    expect(METRIC_STATUS_TONES['form.overreaching']).toBe('danger');
    expect(METRIC_STATUS_TONES['fitness.declining']).toBe('neutral');
    expect(METRIC_STATUS_TONES['restingHr.elevated']).toBe('warn');
  });

  it('links every metric to a Methods anchor that exists on the page (NAV-004)', () => {
    const page = readFileSync(
      fileURLToPath(new URL('../../../docs/science/daniels.md', import.meta.url)),
      'utf8',
    );
    const anchors = new Set([...page.matchAll(/<a id="([a-z0-9-]+)"><\/a>/g)].map((m) => m[1]));
    for (const def of METRIC_CATALOGUE) {
      expect(def.methodsAnchor, def.id).not.toBeNull();
      expect(anchors.has(def.methodsAnchor ?? ''), `${def.id} -> #${def.methodsAnchor}`).toBe(true);
    }
    expect(Object.fromEntries(METRIC_CATALOGUE.map((d) => [d.id, d.methodsAnchor]))).toMatchObject({
      form: 'load',
      fitness: 'load',
      fatigue: 'load',
      restingHr: 'body',
      hrv: 'body',
      sleep: 'body',
      intensity: 'history',
      streak: 'history',
    });
  });

  it('gives every metric a method template whose numbers all come from the engine (NAV-004)', () => {
    expect(Object.keys(METRIC_METHODS)).toEqual([...METRIC_IDS]);
    expect(Object.keys(METRIC_METHOD_VALUES)).toEqual([...METRIC_IDS]);
    for (const id of METRIC_IDS) {
      const text = renderMetricText(METRIC_METHODS[id], METRIC_METHOD_VALUES[id]);
      expect(text, id).not.toMatch(/\{\w+\}/);
      // Every value is read by its template: no stray numbers.
      for (const name of Object.keys(METRIC_METHOD_VALUES[id])) {
        expect(METRIC_METHODS[id], `${id}.${name}`).toContain(`{${name}}`);
      }
    }
    expect(METRIC_METHOD_VALUES.form).toEqual({ freshMin: 5, overreachingMax: -30 });
    expect(METRIC_METHOD_VALUES.sleep.targetHours).toBe(SLEEP_TARGET_HOURS);
    expect(METRIC_METHOD_VALUES.weeklyVolume.capPct).toBe(Math.round((MAX_WEEKLY_RAMP - 1) * 100));
    expect(METRIC_METHOD_VALUES.intensity.targetPct).toBe(EASY_TARGET_PCT);
    expect(metricMethodText({ methodKey: 'sleep', methodValues: METRIC_METHOD_VALUES.sleep })).toBe(
      'Your nightly sleep: its 7-day mean against the 7 hours adults need.',
    );
  });

  it('reuses the engine enums as status keys: form bands, ACWR flags, resting-HR flags', () => {
    expect(metricDefinition('form').statusKeys).toEqual(FORM_BANDS.map((b) => b.key));
    expect(metricDefinition('loadRatio').statusKeys).toEqual(['low', 'ok', 'high', 'very_high']);
    expect(metricDefinition('restingHr').statusKeys).toEqual([
      'normal',
      'elevated',
      'insufficient_data',
    ]);
    expect(() => metricDefinition('nope' as MetricId)).toThrow(/Unknown metric/);
  });

  it('renders templates from the explanation values only', () => {
    expect(
      renderMetricText('Form is {tsb}, fitness {ctl}, {missing}.', { tsb: -5.7, ctl: 33 }),
    ).toBe('Form is -5.7, fitness 33, {missing}.');
    expect(Object.keys(METRIC_EMPTY_TEXT).length).toBe(6);
  });
});

describe('metricTiles on the demo season', () => {
  const tiles = metricTiles(DEMO, NOW);

  it('returns one tile per catalogue metric, in order, pinned to the day', () => {
    expect(tiles.asOf).toBe(AS_OF);
    expect(tiles.tiles.map((t) => t.id)).toEqual([...METRIC_IDS]);
  });

  for (const id of METRIC_IDS) {
    it(`${id}: value, status, change and sparkline`, () => {
      const t = tile(DEMO, id, NOW);
      const def = metricDefinition(id);
      expect(t.emptyReason).toBeNull();
      expect(typeof t.value).toBe('number');
      expect(def.statusKeys).toContain(t.statusKey);
      expect(t.tone).toBe(METRIC_STATUS_TONES[`${id}.${t.statusKey}`]);
      expect(t.change).not.toBeNull();
      expect(t.change?.days).toBe(def.changeDays);
      // A pace keeps its decimals; its delta is the difference of the paces in whole seconds.
      const [from, to] = [t.change?.from ?? 0, t.change?.to ?? 0].map((v) =>
        def.unit === 'secPerKm' ? Math.round(v) : v,
      );
      expect(t.change?.delta).toBeCloseTo((to ?? 0) - (from ?? 0), 6);
      expect(t.unit).toBe(def.unit);
      expect(t.group).toBe(def.group);
      const n =
        def.cadence === 'daily' ? METRIC_SPARKLINE_DAILY_POINTS : METRIC_SPARKLINE_WEEKLY_POINTS;
      expect(t.sparkline).toHaveLength(n);
      expect(t.sparkline[n - 1]?.date).toBe(AS_OF);
      const step = def.cadence === 'daily' ? 1 : 7;
      for (let i = 1; i < n; i++) {
        expect(daysBetween(t.sparkline[i - 1]?.date ?? '', t.sparkline[i]?.date ?? '')).toBe(step);
      }
      expect(t.sparkline.some((p) => p.value !== null)).toBe(true);
    });
  }

  it('demo output is byte-identical across runs', () => {
    const again = demoMetricInput(NOW);
    expect(JSON.stringify(again)).toBe(JSON.stringify(DEMO));
    expect(JSON.stringify(metricTiles(again, NOW))).toBe(JSON.stringify(tiles));
    expect(JSON.stringify(metricDetail('form', 'all', again, NOW))).toBe(
      JSON.stringify(metricDetail('form', 'all', DEMO, NOW)),
    );
  });

  it('shows the fused prediction for the demo goal (10k) and the resolved VDOT', () => {
    const pred = demoRacePredictionsView(NOW).predictions.find((p) => p.distance === '10k');
    expect(tile(DEMO, 'racePrediction', NOW).value).toBe(pred?.range?.medianSec);
    expect(tile(DEMO, 'racePrediction', NOW).statusKey).toBe(pred?.confidenceLevel);
    expect(tile(DEMO, 'vdot', NOW).value).toBe(48.4);
    expect(tile(DEMO, 'vdot', NOW).statusKey).toBe('fresh');
    expect(tile(DEMO, 'trainingPaces', NOW).statusKey).toBe('race');
  });
});

describe('status keys reuse the engine thresholds', () => {
  it('form is classifyForm of the PMC TSB on every band', () => {
    // Build-ups that land in each band: rest after load (fresh) through a hard block (overreaching).
    const cases: DailyLoad[][] = [
      [...steady(addDays(AS_OF, -20), 60, 80)], // tapered 20 days: fresh
      steady(AS_OF, 120, 50), // steady state: neutral
      [...steady(addDays(AS_OF, -7), 90, 40), ...steady(AS_OF, 7, 90)], // a hard week: optimal
      [...steady(addDays(AS_OF, -7), 90, 30), ...steady(AS_OF, 7, 160)], // very hard: overreaching
    ];
    const seen = new Set<string>();
    for (const loads of cases) {
      const input = { ...EMPTY, dailyLoads: loads };
      const pmc = buildPmcSeries(loads, { throughDate: AS_OF });
      const tsb = pmc[pmc.length - 1]?.tsb ?? 0;
      const t = tile(input, 'form');
      expect(t.statusKey).toBe(classifyForm(tsb).key);
      expect(t.value).toBe(Number(tsb.toFixed(1)));
      seen.add(t.statusKey ?? '');
    }
    expect([...seen].sort()).toEqual(['fresh', 'neutral', 'optimal', 'overreaching']);
  });

  it('loadRatio is the ACWR series flag (bands and warm-up not repeated)', () => {
    const seen = new Set<string>();
    for (const last of [0, 20, 60, 90, 140, 300]) {
      const loads = [...steady(addDays(AS_OF, -7), 60, 50), ...steady(AS_OF, 7, last)];
      const acwr = buildAcwrSeries(loads, { throughDate: AS_OF });
      const p = acwr[acwr.length - 1];
      const t = tile({ ...EMPTY, dailyLoads: loads }, 'loadRatio');
      expect(t.statusKey).toBe(p?.flag);
      expect(t.value).toBe(p?.acwr);
      seen.add(t.statusKey ?? '');
    }
    expect([...seen].sort()).toEqual(['high', 'low', 'ok', 'very_high']);
    // Inside the ACWR warm-up the series says ok, so the tile does too.
    const early = [...steady(addDays(AS_OF, -1), 5, 10), load(AS_OF, 200)];
    expect(tile({ ...EMPTY, dailyLoads: early }, 'loadRatio').statusKey).toBe('ok');
  });

  it('restingHr is the restingHrTrend flag', () => {
    const base: WellnessDay[] = Array.from({ length: 30 }, (_, i) => ({
      date: addDays(AS_OF, -(i + 7)),
      restingHr: i % 2 ? 49 : 51,
    }));
    for (const today of [50, 58]) {
      const wellness = [...base, { date: AS_OF, restingHr: today }];
      const t = tile({ ...EMPTY, wellness }, 'restingHr');
      expect(t.statusKey).toBe(restingHrTrend(wellness, AS_OF).flag);
      expect(t.value).toBe(today);
    }
    expect(
      tile({ ...EMPTY, wellness: [{ date: AS_OF, restingHr: 50 }] }, 'restingHr').statusKey,
    ).toBe('insufficient_data');
  });

  it('intensity uses the 80/20 target; weekly volume the guardrail ramp cap', () => {
    const day = (easySec: number, hardSec: number) => ({
      date: AS_OF,
      easySec,
      moderateSec: 0,
      hardSec,
    });
    expect(
      tile({ ...EMPTY, intensity: [day(EASY_TARGET_PCT, 100 - EASY_TARGET_PCT)] }, 'intensity'),
    ).toMatchObject({ value: EASY_TARGET_PCT, statusKey: 'onTarget' });
    expect(tile({ ...EMPTY, intensity: [day(79, 21)] }, 'intensity').statusKey).toBe('tooHard');

    const weeks = (prev: number, now: number) => [
      ...steady(addDays(AS_OF, -7), 7, prev),
      ...steady(AS_OF, 7, now),
    ];
    const atCap = tile({ ...EMPTY, dailyLoads: weeks(40, 40 * MAX_WEEKLY_RAMP) }, 'weeklyVolume');
    expect(atCap.statusKey).toBe('normal');
    const over = tile(
      { ...EMPTY, dailyLoads: weeks(40, 40 * MAX_WEEKLY_RAMP + 1) },
      'weeklyVolume',
    );
    expect(over.statusKey).toBe('rampTooFast');
    const rest = tile({ ...EMPTY, dailyLoads: steady(addDays(AS_OF, -7), 7, 40) }, 'weeklyVolume');
    expect(rest).toMatchObject({ value: 0, statusKey: 'rest' });
  });

  it('weekly volume counts the runs alone when it is given them, and the load of every sport', () => {
    const dailyLoads = steady(AS_OF, 7, 40);
    const every = tile({ ...EMPTY, dailyLoads }, 'weeklyVolume');
    const run = (back: number, distanceM: number) => ({ date: addDays(AS_OF, -back), distanceM });
    // The day before the 7 days never counts.
    const runDays = [run(7, 50_000), run(6, 8_000), run(0, 5_500)];
    const runs = tile({ ...EMPTY, dailyLoads, runDays }, 'weeklyVolume');
    expect(runs.value).toBe(13.5);
    expect(runs.statusKey).toBe(every.statusKey);
    // A week of riding is no rest week: it has load.
    const rides = tile({ ...EMPTY, dailyLoads, runDays: [] }, 'weeklyVolume');
    expect(rides).toMatchObject({ value: 0, statusKey: 'normal' });
  });

  it('the gathered input counts runs, not rides, walks or hikes (#1182)', () => {
    const on = (back: number, sportType: Activity['sportType'], km: number) =>
      Activity.parse({
        id: `${sportType}-${back}`,
        source: 'strava',
        sportType,
        name: 'x',
        startDate: `${addDays(AS_OF, -back)}T07:00:00Z`,
        distance: km * 1000,
        movingTime: km * 300,
        elapsedTime: km * 300,
      });
    const activities = [
      on(5, 'run', 10),
      on(5, 'walk', 3),
      on(3, 'trail_run', 12),
      on(2, 'other', 100),
      on(1, 'treadmill_run', 8),
      on(0, 'hike', 15),
    ];
    const profile = AthleteProfile.parse({});
    const dailyLoads = toDailyLoads(activities, profile);
    const input = buildMetricInput({
      profile,
      activities: [], // the 7-day cache is empty: the days still know what was run
      dailyLoads,
      wellness: [],
      vdotHistory: null,
      vdotResolution: null,
      predictions: null,
      goal: null,
    });
    expect(input.runDays?.map((d) => d.distanceM)).toEqual([10_000, 12_000, 8000]);
    expect(tile(input, 'weeklyVolume').value).toBe(30);
    // The web's weekly bars too; their load stays every sport's.
    const weeks = weeklyVolume(dailyLoads);
    expect(weeks.reduce((s, w) => s + w.distanceKm, 0)).toBe(30);
    expect(weeks.reduce((s, w) => s + w.durationSec, 0)).toBe(148 * 300);
  });

  it('fitness compares the CTL ramp with the experience cap', () => {
    const ramping = Array.from({ length: 60 }, (_, i) => load(addDays(AS_OF, -59 + i), 20 + i * 3));
    expect(
      tile({ ...EMPTY, dailyLoads: ramping, experienceLevel: 'beginner' }, 'fitness').statusKey,
    ).toBe('rampTooFast');
    expect(tile({ ...EMPTY, dailyLoads: steady(AS_OF, 200, 50) }, 'fitness').statusKey).toBe(
      'steady',
    );
    const detraining = steady(addDays(AS_OF, -14), 100, 60);
    expect(tile({ ...EMPTY, dailyLoads: detraining }, 'fitness').statusKey).toBe('declining');
  });

  it('hrv flags low / high against the baseline band; sleep against 7 hours', () => {
    const base: WellnessDay[] = Array.from({ length: 30 }, (_, i) => ({
      date: addDays(AS_OF, -(i + 7)),
      restingHr: 50,
      hrv: i % 2 ? 59 : 61, // mean 60, sd 1 -> floored to 2
      sleepHours: SLEEP_TARGET_HOURS,
    }));
    const recent = (hrv: number, sleepHours: number) =>
      Array.from({ length: 7 }, (_, i) => ({
        date: addDays(AS_OF, -i),
        restingHr: 50,
        hrv,
        sleepHours,
      }));
    const at = (hrv: number, sleep: number) => ({
      ...EMPTY,
      wellness: [...base, ...recent(hrv, sleep)],
    });
    expect(tile(at(60 - HRV_SD_FLOOR_MS, 7), 'hrv').statusKey).toBe('balanced');
    expect(tile(at(60 - HRV_SD_FLOOR_MS - 0.1, 7), 'hrv').statusKey).toBe('low');
    expect(tile(at(62.1, 7), 'hrv').statusKey).toBe('high');
    expect(tile(at(60, SLEEP_TARGET_HOURS), 'sleep').statusKey).toBe('enough');
    expect(tile(at(60, 6.9), 'sleep')).toMatchObject({ statusKey: 'short', value: 6.9 });
    const few = { ...EMPTY, wellness: recent(60, 7) };
    expect(tile(few, 'hrv').statusKey).toBe('insufficient_data');
  });
});

describe('empty reasons', () => {
  it('every tile is empty, with a reason, when there is no data', () => {
    const tiles = metricTiles(EMPTY, AS_OF).tiles;
    for (const t of tiles) {
      expect(t.emptyReason, t.id).not.toBeNull();
      expect(t.value).toBeNull();
      expect(t.statusKey).toBeNull();
      expect(t.tone).toBe('neutral');
      expect(t.change).toBeNull();
      expect(t.sparkline.every((p) => p.value === null)).toBe(true);
    }
    expect(Object.fromEntries(tiles.map((t) => [t.id, t.emptyReason]))).toEqual({
      form: 'noActivities',
      fitness: 'noActivities',
      fatigue: 'noActivities',
      loadRatio: 'noActivities',
      restingHr: 'noReadings',
      hrv: 'noReadings',
      sleep: 'noReadings',
      vdot: 'noVdot',
      racePrediction: 'noPrediction',
      trainingPaces: 'noVdot',
      weeklyVolume: 'noActivities',
      intensity: 'noActivities',
      streak: 'noActivities',
    });
  });

  it('wellness without HRV or sleep: those two are empty, resting HR is not', () => {
    const wellness = demoWellness(NOW).map(({ date, restingHr }) => ({ date, restingHr }));
    const input = { ...DEMO, wellness };
    expect(tile(input, 'restingHr', NOW).emptyReason).toBeNull();
    expect(tile(input, 'hrv', NOW).emptyReason).toBe('noReadings');
    expect(tile(input, 'sleep', NOW).emptyReason).toBe('noReadings');
  });

  it('old readings and old runs say so', () => {
    const input: MetricInput = {
      ...EMPTY,
      wellness: [{ date: addDays(AS_OF, -10), restingHr: 50, hrv: 60, sleepHours: 7 }],
      intensity: [{ date: addDays(AS_OF, -10), easySec: 100, moderateSec: 0, hardSec: 0 }],
    };
    expect(tile(input, 'restingHr').emptyReason).toBe('noRecentReadings');
    expect(tile(input, 'hrv').emptyReason).toBe('noRecentReadings');
    expect(tile(input, 'intensity').emptyReason).toBe('noRecentActivities');
  });

  it('ignores everything after asOf', () => {
    const later = metricTiles(DEMO, addDays(AS_OF, -30));
    const earlier = metricTiles(
      {
        ...DEMO,
        dailyLoads: DEMO.dailyLoads.filter((d) => d.date <= addDays(AS_OF, -30)),
        wellness: DEMO.wellness.filter((d) => d.date <= addDays(AS_OF, -30)),
      },
      addDays(AS_OF, -30),
    );
    expect(later.tiles.find((t) => t.id === 'form')).toEqual(
      earlier.tiles.find((t) => t.id === 'form'),
    );
    expect(later.tiles.find((t) => t.id === 'restingHr')).toEqual(
      earlier.tiles.find((t) => t.id === 'restingHr'),
    );
  });
});

describe('metricDetail', () => {
  for (const id of METRIC_IDS) {
    it(`${id}: a series for each range, the headline and related ids`, () => {
      const def = metricDefinition(id);
      const lengths: number[] = [];
      for (const range of METRIC_RANGES) {
        const d = metricDetail(id, range, DEMO, NOW);
        expect(d).toMatchObject({ id, range, asOf: AS_OF, cadence: def.cadence });
        expect(d.headline).toEqual(tile(DEMO, id, NOW));
        expect(d.related).toEqual([...def.related]);
        expect(d.methodsAnchor).toBe(def.methodsAnchor);
        expect(d.methodKey).toBe(id);
        expect(d.methodValues).toEqual(METRIC_METHOD_VALUES[id]);
        expect(metricMethodText(d)).not.toMatch(/\{\w+\}/);
        expect(d.series.length).toBeGreaterThan(0);
        expect(d.series[d.series.length - 1]?.date).toBe(AS_OF);
        expect(d.from).toBe(d.series[0]?.date);
        if (range !== 'all') {
          expect(daysBetween(d.from ?? '', AS_OF)).toBeLessThan(METRIC_RANGE_DAYS[range]);
        }
        expect(d.explanationKey).toBe(`${id}.${d.headline.statusKey}`);
        for (const units of ['metric', 'imperial'] as const) {
          const text = metricExplanation(d.explanationKey, d.explanationValues, units);
          expect(text).toBeTruthy();
          expect(text).not.toMatch(/\{\w+\}/);
        }
        lengths.push(d.series.length);
      }
      // Wider ranges never have fewer points.
      for (let i = 1; i < lengths.length; i++) {
        expect(lengths[i]).toBeGreaterThanOrEqual(lengths[i - 1] ?? 0);
      }
    });
  }

  it('a daily 4w series is the last 28 days and its points match the tile sparkline', () => {
    const d = metricDetail('fitness', '4w', DEMO, NOW);
    expect(d.series).toHaveLength(28);
    expect(d.series).toEqual(tile(DEMO, 'fitness', NOW).sparkline);
  });

  it('a long range stops at the first data, not before', () => {
    const d = metricDetail('form', '1y', DEMO, NOW);
    expect(d.from).toBe(DEMO.dailyLoads[0]?.date);
    expect(d.series.every((p) => p.value !== null)).toBe(true);
  });

  it('an empty metric has no series and no explanation', () => {
    const d = metricDetail('hrv', '3m', EMPTY, AS_OF);
    expect(d).toMatchObject({
      series: [],
      from: null,
      explanationKey: null,
      explanationValues: {},
      // The method does not depend on data: an empty metric still explains itself.
      methodKey: 'hrv',
      methodValues: METRIC_METHOD_VALUES.hrv,
      methodsAnchor: 'body',
    });
    expect(d.headline.emptyReason).toBe('noReadings');
  });
});

describe('metric inputs', () => {
  it('uses the goal distance, else 10k, for the prediction', () => {
    const p = demoRacePredictionsView(NOW);
    expect(metricPrediction(p, null)?.distanceM).toBe(10_000);
    const half = metricPrediction(p, {
      ...(p.goal as NonNullable<typeof p.goal>),
      distance: 'half',
    });
    expect(half?.distanceM).toBe(21_097.5);
    expect(half?.confidence).toBe(
      p.predictions.find((x) => x.distance === 'half')?.confidenceLevel,
    );
    expect(metricPrediction(null, null)).toBeNull();
  });

  it('sums each day\u2019s intensity seconds and sorts by day', () => {
    const days = intensityDays([], DEMO_PROFILE);
    expect(days).toEqual([]);
    expect(DEMO.intensity.length).toBeGreaterThan(0);
    const dates = DEMO.intensity.map((d) => d.date);
    expect([...dates].sort()).toEqual(dates);
  });
});

describe('wellness.json written before NAV-001', () => {
  let dir: string | undefined;
  afterEach(async () => {
    if (dir) await rm(dir, { recursive: true, force: true });
    dir = undefined;
  });

  it('still parses, with and without the optional HRV and sleep fields', async () => {
    const fixture = await readFile(
      fileURLToPath(new URL('./fixtures/wellness-main.json', import.meta.url)),
      'utf8',
    );
    for (const day of JSON.parse(fixture) as unknown[]) {
      expect(WellnessSchema.safeParse(day).success).toBe(true);
    }
    dir = await mkdtemp(path.join(os.tmpdir(), 'stride-metrics-'));
    await writeFile(path.join(dir, 'wellness.json'), fixture);
    const loaded = await new LocalStore(dir).loadWellness();
    expect(loaded).toHaveLength(5);
    expect(loaded[0]).toEqual({ date: '2026-06-20', restingHr: 51 });
    const t = metricTiles({ ...EMPTY, wellness: loaded }, '2026-06-24').tiles;
    expect(t.find((x) => x.id === 'restingHr')?.value).toBe(50);
    expect(t.find((x) => x.id === 'hrv')?.value).toBe(58.5);
    expect(t.find((x) => x.id === 'sleep')?.value).toBe(6.8);
  });
});
