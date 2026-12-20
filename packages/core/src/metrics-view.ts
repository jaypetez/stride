import type { AthleteProfile, Units } from '@stride/schemas';
import { DEMO_PROFILE } from './fixtures';
import {
  demoMetricInput,
  loadMetricInput,
  METRIC_DEFAULT_PREDICTION_M,
  type MetricDetailView,
  type MetricHubView,
  type MetricId,
  type MetricInput,
  type MetricRange,
  metricDetail,
  metricDetailView,
  metricHubView,
  metricTiles,
} from './metrics/index';
import type { LocalStore } from './store/index';

/**
 * NAV-011: gathers the Progress hub's and detail pages' inputs (the bundled
 * demo season or the store) for `GET /metrics` and `GET /metrics/:id`. The
 * numbers are `metricTiles` / `metricDetail`'s; the text is `metrics/view.ts`.
 * Read-only.
 */

const profileUnits = (p: AthleteProfile | null): Units => p?.units ?? 'metric';
const distanceOf = (input: MetricInput): number =>
  input.prediction?.distanceM ?? METRIC_DEFAULT_PREDICTION_M;

function hubOf(input: MetricInput, asOf: string, units: Units): MetricHubView {
  return metricHubView(metricTiles(input, asOf), units, distanceOf(input));
}

function detailOf(
  input: MetricInput,
  id: MetricId,
  range: MetricRange,
  asOf: string,
  units: Units,
): MetricDetailView {
  const detail = metricDetail(id, range, input, asOf);
  const tiles = metricTiles(input, asOf).tiles;
  const related = detail.related.flatMap((r) => tiles.filter((t) => t.id === r));
  return metricDetailView(detail, related, units, distanceOf(input));
}

/** Demo: the demo season's hub; units default to the demo profile's. */
export function demoMetricHub(nowIso: string, units?: Units): MetricHubView {
  return hubOf(demoMetricInput(nowIso), nowIso, units ?? profileUnits(DEMO_PROFILE));
}

/** Live: the store's hub; units default to the profile's. Read-only. */
export async function loadMetricHub(
  store: LocalStore,
  nowIso: string,
  units?: Units,
): Promise<MetricHubView> {
  const [input, profile] = await Promise.all([
    loadMetricInput(store, nowIso),
    units ? Promise.resolve(null) : store.loadProfile(),
  ]);
  return hubOf(input, nowIso, units ?? profileUnits(profile));
}

/** Demo: one metric's detail page over `range`. */
export function demoMetricDetail(
  id: MetricId,
  range: MetricRange,
  nowIso: string,
  units?: Units,
): MetricDetailView {
  return detailOf(demoMetricInput(nowIso), id, range, nowIso, units ?? profileUnits(DEMO_PROFILE));
}

/** Live: one metric's detail page over `range`. Read-only. */
export async function loadMetricDetail(
  store: LocalStore,
  id: MetricId,
  range: MetricRange,
  nowIso: string,
  units?: Units,
): Promise<MetricDetailView> {
  const [input, profile] = await Promise.all([
    loadMetricInput(store, nowIso),
    units ? Promise.resolve(null) : store.loadProfile(),
  ]);
  return detailOf(input, id, range, nowIso, units ?? profileUnits(profile));
}
