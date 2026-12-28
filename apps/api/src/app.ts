import { zValidator } from '@hono/zod-validator';
import {
  activityRoutePolyline,
  analyzeWorkout,
  answerCheckIn,
  BUILD_MAX_WEEKS,
  BUILD_MIN_WEEKS,
  buildAcwrSeries,
  buildCoachContext,
  buildPmcSeries,
  buildTimeTrial,
  CALENDAR_MAX_WEEKS,
  CHECK_IN_ANSWERS,
  CHECK_IN_UNREADABLE,
  CHECK_IN_UNSAVED,
  CLEARED_CONFIRM,
  CLEARED_TEXT,
  CLEARED_TITLE,
  CustomDistanceM,
  checkInDateError,
  classifyIllness,
  computeActivityMetrics,
  computeZones,
  confirmCleared,
  createLogger,
  DEMO_PROFILE,
  DISCLAIMER,
  deleteCheckIn,
  demoActivity,
  demoActivityRoute,
  demoCurrentVdot,
  demoGoal,
  demoHistory,
  demoMetricDetail,
  demoMetricHub,
  demoNowIso,
  demoPacePlanView,
  demoPacesView,
  demoPersonalRecords,
  demoPlanGoalAssessment,
  demoPlanProgressView,
  demoPlanToday,
  demoPlanView,
  demoRacePredictionsView,
  demoRaceResults,
  demoReplanView,
  demoShoes,
  demoVdotHistoryView,
  demoWellness,
  depsInHold,
  detectRedFlags,
  FORM_BANDS,
  findRaceEntry,
  GoalTimeSec,
  generatePlan,
  HOLD_ENDS_CLEARED,
  heatConditionsError,
  hrZoneBreakdown,
  isHeldOn,
  type KeptCheckIn,
  keptFlags,
  latestAcwr,
  latestPmc,
  loadCurrentVdot,
  loadKeptCheckIn,
  loadLongRunsReplaced,
  loadLongRunsWait,
  loadMetricDetail,
  loadMetricHub,
  loadPacePlanView,
  loadPacesView,
  loadPlanAsHeld,
  loadPlanGoalAssessment,
  loadPlanProgressView,
  loadPlanToday,
  loadPlanView,
  loadRaceList,
  loadRacePredictionsView,
  loadReplacedPlan,
  loadVdotHistoryView,
  localTodayKey,
  MAX_NOTE_LENGTH,
  METRIC_IDS,
  METRIC_RANGES,
  type MetricId,
  markDemoPlanSession,
  markPlanSession,
  PAUSED_FOR_NOW,
  PLAN_RACE_CHOICES,
  PlanPreferencesRequest,
  pausedReasons,
  planAsHeld,
  planFitWorkouts,
  planToIcs,
  planView,
  profileError,
  REPLAN_REASON_MAX,
  rampRatePerWeek,
  rememberNote,
  replanStoredPlan,
  resolveActivityRoute,
  resolveLocalNowIso,
  resolveNowIso,
  resolvePlanGoal,
  restingHrTrend,
  ScreeningAnswers,
  ShoeError,
  STRIDE_CORE_VERSION,
  StravaApiError,
  StravaRateLimitError,
  SyncLockError,
  screenReadiness,
  setShoeRetireLimit,
  shoesReport,
  suggestNextWorkout,
  syncStrava,
  toDailyLoads,
  toRaceList,
  trainingCalendar,
  undoStoredReplan,
  upsertWellnessDay,
  VDOT_HISTORY_MAX_WEEKS,
  weeklyVolume,
  wellnessWindow,
  withDemoRoutes,
} from '@stride/core';
import {
  type Activity,
  AthleteProfile,
  type DailyLoad,
  IsoDate,
  PlanKind,
  type PlanProgress,
  PlanProgressAction,
  PlanSessionKey,
  RaceGoal,
  RaceVerdict,
  ShoeRetireLimitKm,
  TimeTrial,
  type TrainingPlan,
  WellnessDay,
} from '@stride/schemas';
import { type Context, Hono } from 'hono';
import { cors } from 'hono/cors';
import { HTTPException } from 'hono/http-exception';
import { z } from 'zod';
import {
  apiSecureHeaders,
  bearerToken,
  DEFAULT_RATE_LIMITS,
  hostGuard,
  limitBody,
  PACE_PLAN_BODY_LIMIT_BYTES,
  type RateLimitOptions,
  rateLimit,
  requestId,
  requireJson,
} from './security';
import type { ApiState } from './state';

const log = createLogger('api');

/**
 * A per-request id, set by middleware and echoed on every response (including
 * errors). Declared on Hono's `ContextVariableMap` so `c.get('requestId')` is
 * typed in route handlers AND in the standalone zValidator failure hook.
 */
declare module 'hono' {
  interface ContextVariableMap {
    requestId: string;
  }
}

/** Free-text note: forwarded to the LLM and the red-flag screen, so bounded. */
const Note = z.string().max(MAX_NOTE_LENGTH);

const PlanBody = z
  .object({
    /**
     * Plan kind (MVP-026): `race` (default) periodizes toward the goal race;
     * `build` is a no-race fitness block of 4-16 weeks (race/date ignored).
     */
    kind: PlanKind.optional(),
    race: z.enum(PLAN_RACE_CHOICES).optional(),
    /** PLAN-025: goal finish time, whole seconds (kept in the stored goal). */
    goalTimeSec: GoalTimeSec.optional(),
    /** PLAN-025: race distance in meters; only with race `custom`. */
    customDistanceM: CustomDistanceM.optional(),
    /** PLAN-026: availability, merged over the stored preferences (saved with a race goal). */
    preferences: PlanPreferencesRequest.optional(),
    weeks: z.number().int().positive().max(52).optional(),
    /** Plan start, YYYY-MM-DD (validated before planning). */
    start: IsoDate.optional(),
    /** Goal race date, YYYY-MM-DD (validated before planning). */
    date: IsoDate.optional(),
    note: Note.optional(),
    demo: z.boolean().optional(),
  })
  .refine(
    (b) =>
      b.kind !== 'build' ||
      b.weeks === undefined ||
      (b.weeks >= BUILD_MIN_WEEKS && b.weeks <= BUILD_MAX_WEEKS),
    {
      message: `A build plan lasts ${BUILD_MIN_WEEKS}-${BUILD_MAX_WEEKS} weeks.`,
      path: ['weeks'],
    },
  );

const ScreeningBody = z.object({
  /**
   * Exactly one boolean per PAR-Q question; `true` == "yes" (a potential red
   * flag). A short/long list is a 400 — a missing answer is never a "no".
   */
  answers: ScreeningAnswers,
});

const DemoQuery = z.object({ demo: z.string().optional() });
/** The demo run with its stream-shaped demo route (MAP-030); `demoActivity()` stays route-free for the goldens. */
function demoActivityWithRoute(): Activity {
  return { ...demoActivity(), route: demoActivityRoute() };
}

const ActivitiesQuery = z.object({ demo: z.string().optional(), limit: z.string().optional() });
const AnalyzeQuery = z.object({ note: Note.optional() });
/** RACE-020: heatmap width in Monday-start weeks (1..CALENDAR_MAX_WEEKS, default 53). */
/** PLAN-045: VDOT history window in weeks (1..VDOT_HISTORY_MAX_WEEKS, default 12). */
const VdotQuery = z.object({
  demo: z.string().optional(),
  weeks: z
    .string()
    .regex(/^\d{1,3}$/, 'Expected a whole number of weeks')
    .refine((s) => Number(s) >= 1 && Number(s) <= VDOT_HISTORY_MAX_WEEKS, 'Out of range (1-104)')
    .optional(),
});
/** PLAN-044: pace ladder units (`km` or `mi`; default: the profile's units). */
const PacesQuery = z.object({
  demo: z.string().optional(),
  units: z.enum(['km', 'mi']).optional(),
});
/** NAV-011: the Progress hub; units as /paces (`km` or `mi`; default: the profile's units). */
const MetricsQuery = PacesQuery;
/** NAV-011: one metric's detail page over a range (default 3m). */
const MetricDetailQuery = PacesQuery.extend({ range: z.enum(METRIC_RANGES).optional() });
const CalendarQuery = z.object({
  demo: z.string().optional(),
  weeks: z
    .string()
    .regex(/^\d{1,3}$/, 'Expected a whole number of weeks')
    .refine((s) => Number(s) >= 1 && Number(s) <= CALENDAR_MAX_WEEKS, 'Out of range (1-106)')
    .optional(),
});
/**
 * Today's resting HR as a query value (RACE-023): applied IN MEMORY as today's
 * reading for this request only; a GET never writes. Use POST /wellness to save.
 */
const RhrQuery = z
  .string()
  .regex(/^\d{2,3}$/, 'Expected a whole number of bpm')
  .refine((s) => WellnessDay.shape.restingHr.safeParse(Number(s)).success, 'Out of range (25-150)');
/** A °C reading in a query string (RACE-022): an optionally signed decimal. */
const CelsiusQuery = z.string().regex(/^-?\d{1,3}(?:\.\d{1,2})?$/, 'Expected a number of °C');
/**
 * `temp` + `dewpoint` (°C, RACE-022) heat-adjust target paces for this request
 * only (never stored). Both or neither, and the dew point must not exceed the
 * temperature (core's `heatConditionsError`).
 */
const NextQuery = z
  .object({
    demo: z.string().optional(),
    note: Note.optional(),
    rhr: RhrQuery.optional(),
    temp: CelsiusQuery.optional(),
    dewpoint: CelsiusQuery.optional(),
  })
  .superRefine((q, ctx) => {
    if (q.temp === undefined && q.dewpoint === undefined) return;
    if (q.temp === undefined || q.dewpoint === undefined) {
      ctx.addIssue({ code: 'custom', message: 'temp and dewpoint must be given together' });
      return;
    }
    const error = heatConditionsError(Number(q.temp), Number(q.dewpoint));
    if (error) ctx.addIssue({ code: 'custom', message: error });
  });
const WellnessQuery = z.object({ demo: z.string().optional(), rhr: RhrQuery.optional() });

/**
 * A morning check-in (RACE-023). `date` defaults to today. Live calls UPSERT it
 * into the store (one per day); `demo: true` is read-only: the reading is merged
 * into the bundled demo series in memory and nothing is written.
 */
const WellnessBody = WellnessDay.extend({
  date: IsoDate.optional(),
  demo: z.boolean().optional(),
});

/**
 * A solo time trial (PLAN-003). `date` defaults to today. Live calls UPSERT it
 * into `time-trials.json` (the same effort is stored once); `demo: true` is
 * read-only: it joins the demo data in memory and nothing is written. Range and
 * date checks run in core's `buildTimeTrial`, so the CLI and API agree.
 */
const TimeTrialBody = z.object({
  date: IsoDate.optional(),
  distanceM: z.number(),
  timeSec: z.number(),
  altitudeM: TimeTrial.shape.altitudeM,
  tempC: TimeTrial.shape.tempC,
  dewPointC: TimeTrial.shape.dewPointC,
  note: TimeTrial.shape.note,
  demo: z.boolean().optional(),
});

/**
 * Set a shoe's retirement distance (RACE-021). Live calls write `shoes.json`;
 * `demo: true` is read-only: the change is applied to the demo shoes in memory.
 */
const ShoePatchBody = z.object({
  retireLimitKm: ShoeRetireLimitKm,
  demo: z.boolean().optional(),
});

/**
 * A user's race verdict (RACE-012). Live calls store the override (it always
 * wins over the scorer, also across re-syncs); `demo: true` is read-only: the
 * verdict is applied to the demo race list in memory and nothing is written.
 */
const RaceOverrideBody = z.object({
  override: RaceVerdict,
  demo: z.boolean().optional(),
});

/**
 * A user override of one plan session (PLAN-030). Live calls write
 * `plan-progress.json` (the override always wins over the matcher, also across
 * re-syncs); `demo: true` is read-only: applied to the demo progress in memory.
 */
const PlanProgressPatchBody = z.object({
  action: PlanProgressAction,
  demo: z.boolean().optional(),
});

/**
 * Re-plan the rest of the saved plan (PLAN-031). Live calls write `plan.json`
 * and keep the previous revision as `plan.prev.json` (one level of undo);
 * `demo: true` re-plans the demo plan in memory only.
 */
const PlanReplanBody = z.object({
  demo: z.boolean().optional(),
  reason: z.string().trim().max(REPLAN_REASON_MAX).optional(),
});

/**
 * The illness check-in (#1279): one of the answers of the apps, or a note that is screened
 * for one. Live calls keep the kind and the day in `check-in.json`, never the note;
 * `demo: true` keeps nothing.
 */
const CheckInBody = z
  .object({
    answer: z.enum(CHECK_IN_ANSWERS).optional(),
    note: z.string().max(MAX_NOTE_LENGTH).optional(),
    demo: z.boolean().optional(),
  })
  .refine((b) => (b.answer === undefined) !== (b.note === undefined), {
    message: 'Give an answer or a note',
  });
/** "A clinician has cleared me": the words of the apps' button, exactly. */
const ClearedBody = z.object({
  confirm: z.literal(CLEARED_CONFIRM, { error: `${CLEARED_TITLE} ${CLEARED_TEXT}` }),
  demo: z.boolean().optional(),
});

/** Most course-profile points the API accepts (a GPX resampled every 100 m: 1000 km). */
export const PACE_PLAN_MAX_PROFILE_POINTS = 10_000;

/**
 * A race-day pacing request (RACE-015). Always read-only: nothing is stored,
 * demo or live. A GPX is parsed and resampled in the browser by core
 * (`parseGpxProfile` + `resampleProfile`), so only distance/elevation points
 * travel. Temperature and dew point (°C) go together.
 */
const PacePlanBody = z
  .object({
    demo: z.boolean().optional(),
    strategy: z.enum(['even', 'negative']).optional(),
    /** Overrides the goal time and the prediction, s. */
    targetSec: z.number().positive().max(86_400).optional(),
    profile: z
      .array(z.object({ distanceM: z.number(), elevationM: z.number() }))
      .max(PACE_PLAN_MAX_PROFILE_POINTS)
      .optional(),
    tempC: z.number().optional(),
    dewPointC: z.number().optional(),
  })
  .superRefine((b, ctx) => {
    if (b.profile) {
      const error = profileError(b.profile);
      if (error) ctx.addIssue({ code: 'custom', path: ['profile'], message: error });
    }
    if (b.tempC === undefined && b.dewPointC === undefined) return;
    if (b.tempC === undefined || b.dewPointC === undefined) {
      ctx.addIssue({ code: 'custom', message: 'tempC and dewPointC must be given together' });
      return;
    }
    const error = heatConditionsError(b.tempC, b.dewPointC);
    if (error) ctx.addIssue({ code: 'custom', message: error });
  });

/**
 * zValidator failure hook. By default a validation failure returns a bare `400`
 * that BYPASSES `onError`; this routes it through the same `{ error, requestId }`
 * envelope (with the `x-request-id` header the request-id middleware sets).
 */
type ZodIssueLike = { path: PropertyKey[]; message: string };
const onInvalid = (
  result: { success: boolean; error?: unknown },
  c: Context,
): Response | undefined => {
  if (result.success) return undefined;
  const issues = (result.error as { issues?: ZodIssueLike[] }).issues ?? [];
  const detail = issues.map((i) => `${i.path.join('.') || 'body'}: ${i.message}`).join('; ');
  return c.json(
    { error: `Invalid request — ${detail || 'validation failed'}`, requestId: c.get('requestId') },
    400,
  );
};

/** Tunables for the hardening middleware (tests shrink them). */
export interface ApiOptions {
  rateLimits?: { sync?: RateLimitOptions; llm?: RateLimitOptions };
  bodyLimitBytes?: number;
}

export function buildApp(state: ApiState, options: ApiOptions = {}) {
  const { store, llm, config } = state;
  /** True UTC now: timestamps (`updatedAt`, `setAt`, DTSTAMP). */
  const nowIso = () => resolveNowIso(config);
  /** The athlete's local wall clock: decides which calendar day is today (#864). */
  const localNowIso = () => resolveLocalNowIso(config);
  /** Demo "today": STRIDE_NOW when pinned, else anchored to the bundled demo history. */
  const demoNow = () => demoNowIso(config.now);
  const deps = {
    llm,
    models: config.models,
    nowIso: config.now ? () => resolveNowIso(config) : undefined,
  };

  async function loadProfile(): Promise<AthleteProfile> {
    return (await store.loadProfile()) ?? AthleteProfile.parse({});
  }

  /**
   * Wellness check-ins for a request: the demo series or the store, plus an
   * optional reading for `asOf`'s day merged IN MEMORY (never written here).
   */
  async function loadWellness(
    demo: boolean,
    asOf: string,
    extra?: Omit<WellnessDay, 'date'>,
  ): Promise<WellnessDay[]> {
    const days = demo ? demoWellness(asOf) : await store.loadWellness();
    return extra ? upsertWellnessDay(days, { ...extra, date: asOf.slice(0, 10) }) : days;
  }

  /** The wellness view: the charted window, the RHR trend and today's readiness. */
  async function wellnessView(demo: boolean, asOf: string, wellness: WellnessDay[]) {
    const profile = demo ? DEMO_PROFILE : await loadProfile();
    const activities = demo ? [...demoHistory(), demoActivity()] : await store.loadActivities();
    const dailyLoads = demo ? undefined : await store.loadDailyLoads();
    const context = buildCoachContext({
      activities,
      profile,
      asOfDate: asOf,
      dailyLoads,
      wellness,
    });
    return {
      days: wellnessWindow(wellness, asOf),
      trend: restingHrTrend(wellness, asOf),
      readiness: context.readiness ?? null,
    };
  }

  /** The 409 while a kept answer stops training: nothing leaves the API then. */
  const paused = (c: Context, kept: KeptCheckIn) =>
    c.json(
      { error: (pausedReasons(kept) ?? []).join(' '), requestId: c.get('requestId') as string },
      409,
    );

  // Routes are CHAINED so the resulting type carries the full route schema —
  // that is what makes the exported `AppType` usable by the web's typed `hc`
  // client (Hono RPC). Do not split this into separate `app.get(...)` statements.
  // Rate limiters are created per app so each instance has its own buckets.
  const llmLimit = rateLimit({
    ...DEFAULT_RATE_LIMITS.llm,
    ...options.rateLimits?.llm,
  });

  const app = new Hono()
    // --- Hardening middleware (see ./security.ts). Order matters: the request
    // id and secure headers first so every rejection carries them; Host + CORS before auth so the
    // browser's (credential-less) preflight is answered.
    .use('*', requestId())
    .use('*', apiSecureHeaders())
    .use('*', hostGuard(config))
    // The API serves the owner's own Strava data, so CORS is locked to the web
    // UI origin (STRIDE_WEB_ORIGIN) — never `*` (GOAL §4 owner-only visibility).
    .use('*', cors({ origin: config.webOrigin }))
    .use('*', bearerToken(config.apiToken))
    .use('*', requireJson())
    .use('*', limitBody(options.bodyLimitBytes, { '/pace-plan': PACE_PLAN_BODY_LIMIT_BYTES }))
    .use('/sync', rateLimit({ ...DEFAULT_RATE_LIMITS.sync, ...options.rateLimits?.sync }))
    .use('/analyze/*', llmLimit)
    .use('/next', llmLimit)
    .use('/plan', async (c, next) => (c.req.method === 'POST' ? llmLimit(c, next) : next()))
    // --- end hardening middleware
    .onError((err, c) => {
      const requestId = c.get('requestId');
      log.error('request failed', {
        method: c.req.method,
        path: c.req.path,
        requestId,
        err: String(err),
      });
      // Only fixed, user-safe messages leave the process; details stay in the
      // log line above, correlated by requestId.
      if (err instanceof StravaRateLimitError)
        return c.json({ error: err.message, requestId }, 429);
      if (err instanceof StravaApiError)
        return c.json({ error: 'Upstream Strava request failed', requestId }, 502);
      if (err instanceof SyncLockError) return c.json({ error: err.message, requestId }, 409);
      if (err instanceof ShoeError)
        return c.json({ error: err.message, requestId }, err.code === 'not_found' ? 404 : 400);
      // Framework-raised client errors (e.g. a malformed JSON body → 400) keep
      // their status instead of being reported as a server fault.
      if (err instanceof HTTPException && err.status < 500)
        return c.json({ error: err.message || 'Bad Request', requestId }, err.status);
      return c.json({ error: 'Internal Server Error', requestId }, 500);
    })
    .notFound((c) =>
      c.json(
        { error: `No route for ${c.req.method} ${c.req.path}`, requestId: c.get('requestId') },
        404,
      ),
    )
    .get('/health', (c) => c.json({ status: 'ok', version: STRIDE_CORE_VERSION }))
    .get('/profile', async (c) => c.json(await loadProfile()))
    .post('/profile/screening', zValidator('json', ScreeningBody, onInvalid), async (c) => {
      const { answers } = c.req.valid('json');
      const screening = screenReadiness(answers);
      const profile = await store.updateProfile((current) => ({
        ...current,
        medicalClearance: screening.cleared,
        healthFlags: screening.healthFlags,
        updatedAt: nowIso(),
      }));
      return c.json({ screening, profile });
    })
    .get('/activities', zValidator('query', ActivitiesQuery, onInvalid), async (c) => {
      const { demo: demoQ, limit: limitQ } = c.req.valid('query');
      const limit = Number(limitQ ?? '50');
      const demo = demoQ === 'true';
      // MAP-004: the demo season's outdoor runs carry their synthetic routes.
      const activities = demo
        ? withDemoRoutes([...demoHistory(), demoActivity()])
        : await store.loadActivities();
      const summaries = activities
        .sort((a, b) => b.startDate.localeCompare(a.startDate))
        .slice(0, Number.isFinite(limit) && limit > 0 ? limit : 50)
        // The list stays light: no streams, no route track (GET /activities/:id has it).
        // MAP-031: `routePolyline` is the encoded line for the list's route thumbnail
        // (core resolves it: stream route, else summary line, else null).
        .map(({ streams, route, ...rest }) => ({
          ...rest,
          routePolyline: activityRoutePolyline({ ...rest, route }),
        }));
      return c.json(summaries);
    })
    // MAP-030: one activity with its drawable route, resolved in core: the
    // simplified GPS-stream line (with its distance/time track) when sync stored
    // one, else Strava's summary line, else null (indoor/manual runs). Owner-only
    // local data, read-only; `?demo=true` reads the bundled demo activities.
    .get('/activities/:id', zValidator('query', DemoQuery, onInvalid), async (c) => {
      const id = c.req.param('id');
      const demo = c.req.valid('query').demo === 'true';
      const activities = demo
        ? [...demoHistory(), demoActivityWithRoute()]
        : await store.loadActivities();
      const activity = activities.find((a) => a.id === id);
      if (!activity)
        return c.json({ error: `Activity "${id}" not found`, requestId: c.get('requestId') }, 404);
      const { streams, route, ...rest } = activity;
      return c.json({ ...rest, route: resolveActivityRoute(activity) });
    })
    .get('/pmc', zValidator('query', DemoQuery, onInvalid), async (c) => {
      const demo = c.req.valid('query').demo === 'true';
      // Live PMC reads the durable daily-load series (survives the 7-day raw
      // cache); demo computes it from bundled fixtures.
      const dailies = demo
        ? toDailyLoads([...demoHistory(), demoActivity()], DEMO_PROFILE)
        : await store.loadDailyLoads();
      // Through today, as /next and /metrics (#1016): days off since the last run
      // let fatigue fade and form rise, and count as this week's empty volume.
      const throughDate = demo ? demoNow() : localNowIso();
      const pmc = buildPmcSeries(dailies, { throughDate });
      const acwr = buildAcwrSeries(dailies, { throughDate });
      return c.json({
        pmc,
        acwr,
        latest: latestPmc(pmc) ?? null,
        latestAcwr: latestAcwr(acwr) ?? null,
        rampRatePerWeek: rampRatePerWeek(pmc, 2),
        // RACE-003: chart inputs computed in core, never in the component.
        formBands: FORM_BANDS,
        // No history yet is an empty chart, not 12 rest weeks.
        weeklyVolume: dailies.length > 0 ? weeklyVolume(dailies, { weeks: 12, throughDate }) : [],
      });
    })
    // RACE-020: the training calendar heatmap (daily load, quartile levels) and
    // day/week streaks, both computed in core from the durable daily-load series
    // so they outlive the 7-day raw cache. Read-only; `?demo=true` uses the
    // bundled history and the demo "today".
    .get('/calendar', zValidator('query', CalendarQuery, onInvalid), async (c) => {
      const { demo: demoQ, weeks } = c.req.valid('query');
      const demo = demoQ === 'true';
      const dailies = demo
        ? toDailyLoads([...demoHistory(), demoActivity()], DEMO_PROFILE)
        : await store.loadDailyLoads();
      const asOf = demo ? demoNow() : localNowIso();
      return c.json(
        trainingCalendar(dailies, asOf, { weeks: weeks === undefined ? undefined : Number(weeks) }),
      );
    })
    .get('/analyze/:id', zValidator('query', AnalyzeQuery, onInvalid), async (c) => {
      const id = c.req.param('id');
      const note = c.req.valid('query').note;
      // #1279: what an earlier report holds. A GET keeps nothing of its own note.
      const kept = id === 'demo' ? null : await loadKeptCheckIn(store, localNowIso());
      let activity: Activity | undefined;
      let profile = DEMO_PROFILE;
      let activities: Activity[];
      let goal = undefined as ReturnType<typeof RaceGoal.parse> | undefined;
      let dailyLoads: DailyLoad[] | undefined;

      if (id === 'demo') {
        activity = demoActivity();
        activities = [...demoHistory(), activity];
        goal = demoGoal(demoNow());
      } else {
        profile = await loadProfile();
        activities = await store.loadActivities();
        activity =
          id === 'last'
            ? [...activities].sort((a, b) => b.startDate.localeCompare(a.startDate))[0]
            : activities.find((a) => a.id === id);
        goal = (await store.loadGoal()) ?? undefined;
        dailyLoads = await store.loadDailyLoads();
      }
      if (!activity)
        return c.json({ error: `Activity "${id}" not found`, requestId: c.get('requestId') }, 404);

      const context = buildCoachContext({
        activities,
        profile,
        goal,
        // The athlete's LOCAL day of the run (day keys use startDateLocal).
        asOfDate: activity.startDateLocal ?? activity.startDate,
        dailyLoads,
      });
      const metrics = computeActivityMetrics(activity, profile);
      const analysis = await analyzeWorkout({
        activity,
        profile,
        context,
        note,
        deps: depsInHold(deps, kept),
      });
      // RACE-003: time in HR zones + the 80/20 split for the zone chart.
      const hrZones = hrZoneBreakdown(metrics, computeZones(profile).hr);
      // RACE-006 / MAP-030: the route (points + bounds from core) for the route
      // map: the GPS-stream line, else the summary line, else null (no map).
      // The demo activity borrows a fixed demo route so its loads don't move.
      const route = resolveActivityRoute(id === 'demo' ? demoActivityWithRoute() : activity);
      return c.json({
        metrics,
        hrZones,
        route,
        activity: { id: activity.id, name: activity.name, source: activity.source },
        analysis,
        disclaimer: analysis.disclaimer,
        flags: kept ? [...analysis.flags, ...keptFlags(kept, note)] : analysis.flags,
      });
    })
    .get('/next', zValidator('query', NextQuery, onInvalid), async (c) => {
      const { demo: demoQ, note, rhr, temp, dewpoint } = c.req.valid('query');
      const demo = demoQ === 'true';
      const asOfDate = demo ? demoNow() : localNowIso();
      // #1279: what an earlier report holds. A GET keeps nothing of its own note; demo reads nothing.
      const kept = demo ? null : await loadKeptCheckIn(store, localNowIso());
      const profile = demo ? DEMO_PROFILE : await loadProfile();
      const activities = demo ? [...demoHistory(), demoActivity()] : await store.loadActivities();
      const goal = demo ? demoGoal(demoNow()) : ((await store.loadGoal()) ?? undefined);
      const dailyLoads = demo ? undefined : await store.loadDailyLoads();
      const wellness = await loadWellness(
        demo,
        asOfDate,
        rhr ? { restingHr: Number(rhr) } : undefined,
      );
      const context = buildCoachContext({
        activities,
        profile,
        goal,
        asOfDate,
        ...(demo ? {} : { today: localTodayKey(config) }),
        dailyLoads,
        wellness,
        ...(temp !== undefined && dewpoint !== undefined
          ? { conditions: { tempC: Number(temp), dewPointC: Number(dewpoint) } }
          : {}),
      });
      const suggested = await suggestNextWorkout({
        context,
        profile,
        note,
        hold: kept?.hold,
        deps,
      });
      const workout = kept
        ? { ...suggested, flags: [...suggested.flags, ...keptFlags(kept, note)] }
        : suggested;
      // PLAN-033: today's planned session after breaks, illness and readiness. Read-only.
      const planOpts = { note, readiness: context.readiness ?? null, wellness };
      const planToday = demo
        ? demoPlanToday(asOfDate, planOpts)
        : await loadPlanToday(store, asOfDate, { ...planOpts, ...(kept ? { kept } : {}) }, config);
      return c.json({
        planToday,
        context: {
          fitness: context.fitness,
          acwr: context.acwr,
          weeklyDistribution: context.weeklyDistribution,
          weeklyVolumeKm: context.weeklyVolumeKm,
          goal: context.goal,
          daysToRace: context.daysToRace,
          planPhase: context.planPhase,
          readiness: context.readiness ?? null,
          heat: context.heat ?? null,
        },
        workout,
        disclaimer: workout.disclaimer,
        flags: workout.flags,
      });
    })
    .post('/plan', zValidator('json', PlanBody, onInvalid), async (c) => {
      const body = c.req.valid('json');
      const demo = body.demo ?? false;
      const profile = demo ? DEMO_PROFILE : await loadProfile();
      const activities = demo ? demoHistory() : await store.loadActivities();
      const storedGoal = demo ? null : await store.loadGoal();
      const kind = body.kind ?? 'race';
      const build = kind === 'build';
      // A build plan has no race: the stored goal's date is not used (and the
      // stored goal is left untouched below). PLAN-025: a stored goal time /
      // custom distance is kept when the body leaves them out.
      const resolved = resolvePlanGoal(storedGoal, {
        build,
        race: body.race,
        date: body.date,
        today: (demo ? demoNow() : localNowIso()).slice(0, 10),
        goalTimeSec: body.goalTimeSec,
        customDistanceM: body.customDistanceM,
        ...(body.preferences ? { preferences: body.preferences } : {}),
      });
      if ('error' in resolved) {
        return c.json(
          { error: `Invalid request — ${resolved.error}`, requestId: c.get('requestId') },
          400,
        );
      }
      const { goal } = resolved;
      // #1279: a POST that saves a plan is a report too, so an illness in its note is kept.
      const kept = demo ? null : await rememberNote(store, body.note, localNowIso());
      const weeks = body.weeks ?? 8;
      const asOfDate = demo ? demoNow() : localNowIso();
      const startDate = body.start ?? asOfDate.slice(0, 10);
      const dailyLoads = demo ? undefined : await store.loadDailyLoads();
      const context = buildCoachContext({ activities, profile, goal, asOfDate, dailyLoads });
      // PLAN-025: the goal time rated against current fitness (additive).
      // PLAN-027: rated first so the coach can narrate it among the Daniels facts.
      const ratedGoal = build ? null : goal;
      const goalAssessment = demo
        ? demoPlanGoalAssessment(ratedGoal, asOfDate)
        : await loadPlanGoalAssessment(store, ratedGoal, profile, asOfDate);
      const result = await generatePlan({
        profile,
        goal,
        weeks,
        kind,
        startDate,
        context,
        activities,
        // PLAN-026: the Daniels builder plans at the resolved current VDOT.
        currentVdot: demo ? demoCurrentVdot(asOfDate) : await loadCurrentVdot(store, asOfDate),
        longRunsWait: demo ? undefined : () => loadLongRunsWait(store, asOfDate),
        longRunsReplaced: demo ? undefined : () => loadLongRunsReplaced(store, asOfDate),
        goalAssessment,
        note: body.note,
        ...(kept ? { kept, replaces: () => loadReplacedPlan(store) } : {}),
        deps,
      });
      // A plan that still breaks a guardrail after repair is never persisted
      // (nor returned as if usable): 422 with the violations.
      if (!result.validation.valid) {
        return c.json(
          {
            error: 'Plan failed guardrail validation after repair; it was not saved.',
            requestId: c.get('requestId'),
            validation: result.validation,
          },
          422,
        );
      }
      // A STOP: the week of rest is returned, but never replaces the stored
      // plan and goal (#1060).
      const halted = result.halted === true;
      const saved = !demo && !halted;
      if (saved) {
        await store.saveNewPlan(result.plan);
        if (!build) await store.saveGoal(goal);
      }
      // PLAN-043: the new plan's view (additive). Demo plans have no progress.
      // #1279: the response has the new plan as the kept illness leaves it.
      const plan = halted ? result.plan : planAsHeld(result.plan, kept, asOfDate);
      const visuals = !saved
        ? planView(result.plan, undefined, asOfDate, profile.units)
        : (await loadPlanView(store, asOfDate, result.plan))?.visuals;
      return c.json({
        plan,
        validation: result.validation,
        disclaimer: result.disclaimer,
        flags: kept ? [...result.flags, ...keptFlags(kept, body.note)] : result.flags,
        ...(result.seed ? { seed: result.seed } : {}),
        // #1219: whether the plan has the longer long runs asked for, and why not.
        ...(result.extraLongRuns ? { extraLongRuns: result.extraLongRuns } : {}),
        goalAssessment,
        visuals,
        saved,
        ...(halted ? { halted } : {}),
      });
    })
    .get('/wellness', zValidator('query', WellnessQuery, onInvalid), async (c) => {
      const { demo: demoQ, rhr } = c.req.valid('query');
      const demo = demoQ === 'true';
      const asOf = demo ? demoNow() : localNowIso();
      const wellness = await loadWellness(demo, asOf, rhr ? { restingHr: Number(rhr) } : undefined);
      return c.json(await wellnessView(demo, asOf, wellness));
    })
    .post('/wellness', zValidator('json', WellnessBody, onInvalid), async (c) => {
      const { demo: demoFlag, date, ...reading } = c.req.valid('json');
      const demo = demoFlag ?? false;
      const asOf = demo ? demoNow() : localNowIso();
      const day = WellnessDay.parse({ ...reading, date: date ?? asOf.slice(0, 10) });
      const dateError = checkInDateError(day.date, asOf);
      if (dateError) return c.json({ error: dateError, requestId: c.get('requestId') }, 400);
      // Demo is read-only (like POST /plan {demo:true}): merge in memory only.
      const wellness = demo
        ? upsertWellnessDay(demoWellness(asOf), day)
        : await store.upsertWellness(day);
      return c.json({ day, saved: !demo, ...(await wellnessView(demo, asOf, wellness)) });
    })
    // #1279: the kept illness check-in. The responses say what is left of training, until
    // when, and never what was reported.
    .get('/check-in', zValidator('query', DemoQuery, onInvalid), async (c) => {
      const demo = c.req.valid('query').demo === 'true';
      const kept = demo ? null : await loadKeptCheckIn(store, localNowIso());
      return c.json({
        training: kept?.hold?.phase ?? null,
        until: kept?.hold?.until ?? null,
        unreadable: kept?.unreadable ?? false,
      });
    })
    // The one place a page reports: once, when the runner submits. `saved`: an illness was kept.
    .post('/check-in', zValidator('json', CheckInBody, onInvalid), async (c) => {
      const { answer, note, demo } = c.req.valid('json');
      if (demo) return c.json({ saved: false, training: null, warning: null });
      const now = localNowIso();
      const kept = await (answer !== undefined
        ? answerCheckIn(store, answer, now)
        : rememberNote(store, note, now));
      const told = answer !== undefined || classifyIllness(note) !== 'none';
      return c.json({
        saved: told && !kept.unsaved,
        training: kept.hold?.phase ?? null,
        warning: kept.unsaved ? CHECK_IN_UNSAVED : null,
      });
    })
    // Deletes the kept answer. 409 for a stop, which only clearance ends, and for an
    // answer that cannot be read, which only a new one replaces.
    .delete('/check-in', zValidator('query', DemoQuery, onInvalid), async (c) => {
      if (c.req.valid('query').demo === 'true') return c.json({ deleted: false });
      const result = await deleteCheckIn(store, localNowIso());
      const requestId = c.get('requestId');
      if (result === 'needs_clearance') {
        return c.json({ error: `${PAUSED_FOR_NOW} ${HOLD_ENDS_CLEARED}`, requestId }, 409);
      }
      if (result === 'unreadable') return c.json({ error: CHECK_IN_UNREADABLE, requestId }, 409);
      return c.json({ deleted: result === 'removed' });
    })
    // Ends a stop, only with the words of the apps' button.
    .post('/check-in/cleared', zValidator('json', ClearedBody, onInvalid), async (c) => {
      if (c.req.valid('json').demo) return c.json({ cleared: false });
      const result = await confirmCleared(store, localNowIso());
      if (result === 'unreadable') {
        return c.json({ error: CHECK_IN_UNREADABLE, requestId: c.get('requestId') }, 409);
      }
      return c.json({ cleared: result === 'removed' });
    })
    // PLAN-003: time trials and the resolved current VDOT (with provenance).
    .get('/time-trials', zValidator('query', DemoQuery, onInvalid), async (c) => {
      const demo = c.req.valid('query').demo === 'true';
      if (demo) return c.json({ timeTrials: [], vdot: demoCurrentVdot(demoNow()) });
      return c.json({
        timeTrials: await store.loadTimeTrials(),
        vdot: await loadCurrentVdot(store, localNowIso()),
      });
    })
    .post('/time-trials', zValidator('json', TimeTrialBody, onInvalid), async (c) => {
      const { demo: demoFlag, ...entry } = c.req.valid('json');
      const demo = demoFlag ?? false;
      const asOf = demo ? demoNow() : localNowIso();
      const built = buildTimeTrial(entry, asOf.slice(0, 10));
      if ('error' in built) {
        return c.json({ error: built.error, requestId: c.get('requestId') }, 400);
      }
      // The result is recorded whatever the note says; its red flags are shown.
      const flags = detectRedFlags({ text: built.trial.note }).map((f) => f.message);
      // Demo is read-only (like POST /wellness {demo:true}): resolved in memory only.
      if (demo) {
        return c.json({
          timeTrial: built.trial,
          flags,
          saved: false,
          timeTrials: [built.trial],
          vdot: demoCurrentVdot(asOf, [built.trial]),
        });
      }
      const timeTrials = await store.upsertTimeTrial(built.trial);
      return c.json({
        timeTrial: built.trial,
        flags,
        saved: true,
        timeTrials,
        vdot: await loadCurrentVdot(store, asOf),
      });
    })
    // RACE-013: personal records per standard distance with PR history. Live
    // folds the durable segment efforts + race results (overrides applied);
    // `?demo=true` uses the bundled fixtures. Read-only.
    .get('/prs', zValidator('query', DemoQuery, onInvalid), async (c) => {
      const demo = c.req.valid('query').demo === 'true';
      return c.json(
        demo ? demoPersonalRecords(demoNow()) : await store.loadPersonalRecords(localNowIso()),
      );
    })
    // RACE-021: shoe mileage with retire-soon warnings. Demo is read-only.
    .get('/shoes', zValidator('query', DemoQuery, onInvalid), async (c) => {
      const demo = c.req.valid('query').demo === 'true';
      const shoes = demo ? demoShoes(demoNow()) : await store.loadShoes();
      return c.json(shoesReport(shoes));
    })
    .patch('/shoes/:id', zValidator('json', ShoePatchBody, onInvalid), async (c) => {
      const id = c.req.param('id');
      const { retireLimitKm, demo: demoFlag } = c.req.valid('json');
      const demo = demoFlag ?? false;
      const shoes = demo
        ? setShoeRetireLimit(demoShoes(demoNow()), id, retireLimitKm)
        : await store.updateShoes((current) => setShoeRetireLimit(current, id, retireLimitKm));
      const report = shoesReport(shoes);
      const shoe = report.shoes.find((s) => s.id === id);
      return c.json({ saved: !demo, shoe, ...report });
    })
    // --- RACE-012: races (detected by RACE-011, user overrides applied) ---
    .get('/races', zValidator('query', DemoQuery, onInvalid), async (c) => {
      const demo = c.req.valid('query').demo === 'true';
      const list = await loadRaceList(
        demo ? { demo: true, nowIso: demoNow() } : { demo: false, store },
      );
      return c.json({ ...list, demo });
    })
    .patch('/races/:id', zValidator('json', RaceOverrideBody, onInvalid), async (c) => {
      const id = c.req.param('id');
      const { override, demo: demoFlag } = c.req.valid('json');
      const demo = demoFlag ?? false;
      const notFound = () =>
        c.json({ error: `Race "${id}" not found`, requestId: c.get('requestId') }, 404);
      if (demo) {
        // Read-only, like POST /wellness {demo:true}: applied in memory only.
        const list = toRaceList(
          demoRaceResults(demoNow(), [{ activityId: id, verdict: override }]),
        );
        const race = findRaceEntry(list, id);
        return race ? c.json({ race, saved: false }) : notFound();
      }
      // Only overrides for a stored race result are accepted: there is nothing
      // to show (or confirm) for an activity the scorer never recorded.
      const stored = await store.loadRaceResults();
      if (!stored.some((r) => r.activityId === id)) return notFound();
      await store.setRaceOverride(id, override, nowIso());
      const race = findRaceEntry(await loadRaceList({ demo: false, store }), id);
      return race ? c.json({ race, saved: true }) : notFound();
    })
    // RACE-014: race-time estimates (Daniels VDOT + Riegel cross-check) and the
    // stored goal time's feasibility. Read-only; `?demo=true` uses the bundled
    // history (its detected races) and the demo goal with a demo goal time.
    .get('/predictions', zValidator('query', DemoQuery, onInvalid), async (c) => {
      const demo = c.req.valid('query').demo === 'true';
      return c.json(
        demo
          ? demoRacePredictionsView(demoNow())
          : await loadRacePredictionsView(store, localNowIso()),
      );
    })
    // PLAN-045: VDOT step history (evidence per step), the prediction band to
    // race day and the shared VDOT/goal-time axis. Read-only in demo and live.
    .get('/vdot', zValidator('query', VdotQuery, onInvalid), async (c) => {
      const { demo: demoQ, weeks: w } = c.req.valid('query');
      const weeks = w === undefined ? undefined : Number(w);
      return c.json(
        demoQ === 'true'
          ? demoVdotHistoryView(demoNow(), weeks)
          : await loadVdotHistoryView(store, localNowIso(), weeks),
      );
    })
    // PLAN-044: the pace ladder (five Daniels lanes on one axis, per-400 m
    // splits) with the resolved VDOT's provenance. Read-only in demo and live.
    .get('/paces', zValidator('query', PacesQuery, onInvalid), async (c) => {
      const { demo: demoQ, units: u } = c.req.valid('query');
      const units = u === undefined ? undefined : u === 'mi' ? 'imperial' : 'metric';
      return c.json(
        demoQ === 'true'
          ? demoPacesView(demoNow(), units)
          : await loadPacesView(store, localNowIso(), units),
      );
    })
    // NAV-011: the Progress hub (every metric tile, grouped) and one metric's
    // detail page, as text the web only lays out. Read-only in demo and live.
    .get('/metrics', zValidator('query', MetricsQuery, onInvalid), async (c) => {
      const { demo: demoQ, units: u } = c.req.valid('query');
      const units = u === undefined ? undefined : u === 'mi' ? 'imperial' : 'metric';
      return c.json(
        demoQ === 'true'
          ? demoMetricHub(demoNow(), units)
          : await loadMetricHub(store, localNowIso(), units),
      );
    })
    .get('/metrics/:id', zValidator('query', MetricDetailQuery, onInvalid), async (c) => {
      const id = c.req.param('id');
      if (!(METRIC_IDS as readonly string[]).includes(id)) {
        return c.json({ error: `Metric "${id}" not found`, requestId: c.get('requestId') }, 404);
      }
      const { demo: demoQ, units: u, range: r } = c.req.valid('query');
      const units = u === undefined ? undefined : u === 'mi' ? 'imperial' : 'metric';
      const range = r ?? '3m';
      return c.json(
        demoQ === 'true'
          ? demoMetricDetail(id as MetricId, range, demoNow(), units)
          : await loadMetricDetail(store, id as MetricId, range, localNowIso(), units),
      );
    })
    // RACE-015: race-day target splits and the taper TSB check. A POST only to
    // carry the optional course profile: READ-ONLY in demo AND live (nothing is
    // ever stored). `demo: true` uses the bundled history, plan and demo course.
    .post('/pace-plan', zValidator('json', PacePlanBody, onInvalid), async (c) => {
      const { demo, ...request } = c.req.valid('json');
      return c.json(
        demo
          ? await demoPacePlanView(demoNow(), request)
          : await loadPacePlanView(store, localNowIso(), request),
      );
    })
    // The saved plan. PLAN-030: an additive progress summary; PLAN-043: an
    // additive `visuals` plan view (season strip, week lanes, caps rows). Both
    // are computed in memory (never written). `?demo=true` serves the
    // deterministic demo season (read-only).
    .get('/plan', zValidator('query', DemoQuery, onInvalid), async (c) => {
      if (c.req.valid('query').demo === 'true') {
        const { plan, progress, visuals } = await demoPlanView(demoNow());
        return c.json({ ...plan, progress, visuals, disclaimer: DISCLAIMER, demo: true });
      }
      const view = await loadPlanView(store, localNowIso());
      if (!view) return c.json({ error: 'No saved plan', requestId: c.get('requestId') }, 404);
      const { plan, progress, visuals } = view;
      return c.json({ ...plan, progress, visuals, disclaimer: DISCLAIMER });
    })
    // PLAN-030: the plan's sessions matched to activities (completed / partial /
    // missed / skipped / pending). Live recomputes in memory from the saved plan,
    // the stored progress and the activities (read-only); `?demo=true` tracks the
    // deterministic demo plan against the bundled history.
    .get('/plan/progress', zValidator('query', DemoQuery, onInvalid), async (c) => {
      const demo = c.req.valid('query').demo === 'true';
      if (demo) return c.json({ ...demoPlanProgressView(demoNow()), demo });
      const view = await loadPlanProgressView(store, localNowIso());
      return view
        ? c.json({ ...view, demo })
        : c.json({ error: 'No saved plan', requestId: c.get('requestId') }, 404);
    })
    // PLAN-068: one planned session as a Garmin FIT workout file, for a watch
    // (copy to GARMIN/NewFiles). `:file` is `YYYY-MM-DD.fit`; the day's first
    // session with steps (or its race) is encoded, so a rest day, a day without
    // steps or a date outside the plan is a 404. Read-only: `?demo=true` serves
    // the demo season (as GET /plan?demo=true), else the saved plan.
    .get('/plan/workouts/:file', zValidator('query', DemoQuery, onInvalid), async (c) => {
      const requestId = c.get('requestId');
      const match = /^(\d{4}-\d{2}-\d{2})\.fit$/.exec(c.req.param('file'));
      if (!match || !IsoDate.safeParse(match[1]).success) {
        return c.json({ error: 'Expected /plan/workouts/YYYY-MM-DD.fit', requestId }, 400);
      }
      const date = match[1];
      const live =
        c.req.valid('query').demo === 'true' ? null : await loadPlanAsHeld(store, localNowIso());
      if (live?.kept.stopped) return paused(c, live.kept);
      const plan =
        c.req.valid('query').demo === 'true'
          ? (await demoPlanView(demoNow())).plan
          : (live?.plan ?? null);
      if (!plan) return c.json({ error: 'No saved plan', requestId }, 404);
      const [workout] = planFitWorkouts(plan, { date });
      // A race on a day a check-in holds has no targets, so it is no workout (#1279).
      const heldRace =
        live && workout?.session.type === 'race' && isHeldOn(live.kept, date, localNowIso());
      if (!workout || heldRace) {
        return c.json({ error: `No session with steps on ${date}`, requestId }, 404);
      }
      // encodeFitWorkout allocates the file exactly, so its buffer is the file.
      return c.body(workout.bytes.buffer as ArrayBuffer, 200, {
        'content-type': 'application/vnd.ant.fit',
        'content-disposition': `attachment; filename="${workout.fileName}"`,
      });
    })
    .patch(
      '/plan/progress/:key',
      zValidator('json', PlanProgressPatchBody, onInvalid),
      async (c) => {
        const key = c.req.param('key');
        const { action, demo: demoFlag } = c.req.valid('json');
        const demo = demoFlag ?? false;
        const requestId = c.get('requestId');
        if (!PlanSessionKey.safeParse(key).success) {
          return c.json(
            { error: `Invalid request — key: expected <YYYY-MM-DD>.<index>`, requestId },
            400,
          );
        }
        const result = demo
          ? markDemoPlanSession(key, action, demoNow())
          : await markPlanSession(store, key, action, localNowIso());
        if ('error' in result) {
          if (result.error === 'too_early') {
            return c.json(
              { error: 'A race can be marked done from its own day on', requestId },
              409,
            );
          }
          return c.json(
            {
              error: result.error === 'no_plan' ? 'No saved plan' : `Session "${key}" not found`,
              requestId,
            },
            404,
          );
        }
        const session = result.view.sessions.find((s) => s.key === key);
        return c.json({ saved: !demo, session, ...result.view });
      },
    )
    // PLAN-031: rebuild the rest of the saved plan from the current VDOT and
    // the recent runs, keeping every past day and every run already done. 404
    // without a saved plan, 409 when the plan is over or misaligned or the
    // reason describes a STOP symptom (the error is the stop message), 422 when
    // the re-planned weeks fail the guardrails (nothing is written then).
    .post('/plan/replan', zValidator('json', PlanReplanBody, onInvalid), async (c) => {
      const { demo: demoFlag, reason } = c.req.valid('json');
      const demo = demoFlag ?? false;
      const requestId = c.get('requestId');
      const result = demo
        ? demoReplanView(demoNow(), reason || undefined)
        : await replanStoredPlan(store, localNowIso(), reason || undefined, config);
      if ('error' in result) {
        if (result.error === 'no_plan') return c.json({ error: 'No saved plan', requestId }, 404);
        if (result.error === 'guardrail-failed' || result.error === 'build-failed') {
          return c.json(
            {
              error: 'Re-plan failed guardrail validation; nothing was saved.',
              requestId,
              violations: result.violations,
            },
            422,
          );
        }
        return c.json({ error: result.message, requestId }, 409);
      }
      return c.json({ saved: !demo, demo, ...result });
    })
    // PLAN-031: restore the plan the last re-plan replaced (one level).
    .post('/plan/replan/undo', async (c) => {
      const restored = await undoStoredReplan(store, localNowIso(), config);
      if (!restored) {
        return c.json(
          { error: 'Nothing to undo: no re-plan of the saved plan', requestId: c.get('requestId') },
          404,
        );
      }
      return c.json({ restored: true, ...restored });
    })
    // RACE-025: the plan as an RFC 5545 calendar. Live serves the saved plan;
    // `?demo=true` renders the default demo plan (10k, 8 weeks) and is
    // read-only. The demo plan is the deterministic Daniels plan (no LLM), and
    // DTSTAMP comes from the reference clock, so a pinned STRIDE_NOW makes the
    // bytes reproducible.
    .get('/plan.ics', zValidator('query', DemoQuery, onInvalid), async (c) => {
      const demo = c.req.valid('query').demo === 'true';
      let plan: TrainingPlan | null;
      let progress: PlanProgress | null = null;
      let now: string;
      if (demo) {
        now = demoNow();
        const goal = RaceGoal.parse({ distance: '10k', name: '10k' });
        const context = buildCoachContext({
          activities: demoHistory(),
          profile: DEMO_PROFILE,
          goal,
          asOfDate: now,
        });
        ({ plan } = await generatePlan({
          profile: DEMO_PROFILE,
          goal,
          weeks: 8,
          startDate: now.slice(0, 10),
          context,
          activities: demoHistory(),
          currentVdot: demoCurrentVdot(now),
          deps: { nowIso: () => now },
        }));
      } else {
        const live = await loadPlanAsHeld(store, localNowIso());
        if (live?.kept.stopped) return paused(c, live.kept);
        plan = live?.plan ?? null;
        progress = live?.progress ?? null;
        now = nowIso();
      }
      if (!plan) return c.json({ error: 'No saved plan', requestId: c.get('requestId') }, 404);
      return c.body(planToIcs(plan, { now, progress }), 200, {
        'content-type': 'text/calendar; charset=utf-8',
        'content-disposition': 'attachment; filename="stride-plan.ics"',
      });
    })
    .post('/sync', async (c) => {
      // No local try/catch: let errors propagate to `onError`, which maps them
      // to the right status (rate-limit 429, api 502, lock 409, else 500) and
      // the standard `{ error, requestId }` envelope.
      const result = await syncStrava({ store, config });
      return c.json(result);
    });

  return app;
}

export type AppType = ReturnType<typeof buildApp>;
