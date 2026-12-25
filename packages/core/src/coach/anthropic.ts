import Anthropic from '@anthropic-ai/sdk';
import { betaZodTool } from '@anthropic-ai/sdk/helpers/beta/zod';
import { zodOutputFormat } from '@anthropic-ai/sdk/helpers/zod';
import type { z } from 'zod';
import type { StrideConfig } from '../config';
import { type LlmUsage, logLlmCall, toLlmUsage } from './llm-log';
import { COACH_TOOLS, type CoachDataProvider } from './tools';

// --- Result shapes returned across the CoachLLM seam ---

/** The result of a free-text completion. `refused` is true on a safety refusal. */
export interface CompleteResult {
  text: string;
  usage?: LlmUsage;
  requestId?: string;
  stopReason?: string | null;
  refused: boolean;
}

/** The result of a structured-output parse. `value` is absent on refusal/failure. */
export interface ParseResult<T> {
  value?: T;
  usage?: LlmUsage;
  requestId?: string;
  stopReason?: string | null;
  refused: boolean;
}

/** The result of the Haiku classification pass: a list of concern labels. */
export interface ClassifyResult {
  labels: string[];
  usage?: LlmUsage;
  requestId?: string;
  refused: boolean;
}

export interface CompleteOptions {
  model: string;
  system: string;
  prompt: string;
  /** The most output tokens, thinking included; default {@link PROSE_MAX_TOKENS}. */
  maxTokens?: number;
  /** Logical path label for audit logging (e.g. 'analyze', 'next'). */
  path?: string;
  /** Stops the call early, on top of its own {@link LlmCallLimit}. */
  signal?: AbortSignal;
}

export interface ParseOptions extends CompleteOptions {}
export interface ClassifyOptions extends CompleteOptions {}

export interface RunToolsOptions extends CompleteOptions {
  /** The data source the read-only tools read from. */
  provider: CoachDataProvider;
}

/**
 * The LLM seam the coach depends on. This indirection keeps the coach fully
 * testable offline: with no API key `createCoachLLM` returns null and the coach
 * uses its deterministic fallbacks; tests inject a fake implementing this
 * interface. Every method returns a rich result so the coach can honor refusals
 * and truncation (discard model output → deterministic fallback).
 */
export interface CoachLLM {
  /** Free-text completion (streamed under the hood for interactive paths). */
  complete(opts: CompleteOptions): Promise<CompleteResult>;
  /** Structured output constrained to a Zod schema (used for plan proposals). */
  parse<T>(opts: ParseOptions, schema: z.ZodType<T>): Promise<ParseResult<T>>;
  /** Optional cheap classification pass (Haiku). */
  classify?(opts: ClassifyOptions): Promise<ClassifyResult>;
  /** Optional tool-runner over the shared read-only toolset. */
  runTools?(opts: RunToolsOptions): Promise<CompleteResult>;
}

/**
 * Minimal structural view of the Anthropic client the implementation uses. The
 * real SDK client is assignable to this; tests inject a capturing fake to assert
 * per-path model tier and `cache_control` placement without any network.
 */
export interface AnthropicLike {
  messages: {
    create(params: any, options?: any): Promise<any>;
    parse(params: any, options?: any): Promise<any>;
    stream(params: any, options?: any): { finalMessage(): Promise<any> };
  };
  beta: {
    messages: {
      toolRunner(params: any, options?: any): any;
    };
  };
}

/** Frozen system prefix as a cacheable block (min 4096-token prefix on our models). */
function cachedSystem(system: string) {
  return [{ type: 'text' as const, text: system, cache_control: { type: 'ephemeral' as const } }];
}

function extractText(message: any): string {
  const content = Array.isArray(message?.content) ? message.content : [];
  return content
    .filter((b: any) => b?.type === 'text' && typeof b.text === 'string')
    .map((b: any) => b.text)
    .join('\n')
    .trim();
}

function requestIdOf(message: any): string | undefined {
  return message?._request_id ?? message?.request_id ?? undefined;
}

/** Best-effort parse of the classifier's reply into a list of labels. */
function parseLabels(text: string): string[] {
  const trimmed = text.trim();
  try {
    const parsed = JSON.parse(trimmed);
    if (Array.isArray(parsed)) return parsed.filter((x): x is string => typeof x === 'string');
  } catch {
    // fall through to a lenient comma/space split
  }
  return trimmed
    .replace(/[[\]"']/g, '')
    .split(/[,\n]/)
    .map((s) => s.trim())
    .filter(Boolean);
}

/**
 * Output cap for prose. Thinking counts towards `max_tokens`, so a cap sized for
 * the 2-3 sentences alone can be used up before the answer, which is then
 * discarded. The prompt sets the length; this only stops a runaway.
 */
export const PROSE_MAX_TOKENS = 4096;

/**
 * Output cap for the plan proposal: one entry per training day, about 110 of
 * them (some 5000 tokens) for a 24-week marathon plan, on top of the thinking.
 * A cut-off answer is not valid JSON, so the whole proposal would be lost.
 */
export const PROPOSAL_MAX_TOKENS = 16_000;

/** How long one kind of call may take, in milliseconds. */
export interface LlmCallLimit {
  /**
   * One attempt: for a plain request the whole answer, for a stream only the
   * response headers (the SDK's `timeout` does not cover a stream's body).
   */
  attemptMs: number;
  /**
   * The whole call: every attempt, the wait between them (the SDK obeys any
   * `retry-after`, even an hour) and a stream's body.
   */
  totalMs: number;
}

export interface LlmLimits {
  /** Streamed prose: analyze, next and the plan summary (at most {@link PROSE_MAX_TOKENS}). */
  prose: LlmCallLimit;
  /** The plan proposal (at most {@link PROPOSAL_MAX_TOKENS}) and the tool runner: unstreamed, with thinking on. */
  proposal: LlmCallLimit;
  /** The short Haiku note check (256 tokens). */
  classify: LlmCallLimit;
  /** Retries after the first attempt. */
  maxRetries: number;
}

/**
 * Every call has a deterministic fallback, so waiting long for the model is
 * never worth it. The SDK's own defaults (10 minutes, 2 retries) would hold the
 * CLI, API and MCP for half an hour on a stalled connection.
 */
export const LLM_LIMITS: LlmLimits = {
  prose: { attemptMs: 30_000, totalMs: 90_000 },
  proposal: { attemptMs: 120_000, totalMs: 150_000 },
  classify: { attemptMs: 15_000, totalMs: 30_000 },
  maxRetries: 1,
};

/**
 * `llm` with one time budget for all its calls together, counted from now. A
 * plan makes up to three calls in a row; the ones the budget cuts off fall back
 * to the deterministic text. For callers that wait only so long for an answer.
 */
export function withLlmBudget(llm: CoachLLM, totalMs: number): CoachLLM {
  const signal = AbortSignal.timeout(totalMs);
  const { classify, runTools } = llm;
  return {
    complete: (opts) => llm.complete({ ...opts, signal }),
    parse: (opts, schema) => llm.parse({ ...opts, signal }, schema),
    ...(classify ? { classify: (opts) => classify.call(llm, { ...opts, signal }) } : {}),
    ...(runTools ? { runTools: (opts) => runTools.call(llm, { ...opts, signal }) } : {}),
  };
}

/**
 * Create a Claude-backed CoachLLM, or null if no API key is configured.
 * `limits` is for tests; the apps use {@link LLM_LIMITS}.
 */
export function createCoachLLM(
  config: StrideConfig,
  injected?: AnthropicLike,
  limits: LlmLimits = LLM_LIMITS,
): CoachLLM | null {
  if (!config.anthropicApiKey && !injected) return null;
  const client: AnthropicLike =
    injected ??
    (new Anthropic({
      apiKey: config.anthropicApiKey,
      timeout: limits.proposal.attemptMs,
      maxRetries: limits.maxRetries,
    }) as unknown as AnthropicLike);

  /** The SDK request options for one call; the total starts counting now. */
  const within = ({ attemptMs, totalMs }: LlmCallLimit, signal?: AbortSignal) => ({
    timeout: attemptMs,
    signal: AbortSignal.any([AbortSignal.timeout(totalMs), ...(signal ? [signal] : [])]),
  });

  // Per-tier adaptive thinking + effort. NEVER send temperature/budget_tokens
  // (they 400 on Opus 4.8 / Sonnet 5 / Haiku 4.5). Classify (Haiku) uses no
  // thinking and no effort (effort errors on Haiku 4.5).
  function tierFor(model: string): {
    thinking?: { type: 'adaptive' };
    effort?: 'low' | 'medium' | 'high' | 'xhigh' | 'max';
  } {
    if (model === config.models.classify) return {};
    if (model === config.models.plan) return { thinking: { type: 'adaptive' }, effort: 'high' };
    return { thinking: { type: 'adaptive' }, effort: 'medium' };
  }

  function baseParams(opts: CompleteOptions, extraOutputConfig?: Record<string, unknown>) {
    const tier = tierFor(opts.model);
    const outputConfig = {
      ...(tier.effort ? { effort: tier.effort } : {}),
      ...(extraOutputConfig ?? {}),
    };
    return {
      model: opts.model,
      max_tokens: opts.maxTokens ?? PROSE_MAX_TOKENS,
      system: cachedSystem(opts.system),
      messages: [{ role: 'user' as const, content: opts.prompt }],
      ...(tier.thinking ? { thinking: tier.thinking } : {}),
      ...(Object.keys(outputConfig).length > 0 ? { output_config: outputConfig } : {}),
    };
  }

  return {
    async complete(opts: CompleteOptions): Promise<CompleteResult> {
      // Interactive paths stream and take the final message.
      const stream = client.messages.stream(baseParams(opts), within(limits.prose, opts.signal));
      const message = await stream.finalMessage();
      const refused = message?.stop_reason === 'refusal';
      const result: CompleteResult = {
        text: refused ? '' : extractText(message),
        usage: toLlmUsage(message?.usage),
        requestId: requestIdOf(message),
        stopReason: message?.stop_reason ?? null,
        refused,
      };
      logLlmCall({
        path: opts.path ?? 'complete',
        model: opts.model,
        requestId: result.requestId,
        usage: result.usage,
        stopReason: result.stopReason,
        refused: result.refused,
      });
      return result;
    },

    async parse<T>(opts: ParseOptions, schema: z.ZodType<T>): Promise<ParseResult<T>> {
      const params = baseParams(opts, { format: zodOutputFormat(schema) });
      const message = await client.messages.parse(params, within(limits.proposal, opts.signal));
      const refused = message?.stop_reason === 'refusal';
      const value = refused ? undefined : ((message?.parsed_output ?? undefined) as T | undefined);
      const result: ParseResult<T> = {
        value,
        usage: toLlmUsage(message?.usage),
        requestId: requestIdOf(message),
        stopReason: message?.stop_reason ?? null,
        refused,
      };
      logLlmCall({
        path: opts.path ?? 'plan-proposal',
        model: opts.model,
        requestId: result.requestId,
        usage: result.usage,
        stopReason: result.stopReason,
        refused: result.refused,
      });
      return result;
    },

    async classify(opts: ClassifyOptions): Promise<ClassifyResult> {
      // Haiku, no thinking/effort. Plain create (short, cheap).
      const message = await client.messages.create(
        baseParams({ maxTokens: 256, ...opts }),
        within(limits.classify, opts.signal),
      );
      const refused = message?.stop_reason === 'refusal';
      const result: ClassifyResult = {
        labels: refused ? [] : parseLabels(extractText(message)),
        usage: toLlmUsage(message?.usage),
        requestId: requestIdOf(message),
        refused,
      };
      logLlmCall({
        path: 'classify',
        model: opts.model,
        requestId: result.requestId,
        usage: result.usage,
        stopReason: message?.stop_reason ?? null,
        refused: result.refused,
      });
      return result;
    },

    async runTools(opts: RunToolsOptions): Promise<CompleteResult> {
      // A tool runner over the SHARED read-only toolset (same facts MCP exposes).
      // Strict, frozen-order tools with inline examples (GOAL §8). Live-only —
      // exercised via the mock seam in tests; asserting real cache_read>0 and
      // real streaming requires a network and is documented, not run.
      const tools = COACH_TOOLS.map((tool) =>
        betaZodTool({
          name: tool.name,
          description:
            tool.examples.length > 0
              ? `${tool.description}\nExamples: ${tool.examples.map((e) => JSON.stringify(e)).join(' ')}`
              : tool.description,
          inputSchema: tool.inputSchema,
          run: async (args) => JSON.stringify((await tool.run(opts.provider, args)).data),
        }),
      );
      const tier = tierFor(opts.model);
      const message = await client.beta.messages.toolRunner(
        {
          model: opts.model,
          max_tokens: opts.maxTokens ?? PROSE_MAX_TOKENS,
          system: cachedSystem(opts.system),
          messages: [{ role: 'user' as const, content: opts.prompt }],
          tools,
          ...(tier.thinking ? { thinking: tier.thinking } : {}),
          ...(tier.effort ? { output_config: { effort: tier.effort } } : {}),
        },
        within(limits.proposal, opts.signal),
      );
      const refused = message?.stop_reason === 'refusal';
      const result: CompleteResult = {
        text: refused ? '' : extractText(message),
        usage: toLlmUsage(message?.usage),
        requestId: requestIdOf(message),
        stopReason: message?.stop_reason ?? null,
        refused,
      };
      logLlmCall({
        path: 'tools',
        model: opts.model,
        requestId: result.requestId,
        usage: result.usage,
        stopReason: result.stopReason,
        refused: result.refused,
      });
      return result;
    },
  };
}
