import type { AppType } from '@stride/api';
import { CLEARED_CONFIRM } from '@stride/core/hold-words';
import { hc, parseResponse } from 'hono/client';

// Consume the API through Hono's typed `hc` RPC client (GOAL §6): request and
// response types flow straight from the API's exported `AppType`, so there are no
// hand-maintained response interfaces to drift. `parseResponse` returns the typed
// success body and throws a structured error on any non-2xx (which React Query
// surfaces as `isError`). Demo mode is the default; the base defaults to `/api`,
// which Vite proxies to the API in dev (see vite.config.ts).
const base = import.meta.env.VITE_API_BASE ?? '/api';
const client = hc<AppType>(base);

export type RaceOption = '5k' | '10k' | 'half' | 'marathon';
/** MVP-026: a race plan, or a no-race "build my fitness" block (4–16 weeks). */
export type PlanKindOption = 'race' | 'build';
/** RACE-012: the user's verdict on a detected race. */
export type RaceVerdictOption = 'confirmed' | 'rejected';
/** NAV-011: a metric detail page's range. */
export type MetricRangeOption = '4w' | '3m' | '1y' | 'all';
/** RACE-015: race-day split strategy. */
export type PacingStrategyOption = 'even' | 'negative';

/** The API's CSRF guard wants this on every change, also one without a body. */
const JSON_HEADERS = { headers: { 'content-type': 'application/json' } };
const demoQuery = (demo: boolean) => (demo ? { demo: 'true' } : {});
/** Only send a `note` when the athlete actually typed one. */
const noteQuery = (note?: string) => (note?.trim() ? { note: note.trim() } : {});
/** Only send `rhr` when the athlete entered one. */
const rhrQuery = (rhr?: number) => (rhr !== undefined ? { rhr: String(rhr) } : {});
/** Today's running conditions (RACE-022), °C. Never stored: sent per request. */
export interface Conditions {
  tempC: number;
  dewPointC: number;
}
const conditionsQuery = (c?: Conditions) =>
  c ? { temp: String(c.tempC), dewpoint: String(c.dewPointC) } : {};

export const api = {
  health: () => parseResponse(client.health.$get()),
  profile: () => parseResponse(client.profile.$get()),
  pmc: (demo: boolean) => parseResponse(client.pmc.$get({ query: demoQuery(demo) })),
  activities: (demo: boolean) => parseResponse(client.activities.$get({ query: demoQuery(demo) })),
  /** NAV-012: one run and its route (read-only). */
  activity: (id: string, demo: boolean) =>
    parseResponse(client.activities[':id'].$get({ param: { id }, query: demoQuery(demo) })),
  analyze: (id: string, note?: string) =>
    parseResponse(client.analyze[':id'].$get({ param: { id }, query: noteQuery(note) })),
  /**
   * `rhr` (RACE-023) is applied by the API in memory for this request only;
   * `conditions` (RACE-022) heat-adjust the target paces, also never stored.
   */
  next: (demo: boolean, note?: string, rhr?: number, conditions?: Conditions) =>
    parseResponse(
      client.next.$get({
        query: {
          ...demoQuery(demo),
          ...noteQuery(note),
          ...rhrQuery(rhr),
          ...conditionsQuery(conditions),
        },
      }),
    ),
  /** RHR trend, charted window and readiness. `rhr` is applied in memory only. */
  wellness: (demo: boolean, rhr?: number) =>
    parseResponse(client.wellness.$get({ query: { ...demoQuery(demo), ...rhrQuery(rhr) } })),
  /** Save a morning check-in (live). `demo: true` is read-only on the API. */
  checkIn: (body: { restingHr: number; date?: string; demo?: boolean }) =>
    parseResponse(client.wellness.$post({ json: body })),
  /** #1279: what a kept illness check-in leaves of training; never what was reported. */
  heldTraining: (demo: boolean) =>
    parseResponse(client['check-in'].$get({ query: demoQuery(demo) })),
  /** Report the note, once per submit (live only): the API keeps an illness in it, not the note. */
  reportNote: (note: string) => parseResponse(client['check-in'].$post({ json: { note } })),
  /** Delete the kept answer; the API refuses that for a stop. */
  deleteAnswer: () =>
    parseResponse(client['check-in'].$delete({ query: {} }, JSON_HEADERS)),
  /** End a stop, with the words of the apps' button. */
  confirmCleared: () =>
    parseResponse(client['check-in'].cleared.$post({ json: { confirm: CLEARED_CONFIRM } })),
  /** Personal records per standard distance with history (RACE-013). */
  prs: (demo: boolean) => parseResponse(client.prs.$get({ query: demoQuery(demo) })),
  /** Shoe mileage and retire-soon status (RACE-021). */
  shoes: (demo: boolean) => parseResponse(client.shoes.$get({ query: demoQuery(demo) })),
  /** RACE-012: detected races (overrides applied) and near-miss candidates. */
  races: (demo: boolean) => parseResponse(client.races.$get({ query: demoQuery(demo) })),
  /** Confirm or reject one race in the live store (the UI never sends this in demo). */
  raceVerdict: (id: string, override: RaceVerdictOption) =>
    parseResponse(client.races[':id'].$patch({ param: { id }, json: { override } })),
  /** RACE-020: training calendar heatmap and day/week streaks (read-only). */
  calendar: (demo: boolean) => parseResponse(client.calendar.$get({ query: demoQuery(demo) })),
  /** RACE-014: race-time estimates and the goal-time rating (read-only). */
  predictions: (demo: boolean) =>
    parseResponse(client.predictions.$get({ query: demoQuery(demo) })),
  /** PLAN-045: VDOT step history, the prediction band to race day and the axis (read-only). */
  vdot: (demo: boolean) => parseResponse(client.vdot.$get({ query: demoQuery(demo) })),
  /** PLAN-044: the pace ladder and the VDOT's provenance (read-only). */
  paces: (demo: boolean) => parseResponse(client.paces.$get({ query: demoQuery(demo) })),
  /** NAV-011: the Progress hub, every metric tile as text (read-only). */
  metrics: (demo: boolean) => parseResponse(client.metrics.$get({ query: demoQuery(demo) })),
  /** NAV-011: one metric's detail page over a range (read-only). */
  metric: (id: string, range: MetricRangeOption, demo: boolean) =>
    parseResponse(
      client.metrics[':id'].$get({ param: { id }, query: { ...demoQuery(demo), range } }),
    ),
  /**
   * RACE-015: race-day target splits and the taper check. Read-only on the API in
   * both modes; the course profile is already parsed and resampled by core.
   */
  pacePlan: (body: {
    demo?: boolean;
    strategy?: PacingStrategyOption;
    targetSec?: number;
    profile?: Array<{ distanceM: number; elevationM: number }>;
  }) => parseResponse(client['pace-plan'].$post({ json: body })),
  plan: (body: {
    kind?: PlanKindOption;
    race?: RaceOption;
    weeks?: number;
    start?: string;
    date?: string;
    demo?: boolean;
    note?: string;
    /** PLAN-025: goal finish time, whole seconds. */
    goalTimeSec?: number;
    /** PLAN-026: run days a week and the long-run day (1 = Monday … 7 = Sunday). */
    preferences?: { runDaysPerWeek?: number; longRunDay?: number };
  }) => parseResponse(client.plan.$post({ json: body })),
  /**
   * PLAN-043: the saved plan with its progress summary and plan view
   * (`visuals`); 404 when none is saved. Demo serves the demo season (read-only).
   */
  storedPlan: (demo: boolean) => parseResponse(client.plan.$get({ query: demoQuery(demo) })),
};

/** HTTP status of a failed `parseResponse` call, if the server answered at all. */
export function errorStatus(err: unknown): number | undefined {
  const status = (err as { statusCode?: unknown } | null)?.statusCode;
  return typeof status === 'number' ? status : undefined;
}

/**
 * The human-readable reason for a failed API call. The API always answers errors
 * with `{ error, requestId }` (see apps/api), and `parseResponse` keeps that body
 * on `err.detail.data` — so show the API's own message when there is one, and
 * only fall back to the generic text when the server never answered (network
 * failure, API not running, proxy error page).
 */
export function errorMessage(err: unknown, fallback = 'API unavailable.'): string {
  const data = (err as { detail?: { data?: unknown } } | null)?.detail?.data;
  if (data && typeof data === 'object' && 'error' in data) {
    const message = (data as { error?: unknown }).error;
    if (typeof message === 'string' && message.trim()) return message;
  }
  return fallback;
}
