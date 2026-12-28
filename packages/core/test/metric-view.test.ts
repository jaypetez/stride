import { describe, expect, it } from 'vitest';
import { paceLadder } from '../src/coach/plan-visuals';
import { DEMO_NOW_ISO } from '../src/fixtures';
import {
  demoMetricInput,
  METRIC_GROUPS,
  METRIC_IDS,
  type MetricTile,
  metricDetail,
  metricDetailView,
  metricExplanation,
  metricHubView,
  metricTiles,
  metricTileView,
  metricValueText,
  predictionName,
} from '../src/metrics/index';
import { demoMetricDetail, demoMetricHub } from '../src/metrics-view';
import { formatFinishTime } from '../src/science/util';

const NOW = DEMO_NOW_ISO;
const DEMO = demoMetricInput(NOW);

const tile = (over: Partial<MetricTile> & Pick<MetricTile, 'id'>): MetricTile => ({
  group: 'formLoad',
  unit: 'tssPerDay',
  value: null,
  statusKey: null,
  tone: 'neutral',
  change: null,
  cadence: 'daily',
  sparkline: [],
  emptyReason: null,
  ...over,
});

describe('metric tile text (NAV-011)', () => {
  it('reads name, value with unit in full, status and change, in that order', () => {
    const v = metricTileView(
      tile({
        id: 'form',
        value: -8,
        statusKey: 'neutral',
        change: { days: 7, from: -5, to: -8, delta: -3, direction: 'down' },
      }),
      'metric',
    );
    expect(v).toMatchObject({
      name: 'Form',
      valueText: '\u22128.0',
      unitText: null,
      statusWord: 'Neutral',
      changeText: '3.0 since last week',
      changeDirection: 'down',
      emptyText: null,
    });
    expect(v.label).toBe('Form, minus 8.0, Neutral, down 3.0 since last week');
  });

  it('speaks units in full and says when nothing changed', () => {
    const v = metricTileView(
      tile({
        id: 'restingHr',
        unit: 'bpm',
        value: 52,
        statusKey: 'normal',
        change: { days: 7, from: 52, to: 52, delta: 0, direction: 'flat' },
      }),
      'metric',
    );
    expect(v.valueText).toBe('52');
    expect(v.unitText).toBe('bpm');
    expect(v.changeText).toBe('No change since last week');
    expect(v.label).toBe('Resting HR, 52 beats per minute, Normal, No change since last week');
  });

  it('shows the engine empty reason, never a zero', () => {
    const v = metricTileView(tile({ id: 'hrv', unit: 'ms', emptyReason: 'noReadings' }), 'metric');
    expect(v).toMatchObject({ valueText: null, statusWord: null, changeText: null });
    expect(v.emptyText).toBe('No readings yet. Log a morning check-in or connect a watch.');
    expect(v.label).toBe(
      'HRV, no data yet. No readings yet. Log a morning check-in or connect a watch.',
    );
  });

  it('formats times, paces and distances in the chosen units', () => {
    expect(metricValueText('racePrediction', 2525, 'metric')).toEqual({
      text: '42:05',
      unit: null,
      spoken: '42 minutes 5 seconds',
    });
    expect(metricValueText('trainingPaces', 271, 'metric').text).toBe('4:31/km');
    expect(metricValueText('trainingPaces', 271, 'imperial').text).toBe('7:16/mi');
    expect(metricValueText('weeklyVolume', 50, 'metric')).toMatchObject({
      text: '50.0',
      unit: 'km',
    });
    expect(metricValueText('weeklyVolume', 50, 'imperial')).toMatchObject({
      text: '31.1',
      unit: 'mi',
    });
    expect(metricValueText('intensity', 82.5, 'metric').text).toBe('82.5%');
    expect(metricValueText('streak', 1, 'metric').unit).toBe('week');
    expect(predictionName(10_000)).toBe('10k');
    expect(predictionName(21_097.5)).toBe('Half marathon');
    expect(predictionName(12_000)).toBe('12.0 km');
    expect(predictionName(12_000, 'imperial')).toBe('7.5 mi');
  });

  it('shows the same paces as the pace ladder, in miles too', () => {
    // Whole seconds per km turned into miles were often a second off.
    for (let vdot = 30; vdot <= 70; vdot += 0.5) {
      const input = { ...DEMO, vdotSteps: [{ date: '2026-01-01', vdot }] };
      const detail = metricDetail('trainingPaces', '3m', input, NOW);
      for (const units of ['metric', 'imperial'] as const) {
        const ladder = paceLadder(vdot, units);
        const [easy, threshold] = ['E', 'T'].map((z) => ladder.lanes.find((l) => l.zone === z));
        const view = metricDetailView(detail, [], units);
        const clock = (sec: number | undefined) => formatFinishTime(sec);
        expect(view.explanation, `${vdot} ${units}`).toContain(
          `Threshold pace ${clock(threshold?.fastSec)}${ladder.unit}, easy ` +
            `${clock(easy?.slowSec)}-${clock(easy?.fastSec)}${ladder.unit},`,
        );
        expect(view.headline.valueText, `${vdot} ${units}`).toBe(
          `${clock(threshold?.fastSec)}${ladder.unit}`,
        );
        expect(view.series.at(-1)?.value).toBe(threshold?.fastSec);
      }
    }
  });

  it('says the change between two paces as the pace ladder prints them, in miles too', () => {
    const changeOf = (vdot: number, units: 'metric' | 'imperial') => {
      const vdotSteps = [
        { date: '2026-01-01', vdot },
        { date: '2026-07-01', vdot: vdot + 0.4 },
      ];
      const detail = metricDetail('trainingPaces', '3m', { ...DEMO, vdotSteps }, NOW);
      expect(detail.headline.change?.to).toBe(detail.headline.value);
      return metricDetailView(detail, [], units).headline;
    };
    for (let vdot = 30.3; vdot <= 70; vdot += 0.5) {
      for (const units of ['metric', 'imperial'] as const) {
        const threshold = (v: number) => {
          const ladder = paceLadder(v, units);
          return ladder.lanes.find((l) => l.zone === 'T')?.fastSec ?? 0;
        };
        const size = threshold(vdot) - threshold(vdot + 0.4);
        const line = size === 0 ? 'No change' : `${size} s/${units === 'imperial' ? 'mi' : 'km'}`;
        const view = changeOf(vdot, units);
        expect(view.changeText, `${vdot} ${units}`).toBe(`${line} since last month`);
        expect(view.changeDirection, `${vdot} ${units}`).toBe(size === 0 ? 'flat' : 'down');
      }
    }
    expect(changeOf(41.3, 'imperial').changeText).toBe('3 s/mi since last month');
  });

  it('writes the explanation in the runner units, never in the engine ones', () => {
    const paces = {
      thresholdSecPerKm: 309,
      easyFastSecPerKm: 360,
      easySlowSecPerKm: 403,
      vdot: 38,
    };
    expect(metricExplanation('trainingPaces.race', paces, 'metric')).toBe(
      'Threshold pace 5:09/km, easy 6:43-6:00/km, from VDOT 38 set by a race.',
    );
    expect(metricExplanation('trainingPaces.race', paces, 'imperial')).toBe(
      'Threshold pace 8:17/mi, easy 10:49-9:39/mi, from VDOT 38 set by a race.',
    );
    const half = { distanceM: 21_097.5, medianSec: 7228, lowSec: 6960, highSec: 7507 };
    expect(metricExplanation('racePrediction.high', half, 'imperial')).toBe(
      'Estimated half marathon time 2:00:28 (likely 1:56:00-2:05:07). The models agree closely.',
    );
    const odd = { distanceM: 12_000, medianSec: 3000, lowSec: 2900, highSec: 3100 };
    expect(metricExplanation('racePrediction.high', odd, 'metric')).toMatch(
      /^Estimated 12\.0 km time 50:00 \(likely 48:20-51:40\)\./,
    );
    expect(metricExplanation('racePrediction.high', odd, 'imperial')).toMatch(
      /^Estimated 7\.5 mi time /,
    );
    const volume = { km: 50, previousKm: 32.2 };
    expect(metricExplanation('weeklyVolume.normal', volume, 'metric')).toBe(
      '50.0 km in the last 7 days, against 32.2 km the 7 days before.',
    );
    expect(metricExplanation('weeklyVolume.normal', volume, 'imperial')).toBe(
      '31.1 mi in the last 7 days, against 20.0 mi the 7 days before.',
    );
    expect(metricExplanation(null, {}, 'metric')).toBeNull();
  });
});

describe('the hub and detail views on the demo season', () => {
  const hub = metricHubView(metricTiles(DEMO, NOW), 'metric');

  it('groups every tile in hub order, each with a label and no blank value', () => {
    expect(hub.groups.map((g) => g.group)).toEqual([...METRIC_GROUPS]);
    expect(hub.groups.map((g) => g.name)).toEqual([
      'Form and load',
      'Body',
      'Performance',
      'History',
    ]);
    expect(hub.groups.flatMap((g) => g.tiles.map((t) => t.id))).toEqual([...METRIC_IDS]);
    for (const t of hub.groups.flatMap((g) => g.tiles)) {
      expect(t.valueText ?? t.emptyText, t.id).toBeTruthy();
      expect(t.label.startsWith(t.name), t.id).toBe(true);
    }
  });

  it('demoMetricHub is the same view, byte for byte, on every call', () => {
    expect(JSON.stringify(demoMetricHub(NOW))).toBe(JSON.stringify(demoMetricHub(NOW)));
    expect(demoMetricHub(NOW).groups).toEqual(hub.groups);
  });

  it('a detail view has the headline, the series, a chart summary, the explanation and related tiles', () => {
    const d = demoMetricDetail('form', '4w', NOW);
    const raw = metricDetail('form', '4w', DEMO, NOW);
    expect(d.headline).toEqual(hub.groups[0]?.tiles[0]);
    expect(d.series).toEqual(raw.series);
    expect(d.chartSummary).toMatch(/^Form over 4 weeks: 28 days with data, from /);
    expect(d.explanation).toMatch(/^Form is /);
    expect(d.related.map((t) => t.id)).toEqual(['fitness', 'fatigue', 'loadRatio']);
  });

  it('converts the series to miles in imperial', () => {
    const km = metricDetailView(metricDetail('weeklyVolume', '3m', DEMO, NOW), [], 'metric');
    const mi = metricDetailView(metricDetail('weeklyVolume', '3m', DEMO, NOW), [], 'imperial');
    const last = (s: typeof km.series) => s[s.length - 1]?.value ?? 0;
    expect(last(mi.series)).toBeCloseTo(last(km.series) / 1.609344, 1);
    expect(mi.headline.unitText).toBe('mi');
  });

  it('links to the Methods page section when the engine gives an anchor', () => {
    expect(demoMetricDetail('vdot', '3m', NOW).methodsUrl).toMatch(/daniels\.md#vdot$/);
    // NAV-004: every metric now has a Methods section and an engine method sentence.
    const form = demoMetricDetail('form', '3m', NOW);
    expect(form.methodsUrl).toMatch(/daniels\.md#load$/);
    expect(form.method).toMatch(/^Form is yesterday's fitness minus yesterday's fatigue/);
    expect(form.method).not.toMatch(/\{/);
  });
});
