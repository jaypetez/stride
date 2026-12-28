import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js';
import {
  CustomDistanceM,
  findCoachTool,
  GoalTimeSec,
  MAX_NOTE_LENGTH,
  PLAN_RACE_CHOICES,
  PlanPreferencesRequest,
} from '@stride/core';
import { IsoDate, PlanKind } from '@stride/schemas';
import { z } from 'zod';
import pkg from '../package.json' with { type: 'json' };
import { toolRacePredictions } from './predictions';
import type { McpState } from './state';
import {
  factTool,
  type ToolResult,
  toolAnalyze,
  toolNext,
  toolPersonalRecords,
  toolPlan,
} from './tools';

/** Free-text note, bounded: it is forwarded to the LLM and the red-flag screen. */
const noteSchema = () => z.string().max(MAX_NOTE_LENGTH).optional();

function toContent(r: ToolResult) {
  return {
    content: [{ type: 'text' as const, text: `${r.text}\n\n${JSON.stringify(r.data, null, 2)}` }],
    ...(r.isError ? { isError: true } : {}),
  };
}

type FactToolSpec = { name: string; title: string; input: z.ZodRawShape };

/** The read-only §8 fact tools, registered as thin wrappers over the core toolset. */
const FACT_TOOLS: FactToolSpec[] = [
  {
    name: 'get_training_load',
    title: 'Get training load',
    input: { demo: z.boolean().optional() },
  },
  {
    name: 'get_recent_activities',
    title: 'Get recent activities',
    input: { demo: z.boolean().optional(), limit: z.number().int().min(1).max(50).optional() },
  },
  {
    name: 'get_pace_zones',
    title: 'Get HR and pace zones',
    input: { demo: z.boolean().optional() },
  },
  {
    name: 'get_next_workout_inputs',
    title: 'Get next-workout inputs',
    input: { demo: z.boolean().optional() },
  },
  { name: 'get_plan_context', title: 'Get plan context', input: { demo: z.boolean().optional() } },
];

function registerFactTool(server: McpServer, state: McpState, t: FactToolSpec): void {
  const def = findCoachTool(t.name);
  server.registerTool(
    t.name,
    {
      title: t.title,
      description: def?.description ?? t.title,
      inputSchema: t.input,
    },
    async (args) => toContent(await factTool(state, t.name, args as Record<string, unknown>)),
  );
}

/**
 * Read-only Stride MCP server. Every tool calls into @stride/core — the same
 * deterministic engine behind the CLI and API. The five fact tools are thin
 * adapters over the SHARED coach toolset, so MCP and the coach expose
 * byte-identical facts. The three action tools emit the safety disclaimer and
 * accept an optional free-text `note` (threaded into red-flag detection).
 * `get_races` (RACE-012), a sixth read-only fact tool, is appended last.
 * `get_race_predictions` (RACE-014) is a read-only estimate tool.
 * `get_training_paces` and `get_plan_week` (PLAN-027), two more shared
 * read-only fact tools, come last.
 */
export function buildServer(state: McpState): McpServer {
  const server = new McpServer({ name: 'stride', version: pkg.version });

  for (const t of FACT_TOOLS) registerFactTool(server, state, t);

  server.registerTool(
    'analyze_workout',
    {
      title: 'Analyze a workout',
      description: 'Compute metrics for a workout (most recent by default) and explain it.',
      inputSchema: {
        demo: z.boolean().optional(),
        id: z.string().optional(),
        note: noteSchema(),
      },
    },
    async ({ demo, id, note }) => toContent(await toolAnalyze(state, demo ?? false, id, note)),
  );

  server.registerTool(
    'suggest_next_workout',
    {
      title: 'Suggest next workout',
      description: 'Recommend the next workout based on current form, workload, and phase.',
      inputSchema: { demo: z.boolean().optional(), note: noteSchema() },
    },
    async ({ demo, note }) => toContent(await toolNext(state, demo ?? false, note)),
  );

  server.registerTool(
    'generate_plan',
    {
      title: 'Generate a training plan',
      description:
        'Generate a periodized, guardrail-validated training plan: toward a goal race (kind "race", the default) or a no-race "build my fitness" block of 4-16 weeks seeded from recent training (kind "build").',
      inputSchema: {
        demo: z.boolean().optional(),
        kind: PlanKind.optional().describe(
          'race (default): periodize toward the goal race; build: no-race fitness block, 4-16 weeks (race/date ignored)',
        ),
        race: z
          .enum(PLAN_RACE_CHOICES)
          .optional()
          .describe('Goal race; custom needs customDistanceM (or a stored custom goal)'),
        goalTimeSec: GoalTimeSec.optional().describe(
          'Goal finish time in whole seconds; rated against current fitness (goalAssessment), sets race pace and a marathon goal VDOT',
        ),
        customDistanceM: CustomDistanceM.optional().describe(
          'Race distance in meters; only with race "custom"',
        ),
        preferences: PlanPreferencesRequest.optional().describe(
          'Availability for this plan: runDaysPerWeek 3-7, longRunDay 1-7 (1 = Monday), qualityDays, unavailableDays, units km|mi; extraLongRuns true asks for marathon long runs of 28-32 km (the answer says when they are not safe)',
        ),
        weeks: z.number().int().min(1).max(52).optional(),
        start: IsoDate.optional().describe('Plan start date (YYYY-MM-DD)'),
        date: IsoDate.optional().describe('Goal race date (YYYY-MM-DD)'),
        note: noteSchema(),
      },
    },
    async ({
      demo,
      kind,
      race,
      goalTimeSec,
      customDistanceM,
      preferences,
      weeks,
      start,
      date,
      note,
    }) =>
      toContent(
        await toolPlan(state, {
          demo: demo ?? false,
          kind,
          race,
          goalTimeSec,
          customDistanceM,
          preferences,
          weeks,
          start,
          date,
          note,
        }),
      ),
  );

  // RACE-012: registered LAST so the existing tool order never shifts.
  registerFactTool(server, state, {
    name: 'get_races',
    title: 'Get races',
    input: { demo: z.boolean().optional() },
  });
  // RACE-013: appended after get_races so existing tool order is stable.
  server.registerTool(
    'get_personal_records',
    {
      title: 'Get personal records',
      description:
        'Personal records for 400 m, 1 km, 1 mile, 5k, 10k, half and marathon: the current best (fastest stream segment or whole-race time), the PR history, whether it is new (last 7 days), and the distances with no effort yet. Read-only, already computed.',
      inputSchema: { demo: z.boolean().optional() },
    },
    async ({ demo }) => toContent(await toolPersonalRecords(state, demo ?? false)),
  );

  // RACE-014: appended after the action tools so the existing tool order is stable.
  server.registerTool(
    'get_race_predictions',
    {
      title: 'Get race predictions',
      description:
        'Read-only race-time ESTIMATES for 5k, 10k, half and marathon (Daniels VDOT with a Riegel cross-check) from the most recent race or the fitness anchors, with confidence, plus a realistic/stretch/unrealistic rating of the stored goal time. Returns an explicit reason instead of numbers when there is not enough data.',
      inputSchema: { demo: z.boolean().optional() },
    },
    async ({ demo }) => toContent(await toolRacePredictions(state, demo ?? false)),
  );

  // PLAN-027: two more read-only fact tools from the shared core toolset,
  // appended last so every existing tool keeps its name, schema and position.
  registerFactTool(server, state, {
    name: 'get_training_paces',
    title: 'Get training paces',
    input: { demo: z.boolean().optional() },
  });
  registerFactTool(server, state, {
    name: 'get_plan_week',
    title: 'Get plan week',
    input: {
      demo: z.boolean().optional(),
      week: z
        .number()
        .int()
        .min(1)
        .max(52)
        .optional()
        .describe('Plan week number (1-based); default: the week holding today'),
    },
  });

  return server;
}
