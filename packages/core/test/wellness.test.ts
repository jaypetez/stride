import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import type { CoachContext, RhrTrend, WellnessDay } from '@stride/schemas';
import {
  Readiness,
  RhrTrend as RhrTrendSchema,
  WellnessDay as WellnessSchema,
} from '@stride/schemas';
import { afterEach, describe, expect, it } from 'vitest';
import {
  buildCoachContext,
  COACH_TOOLS,
  formatContext,
  proposeNextWorkout,
  runCoachTool,
  suggestNextWorkout,
} from '../src/coach/index';
import { DEMO_PROFILE, demoActivity, demoHistory, demoWellness } from '../src/fixtures';
import {
  addDays,
  dedupeWellness,
  readiness,
  restingHrTrend,
  upsertWellnessDay,
  wellnessWindow,
} from '../src/science/index';
import { LocalStore } from '../src/store/index';

const AS_OF = '2026-07-09';

/** Readings at `asOf - n` for each `[n, bpm]`. */
function series(entries: Array<[number, number]>, asOf = AS_OF): WellnessDay[] {
  return entries.map(([n, bpm]) => ({ date: addDays(asOf, -n), restingHr: bpm }));
}

/** A steady 30-day baseline (days 7..36 before asOf) alternating 49/51 (mean 50, SD 1). */
const BASELINE: Array<[number, number]> = Array.from({ length: 30 }, (_, i) => [
  i + 7,
  i % 2 === 0 ? 49 : 51,
]);

describe('WellnessDay schema', () => {
  it('accepts a full and a minimal check-in', () => {
    expect(WellnessSchema.parse({ date: AS_OF, restingHr: 48, hrv: 62, sleepHours: 7.5 })).toEqual({
      date: AS_OF,
      restingHr: 48,
      hrv: 62,
      sleepHours: 7.5,
    });
    expect(WellnessSchema.parse({ date: AS_OF, restingHr: 48 })).toEqual({
      date: AS_OF,
      restingHr: 48,
    });
  });

  it('rejects impossible values and bad dates', () => {
    for (const bad of [
      { date: AS_OF, restingHr: 10 },
      { date: AS_OF, restingHr: 200 },
      { date: AS_OF, restingHr: 50.5 },
      { date: '2026-02-30', restingHr: 50 },
      { date: AS_OF, restingHr: 50, sleepHours: 25 },
      { date: AS_OF, restingHr: 50, hrv: 0 },
    ]) {
      expect(WellnessSchema.safeParse(bad).success).toBe(false);
    }
  });
});

describe('restingHrTrend', () => {
  it('flags normal when the latest reading sits inside the band', () => {
    const t = restingHrTrend(series([...BASELINE, [0, 52], [2, 50]]), AS_OF);
    expect(RhrTrendSchema.parse(t)).toEqual(t);
    expect(t).toMatchObject({
      flag: 'normal',
      latest: 52,
      latestDate: AS_OF,
      mean7: 51,
      baseline: 50,
      sd: 1,
      latestDelta: 2,
      mean7Delta: 1,
      // margin = min(5, 2 * max(1, 1.5)) = 3
      bandLow: 47,
      bandHigh: 53,
      recentCount: 2,
      baselineCount: 30,
    });
    expect(t.reason).toContain('within your normal range');
  });

  it('flags elevated above baseline + 2 SD (when that is below +5 bpm)', () => {
    const t = restingHrTrend(series([...BASELINE, [0, 54]]), AS_OF);
    expect(t.flag).toBe('elevated');
    expect(t.latestDelta).toBe(4);
    expect(t.reason).toMatch(/4 bpm above your 30-day baseline of 50 bpm/);
    expect(t.reason).toMatch(/illness/);
  });

  it('caps the margin at +5 bpm for a noisy baseline', () => {
    // Alternating 44/56: mean 50, SD 6 -> 2 SD = 12, so the 5-bpm rule decides.
    const noisy: Array<[number, number]> = BASELINE.map(([n], i) => [n, i % 2 ? 56 : 44]);
    expect(restingHrTrend(series([...noisy, [0, 55]]), AS_OF).flag).toBe('normal');
    const t = restingHrTrend(series([...noisy, [0, 56]]), AS_OF);
    expect(t.flag).toBe('elevated');
    expect(t.bandHigh).toBe(55);
  });

  it('floors the SD so a very steady baseline does not flag a 1-bpm wobble', () => {
    const steady: Array<[number, number]> = BASELINE.map(([n]) => [n, 50]); // SD 0
    expect(restingHrTrend(series([...steady, [0, 52]]), AS_OF).flag).toBe('normal');
    expect(restingHrTrend(series([...steady, [0, 54]]), AS_OF).flag).toBe('elevated');
  });

  it('flags a sustained elevation of the 7-day mean even after a normal morning', () => {
    const t = restingHrTrend(
      series([...BASELINE, [6, 56], [5, 57], [4, 56], [3, 55], [2, 56], [0, 52]]),
      AS_OF,
    );
    expect(t.latest).toBe(52);
    expect(t.flag).toBe('elevated');
    expect(t.reason).toMatch(/7-day mean resting HR/);
  });

  it('keeps the recent week out of its own baseline', () => {
    const t = restingHrTrend(series([...BASELINE, [6, 70], [0, 70]]), AS_OF);
    expect(t.baseline).toBe(50);
    expect(t.baselineCount).toBe(30);
    expect(t.recentCount).toBe(2);
  });

  it('is insufficient without a reading in the last 7 days', () => {
    const t = restingHrTrend(series(BASELINE), AS_OF);
    expect(t.flag).toBe('insufficient_data');
    expect(t.latest).toBeNull();
    expect(t.reason).toMatch(/No resting-HR reading in the last 7 days/);
  });

  it('is insufficient with fewer than 5 baseline readings', () => {
    const t = restingHrTrend(
      series([
        [10, 50],
        [12, 51],
        [14, 49],
        [16, 50],
        [0, 60],
      ]),
      AS_OF,
    );
    expect(t.flag).toBe('insufficient_data');
    expect(t.baselineCount).toBe(4);
    expect(t.reason).toMatch(/Only 4 resting-HR readings .* \(needs 5\)/);
    expect(
      restingHrTrend(
        series([
          [10, 50],
          [0, 60],
        ]),
        AS_OF,
      ).reason,
    ).toMatch(/Only 1 resting-HR reading in/);
  });

  it('is insufficient with no data at all', () => {
    const t = restingHrTrend([], AS_OF);
    expect(t).toMatchObject({ flag: 'insufficient_data', recentCount: 0, baselineCount: 0 });
    expect(t.baseline).toBeNull();
  });

  it('ignores readings after asOf and accepts a full ISO datetime', () => {
    const days = series([...BASELINE, [0, 51], [-1, 80]]);
    const t = restingHrTrend(days, `${AS_OF}T18:30:00Z`);
    expect(t.asOf).toBe(AS_OF);
    expect(t.latest).toBe(51);
  });

  it('keeps the last entry for a duplicated date', () => {
    const days = [...series([...BASELINE, [0, 70]]), { date: AS_OF, restingHr: 51 }];
    expect(restingHrTrend(days, AS_OF)).toMatchObject({ latest: 51, flag: 'normal' });
  });

  it('is deterministic (same input -> same output)', () => {
    const days = series([...BASELINE, [0, 54]]);
    expect(restingHrTrend(days, AS_OF)).toEqual(restingHrTrend([...days], AS_OF));
  });
});

describe('wellness series helpers', () => {
  it('dedupes by date (last wins) and sorts', () => {
    const out = dedupeWellness([
      { date: '2026-07-03', restingHr: 50 },
      { date: '2026-07-01', restingHr: 48 },
      { date: '2026-07-03', restingHr: 52 },
    ]);
    expect(out).toEqual([
      { date: '2026-07-01', restingHr: 48 },
      { date: '2026-07-03', restingHr: 52 },
    ]);
    expect(upsertWellnessDay(out, { date: '2026-07-01', restingHr: 47 })[0]?.restingHr).toBe(47);
  });

  it('windows to the 37 days the trend reads', () => {
    const days = series([
      [37, 50],
      [36, 50],
      [0, 50],
      [-1, 50],
    ]);
    expect(wellnessWindow(days, AS_OF).map((d) => d.date)).toEqual([addDays(AS_OF, -36), AS_OF]);
  });
});

const normal = (): RhrTrend => restingHrTrend(series([...BASELINE, [0, 50]]), AS_OF);
const elevated = (): RhrTrend => restingHrTrend(series([...BASELINE, [0, 58]]), AS_OF);

describe('readiness', () => {
  it('is high with a normal RHR, fresh form and an ok workload', () => {
    const r = readiness({ rhr: normal(), tsb: 2, acwrFlag: 'ok' });
    expect(Readiness.parse(r)).toEqual(r);
    expect(r).toMatchObject({ score: 100, level: 'high', insufficientData: false });
    expect(r.reasons).toHaveLength(3);
    expect(r.reasons[0]).toMatch(/normal range/);
    expect(r.reasons[1]).toMatch(/TSB 2/);
    expect(r.reasons[2]).toMatch(/not elevated/);
  });

  it('is low with an elevated RHR alone (45-point penalty)', () => {
    const r = readiness({ rhr: elevated(), tsb: 0, acwrFlag: 'ok' });
    expect(r).toMatchObject({ score: 55, level: 'low' });
    expect(r.reasons[0]).toMatch(/above your 30-day baseline/);
  });

  it.each([
    [-5, 'ok', 100, 'high'],
    [-10, 'ok', 100, 'high'],
    [-15, 'ok', 90, 'high'],
    [-25, 'ok', 80, 'high'],
    [-25, 'high', 65, 'moderate'],
    [-35, 'ok', 65, 'moderate'],
    [-35, 'high', 50, 'low'],
    [-35, 'very_high', 35, 'low'],
    [0, 'very_high', 70, 'moderate'],
    [0, 'low', 100, 'high'],
  ] as const)('normal RHR, TSB %d, ACWR %s -> %d (%s)', (tsb, acwrFlag, score, level) => {
    expect(readiness({ rhr: normal(), tsb, acwrFlag })).toMatchObject({ score, level });
  });

  it('clamps at 0 when everything is bad', () => {
    expect(readiness({ rhr: elevated(), tsb: -40, acwrFlag: 'very_high' })).toMatchObject({
      score: 0,
      level: 'low',
    });
  });

  it('works from resting HR alone when there is no training-load data', () => {
    const r = readiness({ rhr: normal() });
    expect(r).toMatchObject({ score: 100, level: 'high' });
    expect(r.reasons).toHaveLength(2);
    expect(r.reasons[1]).toMatch(/No training-load data/);
  });

  it('insufficient resting-HR data gives a neutral 50 with a reason, whatever the load', () => {
    const r = readiness({ rhr: restingHrTrend([], AS_OF), tsb: -40, acwrFlag: 'very_high' });
    expect(r).toMatchObject({ score: 50, level: 'unknown', insufficientData: true });
    expect(r.reasons[0]).toMatch(/No resting-HR reading/);
    expect(r.reasons[1]).toMatch(/neutral/);
  });
});

describe('readiness in the coach context and next-workout advice', () => {
  const activities = [...demoHistory(), demoActivity()];
  const asOfDate = '2026-07-09T00:00:00Z';

  it('adds readiness only when wellness is supplied', () => {
    const without = buildCoachContext({ activities, profile: DEMO_PROFILE, asOfDate });
    expect(without.readiness).toBeUndefined();
    const withDemo = buildCoachContext({
      activities,
      profile: DEMO_PROFILE,
      asOfDate,
      wellness: demoWellness(asOfDate),
    });
    expect(withDemo.readiness?.insufficientData).toBe(false);
    expect(withDemo.readiness?.reasons[0]).toMatch(/normal range/);
    const empty = buildCoachContext({ activities, profile: DEMO_PROFILE, asOfDate, wellness: [] });
    expect(empty.readiness).toMatchObject({ level: 'unknown', score: 50 });
  });

  it('demo wellness has a normal trend over the full 37-day window', () => {
    const t = restingHrTrend(demoWellness(asOfDate), asOfDate);
    expect(t.flag).toBe('normal');
    expect(t.baselineCount).toBeGreaterThanOrEqual(20);
    expect(t.latestDate).toBe('2026-07-09');
  });

  it('an elevated RHR downgrades the demo next workout and says why', () => {
    const wellness = upsertWellnessDay(demoWellness(asOfDate), {
      date: '2026-07-09',
      restingHr: 62,
    });
    const ctx = buildCoachContext({ activities, profile: DEMO_PROFILE, asOfDate, wellness });
    expect(ctx.readiness?.level).toBe('low');
    const w = proposeNextWorkout(ctx, DEMO_PROFILE);
    expect(['easy', 'recovery']).toContain(w.type);
    expect(w.rationale).toMatch(/readiness is low/);
    expect(w.rationale).toMatch(/above your 30-day baseline/);
  });

  it('the coach prompt carries the score and reasons but never the raw series', () => {
    const wellness = demoWellness(asOfDate);
    const ctx = buildCoachContext({ activities, profile: DEMO_PROFILE, asOfDate, wellness });
    const text = formatContext(ctx);
    expect(text).toMatch(/Readiness today: \d+\/100 \(\w+\)\. Reasons: Resting HR/);
    // No per-day entries: the readiness line cites no dates, and no raw-series
    // fields appear anywhere.
    const line = text.split('\n').find((l) => l.startsWith('Readiness today')) ?? '';
    expect(line).not.toMatch(/\d{4}-\d{2}-\d{2}/);
    expect(text).not.toMatch(/restingHr|wellness/i);
    expect(Object.keys(ctx)).not.toContain('wellness');
    expect(Object.keys(ctx.readiness ?? {}).sort()).toEqual([
      'insufficientData',
      'level',
      'reasons',
      'score',
    ]);
  });

  it('get_next_workout_inputs exposes readiness (null without wellness)', async () => {
    expect(COACH_TOOLS.find((t) => t.name === 'get_next_workout_inputs')).toBeDefined();
    const ctx = (wellness?: WellnessDay[]): CoachContext =>
      buildCoachContext({ activities, profile: DEMO_PROFILE, asOfDate, wellness });
    const provider = (c: CoachContext) => ({
      getContext: () => c,
      getZones: () => ({ hr: [], pace: [] }),
    });
    const none = await runCoachTool(provider(ctx()), 'get_next_workout_inputs');
    expect((none.data as { readiness: unknown }).readiness).toBeNull();
    const some = await runCoachTool(
      provider(ctx(demoWellness(asOfDate))),
      'get_next_workout_inputs',
    );
    expect((some.data as { readiness: { score: number } }).readiness.score).toBeTypeOf('number');
  });

  it('suggestNextWorkout never prescribes a hard session with low readiness', async () => {
    const wellness = upsertWellnessDay(demoWellness(asOfDate), {
      date: '2026-07-09',
      restingHr: 65,
    });
    const ctx = buildCoachContext({ activities, profile: DEMO_PROFILE, asOfDate, wellness });
    const out = await suggestNextWorkout({ context: ctx, profile: DEMO_PROFILE });
    expect(['easy', 'recovery']).toContain(out.type);
  });
});

describe('LocalStore wellness', () => {
  let dir: string | undefined;
  afterEach(async () => {
    if (dir) await rm(dir, { recursive: true, force: true });
    dir = undefined;
  });

  it('starts empty, upserts one entry per day, and persists durably', async () => {
    dir = await mkdtemp(path.join(os.tmpdir(), 'stride-wellness-'));
    const store = new LocalStore(dir);
    expect(await store.loadWellness()).toEqual([]);
    await store.upsertWellness({ date: '2026-07-02', restingHr: 50 });
    await store.upsertWellness({ date: '2026-07-01', restingHr: 49, sleepHours: 7 });
    const after = await store.upsertWellness({ date: '2026-07-02', restingHr: 53, hrv: 60 });
    expect(after).toEqual([
      { date: '2026-07-01', restingHr: 49, sleepHours: 7 },
      { date: '2026-07-02', restingHr: 53, hrv: 60 },
    ]);
    // A fresh store instance reads the same file back.
    expect(await new LocalStore(dir).loadWellness()).toEqual(after);
    expect(JSON.parse(await readFile(path.join(dir, 'wellness.json'), 'utf8'))).toEqual(after);
  });

  it('serializes concurrent check-ins without losing one', async () => {
    dir = await mkdtemp(path.join(os.tmpdir(), 'stride-wellness-'));
    const store = new LocalStore(dir);
    await Promise.all(
      Array.from({ length: 5 }, (_, i) =>
        store.upsertWellness({ date: addDays('2026-07-01', i), restingHr: 50 + i }),
      ),
    );
    expect(await store.loadWellness()).toHaveLength(5);
  });

  it('rejects an invalid check-in and skips corrupt stored records', async () => {
    dir = await mkdtemp(path.join(os.tmpdir(), 'stride-wellness-'));
    const store = new LocalStore(dir);
    await expect(store.upsertWellness({ date: 'nope', restingHr: 50 })).rejects.toThrow();
    await writeFile(
      path.join(dir, 'wellness.json'),
      JSON.stringify([{ date: '2026-07-01', restingHr: 50 }, { date: 'x' }]),
    );
    expect(await store.loadWellness()).toEqual([{ date: '2026-07-01', restingHr: 50 }]);
    await writeFile(path.join(dir, 'wellness.json'), '{"not":"an array"}');
    expect(await store.loadWellness()).toEqual([]);
  });

  it('saveWellness dedupes and is wiped by clear()', async () => {
    dir = await mkdtemp(path.join(os.tmpdir(), 'stride-wellness-'));
    const store = new LocalStore(dir);
    await store.saveWellness([
      { date: '2026-07-01', restingHr: 50 },
      { date: '2026-07-01', restingHr: 51 },
    ]);
    expect(await store.loadWellness()).toEqual([{ date: '2026-07-01', restingHr: 51 }]);
    await store.clear();
    expect(await store.loadWellness()).toEqual([]);
  });
});
