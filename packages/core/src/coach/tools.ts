import type { CoachContext, TrainingPlan, Zones } from '@stride/schemas';
import {
  GetNextWorkoutInputsInput,
  GetPaceZonesInput,
  GetPlanContextInput,
  GetPlanWeekInput,
  GetRacesInput,
  GetRecentActivitiesInput,
  GetTrainingLoadInput,
  GetTrainingPacesInput,
} from '@stride/schemas';
import type { z } from 'zod';
import { coachRaceFacts, type RaceList } from '../races';
import { danielsPaces } from '../science/daniels';
import { toDateKey } from '../science/dates';
import { type ResolveVdotInput, resolveCurrentVdot } from '../science/vdot-resolver';
import { pacesProvenance } from './paces';
import { currentPlanWeekNumber, formatDanielsPaces, planWeekFacts } from './plan-facts';
import type { DoneRuns } from './plan-shown';

/**
 * The single source of read-only "facts" the coach exposes — to the Claude tool
 * runner AND to the MCP server. Both build a provider and call the SAME tool
 * functions, so MCP and the coach return byte-identical values (GOAL §8). Every
 * value here is already computed by the deterministic engine; the tools only
 * project the pre-built `CoachContext` (+ zones), never compute anything.
 */
export interface CoachDataProvider {
  getContext(): Promise<CoachContext> | CoachContext;
  getZones(): Promise<Zones> | Zones;
  /**
   * Resolved race results (RACE-012). Optional: a provider without race data
   * makes `get_races` report an empty list rather than fail.
   */
  getRaces?(): Promise<RaceList> | RaceList;
  /**
   * The VDOT resolver's inputs (PLAN-003) for `get_training_paces` (PLAN-027).
   * Optional: without it the tool reports no VDOT rather than fail.
   */
  getVdotInputs?(): Promise<ResolveVdotInput> | ResolveVdotInput;
  /**
   * The stored plan for `get_plan_week` (PLAN-027); null when none is saved.
   * Optional: without it the tool reports no plan rather than fail.
   */
  getPlan?(): Promise<TrainingPlan | null> | TrainingPlan | null;
  /** What was done of that plan: a run that is done keeps its name. Optional, as nothing else needs it. */
  getPlanProgress?(): Promise<DoneRuns | null> | DoneRuns | null;
}

/** A tool's output: a one-line human summary plus the structured facts. */
export interface CoachToolResult {
  summary: string;
  data: unknown;
}

/**
 * A read-only tool definition. `inputSchema` lives in `@stride/schemas` and is
 * reused verbatim by both consumers; `examples` raise complex-parameter
 * accuracy in the tool runner (GOAL §8) and are stable so the tool prefix caches.
 */
export interface CoachToolDef<I = unknown> {
  name: string;
  description: string;
  inputSchema: z.ZodType<I>;
  examples: I[];
  run(provider: CoachDataProvider, input: I): Promise<CoachToolResult>;
}

// --- The five §8 tool functions (pure over a provider) ---

async function getTrainingLoad(provider: CoachDataProvider): Promise<CoachToolResult> {
  const ctx = await provider.getContext();
  const f = ctx.fitness ?? null;
  const a = ctx.acwr ?? null;
  const ramp = ctx.rampRatePerWeek ?? null;
  const summary = f
    ? `Fitness (CTL) ${f.ctl}, Fatigue (ATL) ${f.atl}, Form (TSB) ${f.tsb}. ACWR ${a?.acwr ?? '—'} (${a?.flag ?? 'n/a'}). Ramp ${ramp ?? '—'}/week.`
    : 'No training-load data available (sync activities first, or use demo mode).';
  return { summary, data: { fitness: f, acwr: a, rampRatePerWeek: ramp } };
}

async function getRecentActivities(
  provider: CoachDataProvider,
  input: GetRecentActivitiesInput,
): Promise<CoachToolResult> {
  const ctx = await provider.getContext();
  const limit = input.limit ?? 10;
  const items = ctx.recentActivities.slice(0, limit);
  return { summary: `${items.length} recent activities.`, data: items };
}

async function getPaceZones(provider: CoachDataProvider): Promise<CoachToolResult> {
  const zones = await provider.getZones();
  return {
    summary: `${zones.hr.length} HR zones, ${zones.pace.length} pace zones.`,
    data: zones,
  };
}

async function getNextWorkoutInputs(provider: CoachDataProvider): Promise<CoachToolResult> {
  const ctx = await provider.getContext();
  const d = ctx.weeklyDistribution;
  const data = {
    tsb: ctx.fitness?.tsb ?? null,
    ctl: ctx.fitness?.ctl ?? null,
    acwrFlag: ctx.acwr?.flag ?? null,
    weeklyEasyPct: d?.easyPct ?? null,
    weeklyModeratePct: d?.moderatePct ?? null,
    weeklyHardPct: d?.hardPct ?? null,
    weeklyVolumeKm: ctx.weeklyVolumeKm ?? null,
    planPhase: ctx.planPhase ?? null,
    daysToRace: ctx.daysToRace ?? null,
    lastActivity: ctx.recentActivities[0] ?? null,
    /** RACE-023: computed readiness (score, level, reasons); never the raw resting-HR series. */
    readiness: ctx.readiness ?? null,
  };
  return {
    summary: `Inputs for the next-workout decision (TSB ${data.tsb ?? '—'}, phase ${data.planPhase ?? '—'}).`,
    data,
  };
}

async function getPlanContext(provider: CoachDataProvider): Promise<CoachToolResult> {
  const ctx = await provider.getContext();
  const data = {
    goal: ctx.goal ?? null,
    daysToRace: ctx.daysToRace ?? null,
    planPhase: ctx.planPhase ?? null,
    experienceLevel: ctx.profile.experienceLevel,
    fitness: ctx.fitness ?? null,
    rampRatePerWeek: ctx.rampRatePerWeek ?? null,
    weeklyVolumeKm: ctx.weeklyVolumeKm ?? null,
  };
  return {
    summary: `Plan context for ${ctx.goal?.name ?? ctx.goal?.distance ?? 'no goal'} (${data.daysToRace ?? '—'} days out).`,
    data,
  };
}

async function getRaces(provider: CoachDataProvider): Promise<CoachToolResult> {
  const list = (await provider.getRaces?.()) ?? { races: [], candidates: [] };
  const data = coachRaceFacts(list);
  const best = data.races.reduce((m, r) => Math.max(m, r.vdot), 0);
  return {
    summary: data.races.length
      ? `${data.races.length} race(s); best race VDOT ${best}. ${data.candidateCount} possible race(s) unconfirmed.`
      : `No races detected (${data.candidateCount} possible race(s) unconfirmed).`,
    data,
  };
}

const NO_VDOT_REASON =
  'No current VDOT yet: race a standard distance, log a time trial or set a VDOT in your profile.';

/**
 * PLAN-027: the resolved current VDOT (`resolveCurrentVdot`), its provenance
 * and the Daniels E/M/T/I/R paces at it (`danielsPaces`). Derived numbers only.
 */
async function getTrainingPaces(provider: CoachDataProvider): Promise<CoachToolResult> {
  const inputs = (await provider.getVdotInputs?.()) ?? null;
  const r = inputs ? resolveCurrentVdot(inputs) : null;
  if (!inputs || !r || r.vdot === null) {
    return {
      summary: NO_VDOT_REASON,
      data: {
        asOf: inputs ? toDateKey(inputs.asOf) : null,
        vdot: null,
        source: null,
        provenance: null,
        danielsPaces: null,
        reason: NO_VDOT_REASON,
      },
    };
  }
  const provenance = pacesProvenance(r, inputs.races);
  return {
    summary: `${provenance?.summary ?? `VDOT ${r.vdot}`}. Paces: ${formatDanielsPaces(r.vdot)}.`,
    data: {
      asOf: toDateKey(inputs.asOf),
      vdot: r.vdot,
      source: r.source,
      provenance,
      danielsPaces: danielsPaces(r.vdot),
    },
  };
}

/**
 * PLAN-027: one week of the stored plan (default: the week holding today) with
 * each session's steps and step text and, for a Daniels plan, the week's cap
 * usage (`weekIntensityVsCaps`). Read-only; derived numbers only.
 */
async function getPlanWeek(
  provider: CoachDataProvider,
  input: GetPlanWeekInput,
): Promise<CoachToolResult> {
  const plan = (await provider.getPlan?.()) ?? null;
  if (!plan || plan.weeks.length === 0) {
    return { summary: 'No saved plan (generate one first, or use demo mode).', data: null };
  }
  const ctx = await provider.getContext();
  const weekNumber = input.week ?? currentPlanWeekNumber(plan, ctx.generatedAt);
  const week = plan.weeks.find((w) => w.weekNumber === weekNumber);
  if (!week) {
    return {
      summary: `Week ${weekNumber} is not in this ${plan.weeks.length}-week plan.`,
      data: { planId: plan.id, weeksTotal: plan.weeks.length, weekNumber: null },
    };
  }
  const facts = planWeekFacts(plan, week, await provider.getPlanProgress?.());
  const phase = facts.phaseName ?? facts.phase;
  return {
    summary: `Week ${facts.weekNumber} of ${facts.weeksTotal}, ${phase}: ${facts.targetDistanceKm ?? '—'} km. ${facts.focus}`,
    data: facts,
  };
}

/**
 * The frozen, ordered toolset. Order is stable so the tool block at the front of
 * a cached request never shifts (GOAL §8 "keep the tool set small and stable").
 */
export const COACH_TOOLS: readonly CoachToolDef[] = [
  {
    name: 'get_training_load',
    description:
      'Current fitness (CTL), fatigue (ATL), form (TSB), the ACWR injury-risk guardrail, and the CTL ramp rate. Read-only, already computed.',
    inputSchema: GetTrainingLoadInput,
    examples: [{}],
    run: (p) => getTrainingLoad(p),
  } as CoachToolDef<GetTrainingLoadInput>,
  {
    name: 'get_recent_activities',
    description:
      'Recent activity summaries (date, name, distance, duration, TSS, pace, HR). Read-only. Pass an optional limit (default 10).',
    inputSchema: GetRecentActivitiesInput,
    examples: [{}, { limit: 5 }],
    run: (p, i) => getRecentActivities(p, i),
  } as CoachToolDef<GetRecentActivitiesInput>,
  {
    name: 'get_pace_zones',
    description:
      "The athlete's heart-rate and pace training zones, derived from their threshold anchors. Read-only.",
    inputSchema: GetPaceZonesInput,
    examples: [{}],
    run: (p) => getPaceZones(p),
  } as CoachToolDef<GetPaceZonesInput>,
  {
    name: 'get_next_workout_inputs',
    description:
      'The pre-computed signals that drive the next-workout decision: form (TSB), ACWR flag, weekly intensity distribution, weekly volume, plan phase, days to race, the most recent activity, and readiness (score + reasons, when wellness data exists). Read-only.',
    inputSchema: GetNextWorkoutInputsInput,
    examples: [{}],
    run: (p) => getNextWorkoutInputs(p),
  } as CoachToolDef<GetNextWorkoutInputsInput>,
  {
    name: 'get_plan_context',
    description:
      'The context for building or reasoning about a training plan: goal race, days to race, current phase, experience level, fitness, ramp rate, and weekly volume. Read-only.',
    inputSchema: GetPlanContextInput,
    examples: [{}],
    run: (p) => getPlanContext(p),
  } as CoachToolDef<GetPlanContextInput>,
  // RACE-012: appended (never inserted) so the cached tool prefix stays stable.
  {
    name: 'get_races',
    description:
      "The athlete's detected races (user confirm/reject overrides applied), newest first: date, standard distance, distance in km, moving time, effort VDOT, detection score and who decided. Derived numbers only. Read-only.",
    inputSchema: GetRacesInput,
    examples: [{}],
    run: (p) => getRaces(p),
  } as CoachToolDef<GetRacesInput>,
  // PLAN-027: appended (never inserted) so the cached tool prefix stays stable.
  {
    name: 'get_training_paces',
    description:
      "The athlete's resolved current VDOT with its provenance (race, time trial, profile or training estimate; date, distance, time, age) and the Daniels training paces at it: E range, M, T, I and R, per km, per mile and per 400 m. Derived numbers only. Read-only.",
    inputSchema: GetTrainingPacesInput,
    examples: [{}],
    run: (p) => getTrainingPaces(p),
  } as CoachToolDef<GetTrainingPacesInput>,
  {
    name: 'get_plan_week',
    description:
      "One week of the stored training plan (default: the week holding today; pass week for another): Daniels phase and its purpose, focus, km and TSS, each day's sessions with structured steps and their text, and the week's intensity against Daniels' per-session caps. Read-only.",
    inputSchema: GetPlanWeekInput,
    examples: [{}, { week: 3 }],
    run: (p, i) => getPlanWeek(p, i),
  } as CoachToolDef<GetPlanWeekInput>,
];

/** Look up a tool by name (frozen order preserved). */
export function findCoachTool(name: string): CoachToolDef | undefined {
  return COACH_TOOLS.find((t) => t.name === name);
}

/** Run one tool by name against a provider (validates input via its schema). */
export async function runCoachTool(
  provider: CoachDataProvider,
  name: string,
  input: unknown = {},
): Promise<CoachToolResult> {
  const tool = findCoachTool(name);
  if (!tool) throw new Error(`Unknown coach tool: ${name}`);
  const parsed = tool.inputSchema.parse(input ?? {});
  return tool.run(provider, parsed);
}
