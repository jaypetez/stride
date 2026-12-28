import {
  analyzeWorkout,
  buildCoachContext,
  type CoachDataProvider,
  computeActivityMetrics,
  computeZones,
  DEMO_PROFILE,
  demoActivity,
  demoCurrentVdot,
  demoDanielsPlan,
  demoGoal,
  demoHistory,
  demoNowIso,
  demoPersonalRecords,
  demoPlanGoalAssessment,
  demoVdotInputs,
  demoWellness,
  depsInHold,
  EXTRA_LONG_RUN_MAY_BE_SHORTER,
  formatEffortTime,
  formatRaceTime,
  generatePlan,
  type KeptCheckIn,
  loadCurrentVdot,
  loadKeptCheckIn,
  loadLongRunsReplaced,
  loadLongRunsWait,
  loadPlanAsHeld,
  loadPlanGoalAssessment,
  loadRaceList,
  loadReplacedPlan,
  loadVdotInputs,
  localTodayKey,
  type PlanPreferencesRequest,
  planAsHeld,
  resolveLocalNowIso,
  resolveNowIso,
  resolvePlanGoal,
  runCoachTool,
  seedSummary,
  suggestNextWorkout,
  withLlmBudget,
} from '@stride/core';
import type {
  Activity,
  AthleteProfile,
  DailyLoad,
  PlanKind,
  RaceDistance,
  RaceGoal as RaceGoalType,
  WellnessDay,
} from '@stride/schemas';
import type { McpState } from './state';

export interface ToolResult {
  text: string;
  data: unknown;
  /** Reported to the MCP client as a tool error (`isError: true`). */
  isError?: boolean;
}

interface Ctx {
  profile: AthleteProfile;
  activities: Activity[];
  goal?: RaceGoalType;
  /** Durable daily-load series for live data; undefined in demo mode. */
  dailyLoads?: DailyLoad[];
  /** Morning check-ins (RACE-023): the demo series, or the store's. */
  wellness: WellnessDay[];
}

/**
 * The reference clock for a request: in demo mode the demo "today" (anchored to
 * the bundled history unless STRIDE_NOW pins it), else STRIDE_NOW / this
 * machine's local wall clock, so "today" is the athlete's local day (#864).
 */
function refNowIso(state: McpState, demo: boolean): string {
  return demo ? demoNowIso(state.config.now) : resolveLocalNowIso(state.config);
}

/**
 * The illness the runner told the CLI or the API in a note (#1279), as it holds today; null
 * in demo mode. This server keeps to it and writes nothing. Nor does it say that there is
 * one, or what was reported: its output goes to an assistant, so it shows only what is left
 * of training.
 */
async function loadKept(state: McpState, demo: boolean): Promise<KeptCheckIn | null> {
  return demo ? null : loadKeptCheckIn(state.store, refNowIso(state, false));
}

/** How a hold ends, for the assistant to pass on: said with every hold, so it tells nothing of it. */
const HOLD_ENDS = 'Run `stride check-in` on your computer to see how this ends.';
const withHoldEnds = (flags: string[], kept: KeptCheckIn | null): string[] =>
  kept?.hold ? [...flags, HOLD_ENDS] : flags;

async function loadCtx(state: McpState, demo: boolean): Promise<Ctx> {
  if (demo) {
    return {
      profile: DEMO_PROFILE,
      activities: [...demoHistory(), demoActivity()],
      goal: demoGoal(refNowIso(state, true)),
      wellness: demoWellness(refNowIso(state, true)),
    };
  }
  const { AthleteProfile } = await import('@stride/schemas');
  const profile = (await state.store.loadProfile()) ?? AthleteProfile.parse({});
  const activities = await state.store.loadActivities();
  const goal = (await state.store.loadGoal()) ?? undefined;
  const dailyLoads = await state.store.loadDailyLoads();
  const wellness = await state.store.loadWellness();
  return { profile, activities, goal, dailyLoads, wellness };
}

/**
 * How long one tool call may spend on Claude. MCP clients built on the standard
 * SDK drop a request after 60 seconds, so Stride must answer before that, with
 * its own text for whatever Claude did not finish.
 */
export const MCP_LLM_BUDGET_MS = 50_000;

/** Made once per tool call: the budget starts here. */
const deps = (state: McpState) => ({
  llm: state.llm && withLlmBudget(state.llm, MCP_LLM_BUDGET_MS),
  models: state.config.models,
  nowIso: state.config.now ? () => resolveNowIso(state.config) : undefined,
});

/**
 * Build the read-only data provider the SHARED core toolset reads from. MCP and
 * the coach's tool runner both go through this same toolset, so the facts MCP
 * serves are byte-identical to the coach's (GOAL §8).
 */
export async function buildProvider(
  state: McpState,
  demo: boolean,
  recentLimit?: number,
): Promise<CoachDataProvider> {
  const { profile, activities, goal, dailyLoads, wellness } = await loadCtx(state, demo);
  const context = buildCoachContext({
    activities,
    profile,
    goal,
    asOfDate: refNowIso(state, demo),
    ...(demo ? {} : { today: localTodayKey(state.config) }),
    dailyLoads,
    wellness,
    recentLimit,
  });
  const zones = computeZones(profile);
  // RACE-012: demo scores the bundled history (read-only); live reads the
  // store's durable race results with the user's overrides applied.
  const races = await loadRaceList(
    demo ? { demo: true, nowIso: refNowIso(state, true) } : { demo: false, store: state.store },
  );
  const asOf = refNowIso(state, demo);
  return {
    getContext: () => context,
    getZones: () => zones,
    getRaces: () => races,
    // PLAN-027: read lazily, only by `get_training_paces` / `get_plan_week`.
    // Demo uses the bundled history and the deterministic demo Daniels plan;
    // live reads the store (never writes).
    getVdotInputs: () => (demo ? demoVdotInputs(asOf) : loadVdotInputs(state.store, asOf)),
    getPlan: async () =>
      demo ? demoDanielsPlan(asOf) : ((await loadPlanAsHeld(state.store, asOf))?.plan ?? null),
    getPlanProgress: async () =>
      demo ? null : ((await loadPlanAsHeld(state.store, asOf))?.progress ?? null),
  };
}

/** Run one of the shared read-only §8 fact tools by name. */
export async function factTool(
  state: McpState,
  name: string,
  args: { demo?: boolean } & Record<string, unknown>,
): Promise<ToolResult> {
  const { demo, ...input } = args;
  // The context is cut to 10 activities unless a tool asks for more (#1052).
  const provider = await buildProvider(
    state,
    demo ?? false,
    typeof input.limit === 'number' ? input.limit : undefined,
  );
  const res = await runCoachTool(provider, name, input);
  return { text: res.summary, data: res.data };
}

/**
 * The summary line with the safety flags first, as the CLI prints them, so a
 * STOP or a warning can't be missed (#1051).
 */
function flagsFirst(flags: string[], text: string): string {
  return [...flags, text].join(' ');
}

export async function toolAnalyze(
  state: McpState,
  demo: boolean,
  id?: string,
  note?: string,
): Promise<ToolResult> {
  const { profile, activities, goal, dailyLoads } = await loadCtx(state, demo);
  const activity =
    demo || !id || id === 'last'
      ? [...activities].sort((a, b) => b.startDate.localeCompare(a.startDate))[0]
      : activities.find((a) => a.id === id);
  if (!activity) {
    return {
      text:
        !id || id === 'last'
          ? 'No activities yet (sync activities first, or use demo mode).'
          : `Activity "${id}" not found.`,
      data: null,
    };
  }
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
    deps: depsInHold(deps(state), await loadKept(state, demo)),
  });
  return {
    text: flagsFirst(analysis.flags, analysis.headline),
    data: { metrics, analysis, disclaimer: analysis.disclaimer },
  };
}

export async function toolNext(state: McpState, demo: boolean, note?: string): Promise<ToolResult> {
  const { profile, activities, goal, dailyLoads, wellness } = await loadCtx(state, demo);
  const context = buildCoachContext({
    activities,
    profile,
    goal,
    asOfDate: refNowIso(state, demo),
    ...(demo ? {} : { today: localTodayKey(state.config) }),
    dailyLoads,
    wellness,
  });
  const kept = await loadKept(state, demo);
  const suggested = await suggestNextWorkout({
    context,
    profile,
    note,
    hold: kept?.hold,
    deps: deps(state),
  });
  const workout = { ...suggested, flags: withHoldEnds(suggested.flags, kept) };
  // On a STOP the rationale already is the stop message.
  const flags = workout.flags.filter((f) => f !== workout.rationale);
  return { text: flagsFirst(flags, `${workout.title}: ${workout.rationale}`), data: workout };
}

/**
 * Personal records (RACE-013): the demo table, or the durable ledger folded
 * from stored segment efforts + race results (overrides applied).
 */
export async function toolPersonalRecords(state: McpState, demo: boolean): Promise<ToolResult> {
  const asOf = refNowIso(state, demo);
  const table = demo ? demoPersonalRecords(asOf) : await state.store.loadPersonalRecords(asOf);
  const newOnes = table.records.filter((r) => r.isNew).map((r) => r.label);
  const text =
    table.records.length === 0
      ? 'No personal records yet (sync runs with GPS streams, or race a standard distance).'
      : `${table.records.length} personal records: ${table.records
          .map((r) => `${r.label} ${formatEffortTime(r.best.timeSec)}`)
          .join(', ')}.${newOnes.length > 0 ? ` New: ${newOnes.join(', ')}.` : ''}`;
  return { text, data: table };
}

export async function toolPlan(
  state: McpState,
  args: {
    demo: boolean;
    /** MVP-026: `build` = a no-race fitness block (4-16 weeks, clamped). */
    kind?: PlanKind;
    race?: RaceDistance;
    /** PLAN-025: goal finish time, whole seconds. */
    goalTimeSec?: number;
    /** PLAN-025: race distance in meters (race `custom`). */
    customDistanceM?: number;
    /** PLAN-026: availability, merged over the stored preferences (never saved: MCP is read-only). */
    preferences?: PlanPreferencesRequest;
    weeks?: number;
    start?: string;
    date?: string;
    note?: string;
  },
): Promise<ToolResult> {
  const { profile, activities, goal: storedGoal, dailyLoads } = await loadCtx(state, args.demo);
  const kind: PlanKind = args.kind ?? 'race';
  const build = kind === 'build';
  // PLAN-025: the shared rule keeps a stored goal time / custom distance when
  // the args leave them out. A build plan has no race, so no race date.
  const resolved = resolvePlanGoal(storedGoal, {
    build,
    race: args.race,
    date: args.date,
    today: refNowIso(state, args.demo).slice(0, 10),
    goalTimeSec: args.goalTimeSec,
    customDistanceM: args.customDistanceM,
    ...(args.preferences ? { preferences: args.preferences } : {}),
  });
  if ('error' in resolved) {
    return {
      text: `Invalid arguments: ${resolved.error}`,
      data: { error: resolved.error },
      isError: true,
    };
  }
  const { goal } = resolved;
  const weeks = args.weeks ?? 8;
  const asOfDate = refNowIso(state, args.demo);
  const startDate = args.start ?? asOfDate.slice(0, 10);
  const context = buildCoachContext({ activities, profile, goal, asOfDate, dailyLoads });
  // PLAN-025: the goal time rated against current fitness (additive). PLAN-027:
  // rated first so the coach can narrate it among the Daniels facts.
  const ratedGoal = build ? null : goal;
  const goalAssessment = args.demo
    ? demoPlanGoalAssessment(ratedGoal, asOfDate)
    : await loadPlanGoalAssessment(state.store, ratedGoal, profile, asOfDate);
  const kept = await loadKept(state, args.demo);
  const made = await generatePlan({
    profile,
    goal,
    weeks,
    kind,
    startDate,
    context,
    activities,
    // PLAN-026: the Daniels builder plans at the resolved current VDOT.
    currentVdot: args.demo
      ? demoCurrentVdot(asOfDate)
      : await loadCurrentVdot(state.store, asOfDate),
    longRunsWait: args.demo ? undefined : () => loadLongRunsWait(state.store, asOfDate),
    longRunsReplaced: args.demo ? undefined : () => loadLongRunsReplaced(state.store, asOfDate),
    goalAssessment,
    note: args.note,
    ...(kept ? { kept, replaces: () => loadReplacedPlan(state.store) } : {}),
    deps: deps(state),
  });
  const { validation, disclaimer, seed, halted, extraLongRuns } = made;
  const flags = withHoldEnds(made.flags, kept);
  const plan = halted ? made.plan : planAsHeld(made.plan, kept, asOfDate);
  if (!validation.valid) {
    // Never hand back a plan that still breaks a guardrail after repair.
    return {
      text: `Plan rejected: ${validation.violations.length} guardrail issue(s) remained after repair.`,
      data: { validation, disclaimer, flags },
      isError: true,
    };
  }
  if (halted) {
    // A STOP: the coach returned a week of rest.
    return {
      text: flagsFirst(
        flags,
        'No training plan was made, only a week of rest. A saved plan is not changed.',
      ),
      data: { plan, validation, disclaimer, flags, seed, goalAssessment, halted },
    };
  }
  const rating =
    goalAssessment.rating === null
      ? ''
      : ` Goal time: ${goalAssessment.rating}${goalAssessment.suggestedGoalSec !== undefined ? ` (suggested ${formatRaceTime(goalAssessment.suggestedGoalSec)})` : ''}.`;
  return {
    text: flagsFirst(
      flags,
      build
        ? `${plan.weeks.length}-week fitness build (valid${seed ? `; ${seedSummary(seed)}` : ''}).`
        : `${plan.weeks.length}-week ${goal.name ?? goal.distance} plan (valid).${rating}${extraLongRuns?.on === false ? ` No longer long runs: ${extraLongRuns.reason}` : extraLongRuns?.on ? ` Longer long runs are on. ${EXTRA_LONG_RUN_MAY_BE_SHORTER}` : ''}`,
    ),
    data: {
      plan,
      validation,
      disclaimer,
      flags,
      seed,
      goalAssessment,
      ...(extraLongRuns ? { extraLongRuns } : {}),
    },
  };
}
