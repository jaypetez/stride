/**
 * NAV-011: the Progress hub and detail pages as text, for surfaces that only
 * lay out (the web, through `GET /metrics`). Every word and formatted number a
 * tile shows comes from here: the metric's name, its value with unit, the
 * status word, the change as words and the one spoken label a tile reads
 * (docs/design/progress.md §1). The numbers themselves are `metricTiles` /
 * `metricDetail`'s, already rounded; this only formats and joins them.
 */

import type { Units } from '@stride/schemas';
import { DANIELS_DOCS_URL } from '../coach/paces';
import { METERS_PER_MILE, raceLengthText } from '../science/pacing';
import { standardDistanceLabel } from '../science/race';
import { formatFinishTime, formatPace } from '../science/util';
import {
  METRIC_EMPTY_TEXT,
  METRIC_EXPLANATIONS,
  METRIC_GROUPS,
  METRIC_STATUS_WORDS,
  type MetricGroup,
  type MetricId,
  metricDefinition,
  renderMetricText,
} from './catalogue';
import { METRIC_DEFAULT_PREDICTION_M } from './input';
import {
  changeDirectionOf,
  type MetricChange,
  type MetricDetail,
  type MetricSeriesPoint,
  type MetricTile,
  type MetricTiles,
  metricMethodText,
} from './tiles';

/** Display names, in catalogue order. `racePrediction` is named after its distance ({@link metricName}). */
export const METRIC_NAMES: Readonly<Record<MetricId, string>> = {
  form: 'Form',
  fitness: 'Fitness',
  fatigue: 'Fatigue',
  loadRatio: 'Load ratio',
  restingHr: 'Resting HR',
  hrv: 'HRV',
  sleep: 'Sleep',
  vdot: 'VDOT',
  racePrediction: 'Race prediction',
  trainingPaces: 'Threshold pace',
  weeklyVolume: 'Weekly volume',
  intensity: 'Easy share',
  streak: 'Streak',
};

/** The hub's group headings (docs/design/progress.md §2). */
export const METRIC_GROUP_NAMES: Readonly<Record<MetricGroup, string>> = {
  formLoad: 'Form and load',
  body: 'Body',
  performance: 'Performance',
  history: 'History',
};

/** The range switch's labels and their spoken forms. */
export const METRIC_RANGE_LABELS = {
  '4w': { label: '4w', spoken: '4 weeks' },
  '3m': { label: '3m', spoken: '3 months' },
  '1y': { label: '1y', spoken: '1 year' },
  all: { label: 'All', spoken: 'All time' },
} as const;

/** One tile as text. With `emptyText` set, the value, status and change are null. */
export interface MetricTileView {
  id: MetricId;
  name: string;
  tone: MetricTile['tone'];
  /** The value as shown, e.g. `"−8.0"`, `"62"`, `"42:05"`, `"4:31/km"`. */
  valueText: string | null;
  /** The unit after it (`"bpm"`, `"ms"`, `"h"`, `"km"`); null when the value carries its own. */
  unitText: string | null;
  statusWord: string | null;
  /** The change as words, e.g. `"3 since last week"`; `"No change since last week"` when flat. */
  changeText: string | null;
  /** The direction of the change, for its arrow; the words carry it for screen readers. */
  changeDirection: 'up' | 'down' | 'flat' | null;
  emptyText: string | null;
  /** The one spoken label: name, value with unit in full, status, change. */
  label: string;
  /** 28 daily or 8 weekly points, oldest first (the engine's sparkline, unchanged). */
  sparkline: MetricSeriesPoint[];
}

/** One group of the hub, in hub order. */
export interface MetricGroupView {
  group: MetricGroup;
  name: string;
  tiles: MetricTileView[];
}

/** The hub as text. */
export interface MetricHubView {
  asOf: string;
  units: Units;
  groups: MetricGroupView[];
}

/** A detail page as text. */
export interface MetricDetailView {
  id: MetricId;
  range: MetricDetail['range'];
  asOf: string;
  cadence: MetricDetail['cadence'];
  units: Units;
  headline: MetricTileView;
  /** The range's points in display units, oldest first. */
  series: MetricSeriesPoint[];
  /** One sentence describing the chart, its text alternative. */
  chartSummary: string;
  /** "What it means": the explanation template filled in; null when empty or without a status. */
  explanation: string | null;
  /** "How Stride works it out": the engine's method sentence with its constants (NAV-004). */
  method: string;
  /** The Methods page section, as a link; null hides it. */
  methodsUrl: string | null;
  related: MetricTileView[];
}

const MINUS = '\u2212';

/** A rounded number as shown: `decimals` places, a true minus sign. */
function numberText(x: number, decimals: number, signed = false): string {
  const abs = Math.abs(x).toFixed(decimals);
  if (x < 0 && Number(abs) !== 0) return `${MINUS}${abs}`;
  return signed && x > 0 ? `+${abs}` : abs;
}

const kmToUnits = (km: number, units: Units): number =>
  units === 'imperial' ? (km * 1000) / METERS_PER_MILE : km;

const paceToUnits = (secPerKm: number, units: Units): number =>
  units === 'imperial' ? (secPerKm * METERS_PER_MILE) / 1000 : secPerKm;

/** A seconds-per-km pace as `m:ss/km` or `m:ss/mi`. */
function paceText(secPerKm: number, units: Units): string {
  const text = formatPace(paceToUnits(secPerKm, units));
  return units === 'imperial' ? text.replace('/km', '/mi') : text;
}

const distanceUnit = (units: Units): string => (units === 'imperial' ? 'mi' : 'km');

/** A race distance in words: its label (`"10k"`, `"half marathon"`), else its length (`"12.0 km"`, `"7.5 mi"`). */
function raceDistanceText(distanceM: number, units: Units): string {
  return standardDistanceLabel(distanceM) ?? raceLengthText(distanceM, units);
}

/** The race prediction's name: {@link raceDistanceText} with a capital (`"Half marathon"`). */
export function predictionName(distanceM: number, units: Units = 'metric'): string {
  const name = raceDistanceText(distanceM, units);
  return name.charAt(0).toUpperCase() + name.slice(1);
}

/** A metric's display name; the prediction is named after `predictionDistanceM`. */
export function metricName(
  id: MetricId,
  predictionDistanceM: number,
  units: Units = 'metric',
): string {
  return id === 'racePrediction' ? predictionName(predictionDistanceM, units) : METRIC_NAMES[id];
}

interface ValueText {
  text: string;
  unit: string | null;
  /** The value read aloud, unit in full. */
  spoken: string;
}

/** A metric value (as the engine rounded it) in display units: shown and spoken. */
export function metricValueText(id: MetricId, value: number, units: Units): ValueText {
  const def = metricDefinition(id);
  const n = (x: number, signed = false) => numberText(x, def.decimals, signed);
  const spokenNumber = (text: string) =>
    text.startsWith(MINUS) ? `minus ${text.slice(1)}` : text.replace(/^\+/, 'plus ');
  switch (def.unit) {
    case 'tssPerDay':
    case 'ratio':
    case 'vdot': {
      const text = n(value, id === 'form');
      return { text, unit: null, spoken: spokenNumber(text) };
    }
    case 'bpm':
      return { text: n(value), unit: 'bpm', spoken: `${n(value)} beats per minute` };
    case 'ms':
      return { text: n(value), unit: 'ms', spoken: `${n(value)} milliseconds` };
    case 'hours':
      return { text: n(value), unit: 'h', spoken: `${n(value)} hours` };
    case 'seconds': {
      const text = formatFinishTime(value);
      return { text, unit: null, spoken: clockSpoken(value) };
    }
    case 'secPerKm': {
      const text = paceText(value, units);
      const per = units === 'imperial' ? 'mile' : 'kilometre';
      return {
        text,
        unit: null,
        spoken: `${clockSpoken(paceToUnits(value, units))} per ${per}`,
      };
    }
    case 'km': {
      const shown = n(kmToUnits(value, units));
      const unit = units === 'imperial' ? 'mi' : 'km';
      return {
        text: shown,
        unit,
        spoken: `${shown} ${units === 'imperial' ? 'miles' : 'kilometres'}`,
      };
    }
    case 'percent':
      return { text: `${n(value)}%`, unit: null, spoken: `${n(value)} percent` };
    case 'weeks':
      return {
        text: n(value),
        unit: value === 1 ? 'week' : 'weeks',
        spoken: `${n(value)} ${value === 1 ? 'week' : 'weeks'}`,
      };
  }
}

/** Seconds read aloud: "42 minutes 5 seconds", "1 hour 31 minutes 31 seconds". */
function clockSpoken(sec: number): string {
  const total = Math.round(sec);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  const part = (v: number, word: string) => `${v} ${word}${v === 1 ? '' : 's'}`;
  return [h > 0 ? part(h, 'hour') : null, m > 0 ? part(m, 'minute') : null, part(s, 'second')]
    .filter((p): p is string => p !== null)
    .join(' ');
}

/** "since last week" (7 days) or "since last month" (28 days). */
function sinceText(days: number): string {
  return days <= 7 ? 'since last week' : 'since last month';
}

/**
 * A pace's change as the runner reads it: the two paces as they are printed in `units`, in whole seconds, and the
 * difference between those. So the line agrees with the paces beside it.
 */
export function paceChangeIn(change: MetricChange, units: Units): MetricChange {
  const from = Math.round(paceToUnits(change.from, units));
  const to = Math.round(paceToUnits(change.to, units));
  return { ...change, from, to, delta: to - from, direction: changeDirectionOf(to - from) };
}

/** The change's size in display units (no sign: the direction carries it). A pace's delta is in `units` already. */
function changeSize(id: MetricId, delta: number, units: Units): ValueText {
  const def = metricDefinition(id);
  const abs = Math.abs(delta);
  if (def.unit === 'seconds') {
    return { text: formatFinishTime(abs), unit: null, spoken: clockSpoken(abs) };
  }
  if (def.unit === 'secPerKm') {
    return {
      text: `${abs} s${units === 'imperial' ? '/mi' : '/km'}`,
      unit: null,
      spoken: `${abs} seconds per ${units === 'imperial' ? 'mile' : 'kilometre'}`,
    };
  }
  // Same units as the value, without the form's sign.
  const v = metricValueText(id === 'form' ? 'fitness' : id, abs, units);
  const text = def.unit === 'percent' ? v.text : v.unit ? `${v.text} ${v.unit}` : v.text;
  return { text, unit: null, spoken: v.spoken };
}

/** One tile as text: name, value and unit, status word, change, spoken label. */
export function metricTileView(
  tile: MetricTile,
  units: Units,
  predictionDistanceM: number = METRIC_DEFAULT_PREDICTION_M,
): MetricTileView {
  const name = metricName(tile.id, predictionDistanceM, units);
  const base = { id: tile.id, name, tone: tile.tone, sparkline: tile.sparkline };
  if (tile.emptyReason || tile.value === null) {
    const emptyText = tile.emptyReason ? METRIC_EMPTY_TEXT[tile.emptyReason] : 'No data yet.';
    return {
      ...base,
      valueText: null,
      unitText: null,
      statusWord: null,
      changeText: null,
      changeDirection: null,
      emptyText,
      label: `${name}, no data yet. ${emptyText}`,
    };
  }
  const value = metricValueText(tile.id, tile.value, units);
  const statusWord = tile.statusKey
    ? (METRIC_STATUS_WORDS[`${tile.id}.${tile.statusKey}`] ?? null)
    : null;
  let changeText: string | null = null;
  let changeSpoken: string | null = null;
  const change =
    tile.change && tile.unit === 'secPerKm' ? paceChangeIn(tile.change, units) : tile.change;
  if (change) {
    const since = sinceText(change.days);
    if (change.direction === 'flat') {
      changeText = `No change ${since}`;
      changeSpoken = changeText;
    } else {
      const size = changeSize(tile.id, change.delta, units);
      changeText = `${size.text} ${since}`;
      changeSpoken = `${change.direction} ${size.spoken} ${since}`;
    }
  }
  return {
    ...base,
    valueText: value.text,
    unitText: value.unit,
    statusWord,
    changeText,
    changeDirection: change?.direction ?? null,
    emptyText: null,
    label: [name, value.spoken, statusWord, changeSpoken].filter(Boolean).join(', '),
  };
}

/** The hub: every tile as text, grouped in hub order. */
export function metricHubView(
  tiles: MetricTiles,
  units: Units,
  predictionDistanceM: number = METRIC_DEFAULT_PREDICTION_M,
): MetricHubView {
  const views = tiles.tiles.map((t) => metricTileView(t, units, predictionDistanceM));
  return {
    asOf: tiles.asOf,
    units,
    groups: METRIC_GROUPS.map((group) => ({
      group,
      name: METRIC_GROUP_NAMES[group],
      tiles: views.filter((v) => metricDefinition(v.id).group === group),
    })),
  };
}

/** A series value in display units (km -> mi, s/km -> s/mi); others unchanged. */
function seriesValue(id: MetricId, value: number | null, units: Units): number | null {
  if (value === null) return null;
  const unit = metricDefinition(id).unit;
  if (unit === 'km') return Number(kmToUnits(value, units).toFixed(metricDefinition(id).decimals));
  if (unit === 'secPerKm') return Math.round(paceToUnits(value, units));
  return value;
}

/** One explanation value as its template prints it: times and paces as a clock, distances in the runner's unit. */
function explanationText(name: string, value: number, units: Units): string | number {
  if (name.endsWith('SecPerKm')) return formatFinishTime(paceToUnits(value, units));
  switch (name) {
    case 'medianSec':
    case 'lowSec':
    case 'highSec':
      return formatFinishTime(value);
    case 'distanceM':
      return raceDistanceText(value, units);
    case 'km':
    case 'previousKm':
      return metricValueText('weeklyVolume', value, units).text;
    default:
      return value;
  }
}

/** "What it means": `key`'s template with `values` in `units`; null without a key or for an unknown one. */
export function metricExplanation(
  key: string | null,
  values: Readonly<Record<string, number>>,
  units: Units,
): string | null {
  const template = key === null ? undefined : METRIC_EXPLANATIONS[key];
  if (template === undefined) return null;
  const texts: Record<string, string | number> = {
    perUnit: `/${distanceUnit(units)}`,
    distanceUnit: distanceUnit(units),
  };
  for (const [name, value] of Object.entries(values)) {
    texts[name] = explanationText(name, value, units);
  }
  return renderMetricText(template, texts);
}

/** A detail page as text: headline, series in display units, chart summary, explanation, Methods link, related tiles. */
export function metricDetailView(
  detail: MetricDetail,
  related: MetricTile[],
  units: Units,
  predictionDistanceM: number = METRIC_DEFAULT_PREDICTION_M,
): MetricDetailView {
  const headline = metricTileView(detail.headline, units, predictionDistanceM);
  const series = detail.series.map((p) => ({
    date: p.date,
    value: seriesValue(detail.id, p.value, units),
  }));
  const known = detail.series.filter((p) => p.value !== null);
  const range = METRIC_RANGE_LABELS[detail.range].spoken.toLowerCase();
  let chartSummary: string;
  if (known.length === 0) {
    chartSummary = `${headline.name}: no data for ${range}.`;
  } else {
    const first = known[0] as MetricSeriesPoint;
    const last = known[known.length - 1] as MetricSeriesPoint;
    const from = metricValueText(detail.id, first.value as number, units);
    const to = metricValueText(detail.id, last.value as number, units);
    const show = (v: ValueText) => (v.unit ? `${v.text} ${v.unit}` : v.text);
    chartSummary = `${headline.name} over ${range}: ${known.length} ${
      detail.cadence === 'daily' ? 'days' : 'weeks'
    } with data, from ${show(from)} on ${first.date} to ${show(to)} on ${last.date}.`;
  }
  return {
    id: detail.id,
    range: detail.range,
    asOf: detail.asOf,
    cadence: detail.cadence,
    units,
    headline,
    series,
    chartSummary,
    explanation: metricExplanation(detail.explanationKey, detail.explanationValues, units),
    method: metricMethodText(detail),
    methodsUrl: detail.methodsAnchor ? `${DANIELS_DOCS_URL}#${detail.methodsAnchor}` : null,
    related: related.map((t) => metricTileView(t, units, predictionDistanceM)),
  };
}
