import type {
  Activity,
  AnalysisResult,
  AthleteProfile,
  CoachContext,
  NextWorkoutResult,
  PlanDay,
  PlanKind,
  PlanResult,
  PlanValidation,
  RaceGoal,
  RedFlag,
  TrainingPlan,
} from '@stride/schemas';
import { LlmPlanProposal } from '@stride/schemas';
import { DEFAULT_MODELS, type ModelConfig } from '../config';
import { createLogger } from '../log';
import { addDays, computeActivityMetrics, formatPace, toDateKey } from '../science/index';
import type { CoachLLM } from './anthropic';
import {
  enforceNextWorkoutReadiness,
  type PlanGuardrailContext,
  repairPlan,
  validatePlan,
} from './guardrail';
import {
  applyHeatToWorkout,
  buildPlanSkeleton,
  clampBuildWeeks,
  makeSession,
  materializeProposal,
  proposeNextWorkout,
} from './planner';
import {
  buildAnalyzePrompt,
  buildClassifyPrompt,
  buildNextPrompt,
  buildPlanProposalPrompt,
  buildPlanSummaryPrompt,
  SYSTEM_PROMPT,
} from './prompts';
import { classifierWarnings, DISCLAIMER, detectRedFlags, shouldHalt } from './safety';

export interface CoachDeps {
  /** LLM for prose enrichment. When absent, deterministic fallbacks are used. */
  llm?: CoachLLM | null;
  models?: ModelConfig;
  /** Injectable clock returning an ISO timestamp (for deterministic tests). */
  nowIso?: () => string;
}

const log = createLogger('coach');

function models(deps?: CoachDeps): ModelConfig {
  return deps?.models ?? DEFAULT_MODELS;
}

function nowIso(deps?: CoachDeps): string {
  return deps?.nowIso ? deps.nowIso() : new Date().toISOString();
}

/**
 * True for LLM failures the USER must fix — a bad/revoked API key (401), a key
 * without access (403) or an unknown model id (404) — as opposed to transient
 * errors (timeouts, 5xx, overload) where a silent fallback is fine.
 */
export function isLlmConfigError(err: unknown): boolean {
  const status = (err as { status?: unknown } | null)?.status;
  if (status === 401 || status === 403 || status === 404) return true;
  const name = (err as { name?: unknown } | null)?.name;
  return typeof name === 'string' && /Authentication|PermissionDenied|NotFound/.test(name);
}

/**
 * Every LLM call falls back to deterministic output on failure. Transient
 * failures stay at debug, but auth/config failures log at WARN so a bad key is
 * not silently invisible (the coach would otherwise just look "dumber").
 */
function logLlmFailure(msg: string, err: unknown): void {
  if (isLlmConfigError(err)) {
    log.warn(`${msg} — check ANTHROPIC_API_KEY and the STRIDE_MODEL_* settings`, {
      err: String(err),
    });
  } else {
    log.debug(msg, { err: String(err) });
  }
}

/**
 * Optional Haiku second pass over free text. It ONLY appends WARNING-level flags
 * (mapped from classifier labels) — the deterministic keyword rules stay
 * authoritative for STOP, so safety never depends on model availability. No-op
 * offline (no `classify`) and never runs once a STOP flag is present.
 */
async function augmentWithClassifier(
  flags: RedFlag[],
  note: string | undefined,
  llm: CoachLLM | null | undefined,
  model: string,
): Promise<void> {
  if (!note || !llm?.classify || shouldHalt(flags)) return;
  try {
    const res = await llm.classify({
      model,
      system: SYSTEM_PROMPT,
      prompt: buildClassifyPrompt(note),
    });
    if (!res.refused) flags.push(...classifierWarnings(res.labels));
  } catch (err) {
    logLlmFailure('LLM classify augmentation failed; keeping keyword flags only', err);
  }
}

// --- Deterministic analysis narrative (used with or without an LLM) ---

function composeAnalysis(
  activity: Activity,
  m: ReturnType<typeof computeActivityMetrics>,
): { headline: string; explanation: string } {
  const km = (m.distanceM / 1000).toFixed(1);
  const headline = `${activity.name} · ${km} km · ${m.tss} TSS${m.intensityFactor ? ` · IF ${m.intensityFactor}` : ''}`;

  const parts: string[] = [];
  parts.push(
    `This ${Math.round(m.durationSec / 60)}-minute run carried a training load of ${m.tss} TSS (via ${m.method}).`,
  );
  if (m.averagePaceSecPerKm) {
    const gap =
      m.gradeAdjustedPaceSecPerKm &&
      Math.abs(m.gradeAdjustedPaceSecPerKm - m.averagePaceSecPerKm) > 3
        ? ` (grade-adjusted ${formatPace(m.gradeAdjustedPaceSecPerKm)})`
        : '';
    parts.push(`You averaged ${formatPace(m.averagePaceSecPerKm)}${gap}.`);
  }
  if (m.averageHr && m.efficiencyFactor) {
    parts.push(`At ${m.averageHr} bpm average, your efficiency factor was ${m.efficiencyFactor}.`);
  }
  if (m.aerobicDecouplingPct !== undefined) {
    const verdict =
      m.aerobicDecouplingPct < 5
        ? 'strong aerobic durability — pace held steady relative to heart rate'
        : m.aerobicDecouplingPct < 10
          ? 'moderate cardiac drift — normal for a longer or warmer effort'
          : 'high decoupling — a sign to build more easy aerobic base before adding intensity';
    parts.push(`Aerobic decoupling was ${m.aerobicDecouplingPct}%, indicating ${verdict}.`);
  }
  if (m.zoneDistribution) {
    parts.push(
      `Intensity split: ${m.zoneDistribution.easyPct}% easy / ${m.zoneDistribution.moderatePct}% moderate / ${m.zoneDistribution.hardPct}% hard.`,
    );
  }
  return { headline, explanation: parts.join(' ') };
}

/** Analyze a completed workout: deterministic metrics + an explanation. */
export async function analyzeWorkout(params: {
  activity: Activity;
  profile: AthleteProfile;
  context?: CoachContext;
  note?: string;
  deps?: CoachDeps;
}): Promise<AnalysisResult> {
  const { activity, profile, context, note, deps } = params;
  const metrics = computeActivityMetrics(activity, profile);
  const redFlags = detectRedFlags({
    text: note,
    profile,
    tsb: context?.fitness?.tsb,
    acwrFlag: context?.acwr?.flag,
  });

  const base = composeAnalysis(activity, metrics);
  const { streams: _streams, ...summary } = activity;

  // Safety halt: on a STOP flag, return a safe result and DO NOT call the model.
  if (shouldHalt(redFlags)) {
    const stop = redFlags.find((f) => f.severity === 'stop');
    return {
      activity: summary,
      headline: base.headline,
      explanation:
        stop?.message ?? 'Stop exercising and consult a medical professional before continuing.',
      flags: redFlags.map((f) => f.message),
      disclaimer: DISCLAIMER,
    };
  }

  await augmentWithClassifier(redFlags, note, deps?.llm, models(deps).classify);

  let explanation = base.explanation;
  const llm = deps?.llm;
  if (llm) {
    try {
      const res = await llm.complete({
        model: models(deps).chat,
        system: SYSTEM_PROMPT,
        prompt: buildAnalyzePrompt(activity, metrics, context),
        path: 'analyze',
      });
      // Discard refused/truncated output → keep the deterministic explanation.
      if (res.text && !res.refused && res.stopReason !== 'max_tokens') explanation = res.text;
    } catch (err) {
      logLlmFailure('LLM analysis enrichment failed; using deterministic explanation', err);
    }
  }

  return {
    activity: summary,
    headline: base.headline,
    explanation,
    flags: redFlags.map((f) => f.message),
    disclaimer: DISCLAIMER,
  };
}

/** Suggest the next workout: deterministic prescription + coaching rationale. */
export async function suggestNextWorkout(params: {
  context: CoachContext;
  profile: AthleteProfile;
  note?: string;
  deps?: CoachDeps;
}): Promise<NextWorkoutResult> {
  const { context, profile, note, deps } = params;
  const llm = deps?.llm;
  const redFlags = detectRedFlags({
    text: note,
    profile,
    tsb: context.fitness?.tsb,
    acwrFlag: context.acwr?.flag,
    heat: context.heat,
  });
  if (shouldHalt(redFlags)) {
    const suggestion = makeSession('rest', 0, 3.0, {
      rationale:
        redFlags.find((f) => f.severity === 'stop')?.message ?? 'Rest and seek medical advice.',
    });
    return { ...suggestion, disclaimer: DISCLAIMER, flags: redFlags.map((f) => f.message) };
  }

  await augmentWithClassifier(redFlags, note, llm, models(deps).classify);

  // The readiness guardrail backs the planner up: low readiness never yields a
  // hard session, whatever path picked it (RACE-023).
  // RACE-022: the heat adjustment comes last, so it applies to whatever session
  // survived the readiness guardrail (slower paces, or easy-by-effort when too hot).
  const suggestion = applyHeatToWorkout(
    enforceNextWorkoutReadiness(proposeNextWorkout(context, profile), context.readiness),
    context.heat,
  );
  if (llm) {
    try {
      const res = await llm.complete({
        model: models(deps).chat,
        system: SYSTEM_PROMPT,
        prompt: buildNextPrompt(context, suggestion.title),
        maxTokens: 400,
        path: 'next',
      });
      if (res.text && !res.refused && res.stopReason !== 'max_tokens')
        suggestion.rationale = res.text;
    } catch (err) {
      logLlmFailure('LLM next-workout rationale failed; using deterministic rationale', err);
    }
  }
  return { ...suggestion, disclaimer: DISCLAIMER, flags: redFlags.map((f) => f.message) };
}

/** Run validate → repair → re-validate (the exact skeleton guardrail flow). */
function runGuardrail(
  plan: TrainingPlan,
  ctx: PlanGuardrailContext,
): { plan: TrainingPlan; validation: PlanValidation } {
  let validation = validatePlan(plan, ctx);
  let out = plan;
  if (!validation.valid) {
    out = repairPlan(plan, ctx).plan;
    validation = { ...validatePlan(out, ctx), repaired: true };
  }
  return { plan: out, validation };
}

/**
 * Generate a periodized plan.
 *
 * - No LLM (all offline / golden tests): use `buildPlanSkeleton`, seeded with
 *   `context.fitnessSeed` when the context has one (MVP-025); without a seed
 *   it is the fixed-minute skeleton, so golden snapshots stay byte-identical.
 *   The seed used is returned as `seed` on the result.
 * - LLM present: ask for a STRUCTURAL proposal (Option A) via structured
 *   outputs, materialize it into real numbers with `makeSession`, then run the
 *   hardened guardrail. Valid → return; repaired-to-valid → return (repaired:
 *   true, violations recorded); unrepairable/refused/empty → reject and fall
 *   back to the always-valid skeleton.
 * - `kind: 'build'` (MVP-026): a no-race fitness block of 4-16 weeks (clamped)
 *   from `buildPlanSkeleton`. The structural LLM proposal is skipped (it is
 *   race-shaped) so a build plan never gains a peak, taper or race session;
 *   the LLM may still write the prose summary.
 */
export async function generatePlan(params: {
  profile: AthleteProfile;
  goal: RaceGoal;
  weeks: number;
  /** Plan kind (MVP-026); default `race`. */
  kind?: PlanKind;
  startDate: string;
  context?: CoachContext;
  note?: string;
  deps?: CoachDeps;
}): Promise<PlanResult> {
  const { profile, goal, startDate, context, note, deps } = params;
  const kind: PlanKind = params.kind ?? 'race';
  const weeks = kind === 'build' ? clampBuildWeeks(params.weeks) : params.weeks;
  const createdAt = nowIso(deps);
  const planId =
    kind === 'build' ? `plan-${startDate}-${weeks}w-build` : `plan-${startDate}-${weeks}w`;
  // MVP-025: start from what the athlete has actually run lately (absent with
  // fewer than 3 runs in the last 4 weeks, or without a context).
  const seed = context?.fitnessSeed;
  // GOAL §7 ramp cap uses CTL when we know current fitness; else cold-start TSS.
  const guardrailCtx: PlanGuardrailContext = {
    seedCtl: context?.fitness?.ctl,
    seedAtl: context?.fitness?.atl,
    experienceLevel: profile.experienceLevel,
  };

  const flags = detectRedFlags({
    text: note,
    profile,
    tsb: context?.fitness?.tsb,
    acwrFlag: context?.acwr?.flag,
  });

  // Safety halt: a STOP flag (e.g. chest pain) must NOT yield a training plan.
  // Return a safe, all-rest single week whose summary carries the referral
  // message — consistent with `analyzeWorkout`/`suggestNextWorkout`. The model
  // is never consulted on a halt.
  if (shouldHalt(flags)) {
    const start = toDateKey(startDate);
    const stopMessage =
      flags.find((f) => f.severity === 'stop')?.message ??
      'Stop exercising and consult a medical professional before continuing.';
    const days: PlanDay[] = Array.from({ length: 7 }, (_, i) => {
      const date = addDays(start, i);
      return { day: i + 1, date, sessions: [makeSession('rest', 0, 3.0, { date })] };
    });
    const safePlan: TrainingPlan = {
      id: planId,
      createdAt,
      goal,
      startDate: start,
      endDate: addDays(start, 6),
      summary: stopMessage,
      weeks: [
        {
          weekNumber: 1,
          phase: 'recovery',
          focus: 'Rest and seek medical guidance before resuming training.',
          targetTss: 0,
          targetDistanceKm: 0,
          days,
        },
      ],
    };
    return {
      plan: safePlan,
      validation: { valid: true, violations: [], repaired: false },
      disclaimer: DISCLAIMER,
      flags: flags.map((f) => f.message),
    };
  }

  const skeleton = () =>
    runGuardrail(
      buildPlanSkeleton({
        profile,
        goal,
        weeks,
        startDate,
        planId,
        createdAt,
        seed,
        ...(kind === 'build' ? { kind } : {}),
      }),
      guardrailCtx,
    );

  const llm = deps?.llm;
  let result: { plan: TrainingPlan; validation: PlanValidation } | undefined;

  // Structured proposal→materialize→repair→reject loop runs ONLY when an LLM is
  // present (and no STOP flag). The no-key path never enters here.
  if (!shouldHalt(flags) && llm && context && kind === 'race') {
    try {
      const proposal = await llm.parse(
        {
          model: models(deps).plan,
          system: SYSTEM_PROMPT,
          prompt: buildPlanProposalPrompt(context, weeks, goal),
          maxTokens: 4096,
          path: 'plan-proposal',
        },
        LlmPlanProposal,
      );
      if (!proposal.refused && proposal.value && proposal.value.weeks.length > 0) {
        const materialized = materializeProposal(proposal.value, {
          profile,
          goal,
          weeks,
          startDate,
          planId,
          createdAt,
          seed,
        });
        if (materialized.weeks.length > 0) {
          const gr = runGuardrail(materialized, guardrailCtx);
          if (gr.validation.valid) result = gr; // valid or repaired-to-valid
          // else: unrepairable → reject; fall through to the skeleton below.
        }
      }
    } catch (err) {
      logLlmFailure('LLM structured plan failed; falling back to skeleton', err);
    }
  }

  if (!result) result = skeleton();

  // Prose summary enrichment (skip on halt). Additive; never changes numbers.
  if (!shouldHalt(flags) && llm && context) {
    try {
      const res = await llm.complete({
        model: models(deps).plan,
        system: SYSTEM_PROMPT,
        prompt: buildPlanSummaryPrompt(result.plan, context),
        maxTokens: 500,
        path: 'plan-summary',
      });
      if (res.text && !res.refused && res.stopReason !== 'max_tokens') {
        result = { plan: { ...result.plan, summary: res.text }, validation: result.validation };
      }
    } catch (err) {
      logLlmFailure('LLM plan summary failed; using deterministic summary', err);
    }
  }

  return {
    plan: result.plan,
    validation: result.validation,
    disclaimer: DISCLAIMER,
    flags: flags.map((f) => f.message),
    ...(seed ? { seed } : {}),
  };
}
