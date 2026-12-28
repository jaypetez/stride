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
  WorkoutSuggestion,
} from '@stride/schemas';
import { LlmPlanProposal } from '@stride/schemas';
import { DEFAULT_MODELS, localOffsetIso, type ModelConfig } from '../config';
import type { KeptCheckIn } from '../kept-check-in';
import { createLogger } from '../log';
import { addDays, computeActivityMetrics, formatPace, toDateKey } from '../science/index';
import type { GoalAssessment } from '../science/predictions';
import type { VdotResolution } from '../science/vdot-resolver';
import type { CoachLLM, CompleteResult } from './anthropic';
import { PROPOSAL_MAX_TOKENS } from './anthropic';
import {
  activityCheckFacts,
  checkDocument,
  contextCheckFacts,
  goalCheckFacts,
  nextCheckFacts,
  planCheckFacts,
} from './check-facts';
import {
  type CheckInHold,
  noteSetsTheDay,
  PAUSED_FOR_NOW,
  suggestionOnHeldDay,
  suggestionWhenIll,
} from './check-in-hold';
import { checkClaudeText } from './checked-text';
import {
  type DanielsPlanResult,
  type ExtraLongRunsDone,
  validateDanielsPlan,
} from './daniels-plan';
import {
  applyProposalToDanielsPlan,
  danielsSlotOffers,
  planUnits,
  rationaleOnly,
} from './daniels-proposal';
import { HEAD_COLD_REASON, NECK_CHECK_NOTE } from './disruptions';
import { EXTRA_LONG_RUNS_PAUSED } from './extra-long-runs';
import {
  enforceNextWorkoutReadiness,
  type PlanGuardrailContext,
  repairPlan,
  validatePlan,
} from './guardrail';
import { keepsToLimit, type TrainingLimit } from './hold-check';
import type { LimitPaces } from './hold-length';
import { formatDanielsPlanFacts, planVdot } from './plan-facts';
import { buildAthletePlan, danielsPlanInputs, planHistoryRuns } from './plan-inputs';
import {
  applyHeatToWorkout,
  buildPlanSkeleton,
  clampBuildWeeks,
  makeSession,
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
import { newPlanOnHeldDays } from './replan';
import {
  classifierWarnings,
  classifyIllness,
  DISCLAIMER,
  describesInjury,
  detectRedFlags,
  INJURY_REST_REASON,
  shouldHalt,
} from './safety';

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

/** When a plan is made: the checkpoints read its first ten characters as the day, so it must be the athlete's. */
function nowIso(deps?: CoachDeps): string {
  return deps?.nowIso ? deps.nowIso() : localOffsetIso();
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
 * Claude's prose as it may be shown, or null when the text Stride wrote itself
 * must stay: the reply was refused, cut off or empty, or too many of its numbers
 * are not in `facts` (#1144). Single sentences with such a number are dropped, unless
 * one of them was a warning: then Stride's own text stays.
 * Logs that it happened, never the text.
 */
function checkedProse(res: CompleteResult, facts: unknown, path: string): string | null {
  if (!res.text || res.refused || res.stopReason === 'max_tokens') return null;
  const checked = checkClaudeText(res.text, facts);
  if (checked.rejected || checked.removed.length > 0) {
    log.debug(
      checked.rejected
        ? 'LLM text replaced: its numbers are not in the facts'
        : 'LLM text trimmed: some numbers are not in the facts',
      { path, sentencesDropped: checked.removed.length },
    );
  }
  return checked.rejected ? null : checked.text;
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
      const facts = checkDocument(
        activityCheckFacts(activity, metrics),
        contextCheckFacts(context),
      );
      explanation = checkedProse(res, facts, 'analyze') ?? explanation;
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

/** What an eased run leaves room for: its own length, at no more than its own pace. */
function easyLimit(run: WorkoutSuggestion): { limit: TrainingLimit; paces: LimitPaces | null } {
  const pace = run.targetPaceSecPerKm;
  return {
    limit: { maxMin: Math.round((run.targetDurationSec ?? 0) / 60) },
    paces: pace ? { unit: '/km', paces: [{ zone: 'E', pace: formatPace(pace) }] } : null,
  };
}

/** Suggest the next workout: deterministic prescription + coaching rationale. */
export async function suggestNextWorkout(params: {
  context: CoachContext;
  profile: AthleteProfile;
  note?: string;
  /** #1279: the hold of the illness the runner told earlier. It applies on top of what `note` says. */
  hold?: CheckInHold | null;
  deps?: CoachDeps;
}): Promise<NextWorkoutResult> {
  const { context, profile, note, hold, deps } = params;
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

  if (hold?.phase === 'stopped') {
    const suggestion = makeSession('rest', 0, 3.0, { rationale: PAUSED_FOR_NOW });
    return { ...suggestion, disclaimer: DISCLAIMER, flags: redFlags.map((f) => f.message) };
  }

  // An injury means no running today, whatever the plan or the model would say.
  if (describesInjury(note)) {
    const suggestion = makeSession('rest', 0, 3.0, { rationale: INJURY_REST_REASON });
    return { ...suggestion, disclaimer: DISCLAIMER, flags: redFlags.map((f) => f.message) };
  }

  // The readiness guardrail backs the planner up: low readiness never yields a
  // hard session, whatever path picked it (RACE-023).
  // RACE-022: the heat adjustment comes last, so it applies to whatever session
  // survived the readiness guardrail (slower paces, or easy-by-effort when too hot).
  const ready = enforceNextWorkoutReadiness(
    proposeNextWorkout(context, profile),
    context.readiness,
  );
  // #1194: an illness in the note limits this run as it limits the plan's day (PLAN-033).
  const illness = classifyIllness(note);
  const ill = illness === 'systemic' || illness === 'above_neck';
  const today = context.today ?? context.generatedAt;
  // #1279: the stricter of the note and a kept answer, whichever way round. For the kept one Stride's own words,
  // and nothing for Claude to argue with.
  if (hold && !noteSetsTheDay(illness, hold, today)) {
    const suggestion = suggestionOnHeldDay(ready, hold, context.heat);
    return { ...suggestion, disclaimer: DISCLAIMER, flags: redFlags.map((f) => f.message) };
  }
  const suggestion = ill
    ? suggestionWhenIll(ready, illness, today, context.heat)
    : applyHeatToWorkout(ready, context.heat);
  // As for an injury: a day of rest needs no model to argue for it.
  if (ill && suggestion.type === 'rest') {
    return { ...suggestion, disclaimer: DISCLAIMER, flags: redFlags.map((f) => f.message) };
  }

  await augmentWithClassifier(redFlags, note, llm, models(deps).classify);

  if (llm) {
    try {
      const res = await llm.complete({
        model: models(deps).chat,
        system: SYSTEM_PROMPT,
        prompt: buildNextPrompt(context, suggestion.title, ill ? HEAD_COLD_REASON : undefined),
        path: 'next',
      });
      const facts = nextCheckFacts(suggestion, context, ill ? HEAD_COLD_REASON : undefined);
      const text = checkedProse(res, facts, 'next');
      // #1195: an illness limits the words too, not only the session.
      const { limit, paces } = easyLimit(suggestion);
      if (text !== null && (!ill || keepsToLimit(res.text, limit, paces))) {
        // Claude's words come after the limit and when to see a clinician, never instead of them.
        suggestion.rationale = ill ? `${HEAD_COLD_REASON} ${NECK_CHECK_NOTE} ${text}` : text;
      } else if (text !== null) {
        log.debug('LLM text replaced: it may go beyond the limit on an ill day', {
          path: 'next',
          maxMin: limit.maxMin,
        });
      }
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
 * Generate a periodized plan (PLAN-026: with the Daniels builder).
 *
 * - The plan is `buildDanielsPlan`: Daniels phases (or the marathon 2Q
 *   programme), structured steps and the athlete's VDOT on every session,
 *   `methodology: 'daniels'`. Its inputs come from {@link danielsPlanInputs}:
 *   the resolved current VDOT (`currentVdot`, else the profile and the
 *   training estimate, else the threshold speed), the last 4 weeks of running
 *   (`activities`, else the context's recent activities) and the goal's
 *   availability (`goal.preferences`, PLAN-021). The goal time (PLAN-025) sets
 *   the marathon's goal VDOT and the race-day pace.
 * - LLM present (race plans): the model's STRUCTURAL proposal is materialized
 *   through the Daniels plan's slots ({@link applyProposalToDanielsPlan}): it
 *   lends its rationale to the sessions whose kind it agrees with and never
 *   changes a slot or a number (re-validated; dropped if it ever fails).
 * - `kind: 'build'` (MVP-026): a no-race Daniels fitness block of 4-16 weeks
 *   (clamped): phases I, II and III-lite, no taper and no race.
 * - The deprecated `buildPlanSkeleton` is only a fallback, if the builder
 *   ever throws (it is not expected to: see `plan-cutover.guardrail.test.ts`).
 *
 * The seed (MVP-025) is still returned as `seed` when the context has one.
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
  /**
   * PLAN-026: the athlete's activities (weekly km and the single-run spike
   * baseline). Default: the context's recent activities.
   */
  activities?: readonly Activity[];
  /** PLAN-026: the resolved current VDOT (`resolveCurrentVdot`, PLAN-003). */
  currentVdot?: Pick<VdotResolution, 'vdot' | 'source'> | null;
  /**
   * #1219: reads the day up to which no longer long run may come, from the plan
   * this one replaces (`loadLongRunsWait`). Only asked for a race plan that wants
   * them, and after the note was screened: a STOP never waits for the old plan.
   */
  longRunsWait?: () => Promise<string | undefined>;
  /** #1219: the longer long runs of the plan this one replaces (`loadLongRunsReplaced`), for every kind of plan. */
  longRunsReplaced?: () => Promise<ExtraLongRunsDone | undefined>;
  /**
   * #1279: the illness the runner told in a note, as it holds today. While it stops
   * training no plan is made; else no day it holds gets more running than in the plan
   * this one replaces (`replaces`), or anything hard. Claude is not asked then.
   */
  kept?: Pick<KeptCheckIn, 'hold' | 'stopped' | 'held' | 'easedUntil'>;
  /** The saved plan this one replaces, read only while `kept` holds days. */
  replaces?: () => Promise<TrainingPlan | null>;
  /**
   * PLAN-027: the goal time rated against current fitness (`planGoalAssessment`).
   * Only narrated: the LLM sees it among the Daniels facts. Never changes the plan.
   */
  goalAssessment?: GoalAssessment | null;
}): Promise<PlanResult> {
  const { profile, goal, startDate, context, note, kept } = params;
  const deps = kept?.hold ? { ...params.deps, llm: null } : params.deps;
  const kind: PlanKind = params.kind ?? 'race';
  const weeks = kind === 'build' ? clampBuildWeeks(params.weeks) : params.weeks;
  const createdAt = nowIso(deps);
  const planId =
    kind === 'build' ? `plan-${startDate}-${weeks}w-build` : `plan-${startDate}-${weeks}w`;
  // MVP-025: what the athlete has actually run lately (absent with fewer than
  // 3 runs in the last 4 weeks, or without a context).
  const seed = context?.fitnessSeed;

  const flags = detectRedFlags({
    text: note,
    profile,
    tsb: context?.fitness?.tsb,
    acwrFlag: context?.acwr?.flag,
  });

  // Safety halt: a STOP flag (e.g. chest pain) must NOT yield a training plan.
  // Return a safe, all-rest single week whose summary carries the referral
  // message — consistent with `analyzeWorkout`/`suggestNextWorkout`. The model
  // is never consulted on a halt. `halted` tells callers not to store it.
  if (shouldHalt(flags) || kept?.stopped) {
    const start = toDateKey(startDate);
    const stopMessage = flags.find((f) => f.severity === 'stop')?.message ?? PAUSED_FOR_NOW;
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
          focus: shouldHalt(flags)
            ? 'Rest and seek medical guidance before resuming training.'
            : PAUSED_FOR_NOW,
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
      halted: true,
    };
  }

  // PLAN-026: the Daniels builder's inputs, read relative to the reference day.
  const asOf = context?.generatedAt ?? startDate;
  const inputs = danielsPlanInputs({
    profile,
    runs: params.activities
      ? planHistoryRuns(params.activities)
      : (context?.recentActivities ?? []).map((a) => ({
          date: a.date,
          distanceM: a.distanceKm * 1000,
          sportType: a.sportType,
        })),
    asOf,
    currentVdot: params.currentVdot,
    trainingVdot: seed?.vdot ?? null,
  });
  // GOAL §7: the CTL ramp cap applies on top of the builder's own guardrails
  // when we know current fitness (else the cold-start TSS ramp); the builder
  // validates and repairs with it.
  const athleteContext: PlanGuardrailContext = {
    ...(context?.fitness ? { seedCtl: context.fitness.ctl, seedAtl: context.fitness.atl } : {}),
    experienceLevel: profile.experienceLevel,
  };
  const longRunsNotUntil =
    kind === 'race' && goal.preferences?.extraLongRuns ? await params.longRunsWait?.() : undefined;
  const longRunsReplaced = await params.longRunsReplaced?.();
  let daniels: DanielsPlanResult | undefined;
  try {
    const built = buildAthletePlan(inputs, {
      goal,
      startDate,
      weeks,
      asOf: createdAt,
      planId,
      athleteContext,
      ...(kind === 'build' ? { kind } : {}),
      ...(longRunsNotUntil ? { extraLongRunsNotUntil: longRunsNotUntil } : {}),
      ...(longRunsReplaced ? { extraLongRunsDone: longRunsReplaced } : {}),
    });
    daniels = built.result;
    if (built.baseline !== 'recent-runs') {
      log.debug('Daniels plan built with a coarser spike baseline', { baseline: built.baseline });
    }
  } catch (err) {
    log.warn('Daniels builder failed; falling back to the legacy skeleton', {
      err: String(err),
    });
  }

  // The legacy fallback (never expected): the skeleton under the same ramp cap.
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
      athleteContext,
    );

  const llm = deps?.llm;
  let result: { plan: TrainingPlan; validation: PlanValidation } | undefined;

  // Structured proposal -> Daniels slots -> validate -> keep or drop; runs ONLY
  // when an LLM is present (and no STOP flag). The no-key path never enters here.
  // PLAN-027: the prompt carries the Daniels facts (phases, step text, paces,
  // cap usage, goal assessment) and the library ids code offers per quality
  // slot; a chosen id is rebuilt by code, never by the model.
  if (daniels && llm && context && kind === 'race') {
    try {
      const offers = danielsSlotOffers(daniels.plan);
      const facts = formatDanielsPlanFacts(daniels.plan, {
        offers,
        goalAssessment: params.goalAssessment,
      });
      const proposal = await llm.parse(
        {
          model: models(deps).plan,
          system: SYSTEM_PROMPT,
          prompt: buildPlanProposalPrompt(context, weeks, goal, facts),
          maxTokens: PROPOSAL_MAX_TOKENS,
          path: 'plan-proposal',
        },
        LlmPlanProposal,
      );
      if (!proposal.refused && proposal.value && proposal.value.weeks.length > 0) {
        // The slot choices first; if they ever fail validation, the rationale
        // alone (PLAN-026); if that fails too, the builder's plan.
        for (const p of [proposal.value, rationaleOnly(proposal.value)]) {
          const overlaid = applyProposalToDanielsPlan(daniels.plan, p, offers);
          const validation = validateDanielsPlan(overlaid, daniels.guardrailContext);
          if (validation.valid) {
            result = { plan: overlaid, validation };
            break;
          }
        }
      }
    } catch (err) {
      logLlmFailure('LLM structured plan failed; keeping the Daniels plan', err);
    }
  }
  if (!result && daniels) result = { plan: daniels.plan, validation: daniels.validation };

  if (!result) result = skeleton();

  // #1279: the days an illness told in a note still holds.
  let extraLongRuns = daniels?.extraLongRuns;
  if (kept?.held.length) {
    const eased = newPlanOnHeldDays(
      result.plan,
      (await params.replaces?.()) ?? null,
      {
        asOf,
        runs: params.activities ? planHistoryRuns(params.activities) : [],
        held: kept.held,
        ...(kept.easedUntil ? { easedUntil: kept.easedUntil } : {}),
      },
      daniels?.guardrailContext ?? athleteContext,
    );
    if (eased.validation) {
      const { repaired } = result.validation;
      result = { plan: eased.plan, validation: { ...eased.validation, repaired } };
    }
    if (extraLongRuns?.on && !result.plan.weeks.some((w) => w.extraLongRun)) {
      extraLongRuns = {
        on: false,
        refusal: 'paused',
        reason: eased.reasons[0] ?? EXTRA_LONG_RUNS_PAUSED,
      };
    }
  }

  // Prose summary enrichment (skip on halt). Additive; never changes numbers.
  if (!shouldHalt(flags) && llm && context) {
    try {
      const res = await llm.complete({
        model: models(deps).plan,
        system: SYSTEM_PROMPT,
        prompt: buildPlanSummaryPrompt(
          result.plan,
          context,
          formatDanielsPlanFacts(result.plan, { goalAssessment: params.goalAssessment }) ||
            undefined,
        ),
        path: 'plan-summary',
      });
      const facts = checkDocument(
        planCheckFacts(result.plan, {
          vdot: planVdot(result.plan),
          units: planUnits(result.plan),
          goalAssessment: params.goalAssessment,
        }),
        contextCheckFacts(context),
        goalCheckFacts(goal),
      );
      const summary = checkedProse(res, facts, 'plan-summary');
      if (summary !== null) {
        result = { plan: { ...result.plan, summary }, validation: result.validation };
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
    ...(extraLongRuns ? { extraLongRuns } : {}),
  };
}
