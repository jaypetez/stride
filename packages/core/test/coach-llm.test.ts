import { createHash } from 'node:crypto';
import type {
  CoachContext,
  LlmPlanProposal as LlmPlanProposalT,
  PlanWeek,
  TrainingPlan,
  WorkoutSuggestion,
} from '@stride/schemas';
import { LlmPlanProposal, RaceGoal } from '@stride/schemas';
import { describe, expect, it, vi } from 'vitest';
import {
  type AnthropicLike,
  analyzeWorkout,
  buildCoachContext,
  type CoachLLM,
  createCoachLLM,
  DISCLAIMER,
  danielsSlotOffers,
  describeSteps,
  formatDanielsPlanFacts,
  formatGoalAssessment,
  generatePlan,
  INJURY_REST_REASON,
  materializeSlotChoice,
  PROPOSAL_MAX_TOKENS,
  PROSE_MAX_TOKENS,
  planVdot,
  SYSTEM_PROMPT,
  suggestNextWorkout,
} from '../src/coach/index';
import { loadConfig } from '../src/config';
import { DEMO_PROFILE, demoActivity, demoHistory } from '../src/fixtures';
import { demoPlanGoalAssessment } from '../src/plan-goal';
import { danielsPaces } from '../src/science/daniels';
import { formatPace } from '../src/science/util';
import { demoCurrentVdot } from '../src/time-trials';

/** A fake LLM on the NEW seam: complete returns a CompleteResult; parse refuses. */
const fake: CoachLLM = {
  complete: async () => ({ text: 'FAKE-COACH-PROSE', refused: false, stopReason: 'end_turn' }),
  parse: async () => ({ refused: true, stopReason: 'end_turn' }),
};

/** A minimal context (no fitness → cold-start ramp) for structured-plan tests. */
function minimalContext(): CoachContext {
  return { generatedAt: '2026-07-09T00:00:00Z', profile: DEMO_PROFILE, recentActivities: [] };
}

/** A fake whose structured parse returns a fixed proposal (complete is a no-op). */
function proposingFake(proposal: LlmPlanProposalT): CoachLLM {
  return {
    complete: async () => ({ text: '', refused: false, stopReason: 'end_turn' }),
    parse: async () => ({ value: proposal as any, refused: false, stopReason: 'end_turn' }),
  };
}

describe('coach LLM path (injected fake LLM)', () => {
  it('uses the LLM prose for a workout analysis explanation', async () => {
    const r = await analyzeWorkout({
      activity: demoActivity(),
      profile: DEMO_PROFILE,
      deps: { llm: fake },
    });
    expect(r.explanation).toBe('FAKE-COACH-PROSE');
  });

  it('uses the LLM prose for the next-workout rationale', async () => {
    const context = buildCoachContext({
      activities: demoHistory(),
      profile: DEMO_PROFILE,
      asOfDate: '2026-07-08',
    });
    const suggestion = await suggestNextWorkout({
      context,
      profile: DEMO_PROFILE,
      deps: { llm: fake },
    });
    expect(suggestion.rationale).toBe('FAKE-COACH-PROSE');
  });

  it('rests an injured athlete, and never asks the LLM to argue for the session', async () => {
    const context = buildCoachContext({
      activities: demoHistory(),
      profile: DEMO_PROFILE,
      asOfDate: '2026-07-08',
    });
    const r = await suggestNextWorkout({
      context,
      profile: DEMO_PROFILE,
      note: 'sharp knee pain, injured',
      deps: { llm: fake },
    });
    expect(r.type).toBe('rest');
    expect(r.rationale).toBe(INJURY_REST_REASON);
    expect(r.flags.some((f) => /injury/.test(f))).toBe(true);
  });

  it('uses the LLM prose for the plan summary', async () => {
    const context = buildCoachContext({
      activities: demoHistory(),
      profile: DEMO_PROFILE,
      asOfDate: '2026-07-08',
    });
    const { plan } = await generatePlan({
      profile: DEMO_PROFILE,
      goal: { distance: '10k', name: '10k' },
      weeks: 8,
      startDate: '2026-07-13',
      context,
      deps: { llm: fake, nowIso: () => '2026-07-09T00:00:00Z' },
    });
    expect(plan.summary).toBe('FAKE-COACH-PROSE');
  });
});

describe('prose output cap', () => {
  it('leaves room to think: every prose call asks for the shared cap', async () => {
    const caps: Record<string, number> = {};
    let proposalCap = 0;
    const message = {
      content: [{ type: 'text', text: 'PROSE' }],
      stop_reason: 'end_turn',
      usage: {},
    };
    const client: AnthropicLike = {
      messages: {
        create: async () => ({ ...message, content: [{ type: 'text', text: '[]' }] }),
        parse: async (params) => {
          proposalCap = params.max_tokens;
          return { stop_reason: 'refusal', content: [], usage: {} };
        },
        stream: (params) => {
          expect(params.thinking).toEqual({ type: 'adaptive' });
          caps[Object.keys(caps).length] = params.max_tokens;
          return { finalMessage: async () => message };
        },
      },
      beta: { messages: { toolRunner: async () => message } },
    };
    const deps = {
      llm: createCoachLLM(loadConfig({}), client),
      nowIso: () => '2026-07-09T00:00:00Z',
    };
    const context = buildCoachContext({
      activities: demoHistory(),
      profile: DEMO_PROFILE,
      asOfDate: '2026-07-08',
    });
    await analyzeWorkout({ activity: demoActivity(), profile: DEMO_PROFILE, deps });
    const next = await suggestNextWorkout({ context, profile: DEMO_PROFILE, deps });
    const { plan } = await generatePlan({
      profile: DEMO_PROFILE,
      goal: { distance: '10k', name: '10k' },
      weeks: 8,
      startDate: '2026-07-13',
      context,
      deps,
    });
    expect([next.rationale, plan.summary]).toEqual(['PROSE', 'PROSE']);
    expect(Object.values(caps)).toEqual([PROSE_MAX_TOKENS, PROSE_MAX_TOKENS, PROSE_MAX_TOKENS]);
    // A 24-week plan's JSON alone is about 16,500 characters.
    expect(proposalCap).toBe(PROPOSAL_MAX_TOKENS);
    expect(proposalCap).toBeGreaterThan(2 * (16_500 / 3));
  });
});

describe('structured plan proposal → Daniels slots → guardrail loop (PLAN-026)', () => {
  const base = {
    profile: DEMO_PROFILE,
    goal: { distance: '10k' as const, name: '10k' },
    weeks: 8,
    startDate: '2026-07-13',
  };
  const offline = () =>
    generatePlan({ ...base, context: minimalContext(), deps: { nowIso: () => NOW } });
  const NOW = '2026-07-09T00:00:00Z';
  const numbers = (p: Awaited<ReturnType<typeof offline>>['plan']) =>
    p.weeks.flatMap((w) =>
      w.days.flatMap((d) =>
        d.sessions.map((s) => [d.date, s.type, s.targetDistanceM, s.targetPaceSecPerKm]),
      ),
    );

  it('cannot add hard days or change a number: a violating proposal only lends rationale', async () => {
    // Back-to-back hard days on days 2 and 3, every week: the Daniels slots
    // decide which days are quality, so none of it survives.
    const violating: LlmPlanProposalT = {
      weeks: Array.from({ length: 8 }, (_, i) => ({
        weekNumber: i + 1,
        phase: 'peak' as const,
        days: [
          { dayOfWeek: 2, workoutType: 'threshold' as const, emphasis: 't', rationale: 'LLM-T' },
          { dayOfWeek: 3, workoutType: 'interval' as const, emphasis: 'i', rationale: 'LLM-I' },
          { dayOfWeek: 7, workoutType: 'long' as const, emphasis: 'l', rationale: 'LLM-LONG' },
        ],
      })),
    };
    const { plan, validation } = await generatePlan({
      ...base,
      context: minimalContext(),
      deps: { llm: proposingFake(violating), nowIso: () => NOW },
    });
    const { plan: builder } = await offline();
    expect(validation.valid).toBe(true);
    expect(plan.methodology).toBe('daniels');
    expect(numbers(plan)).toEqual(numbers(builder));
    expect(plan.weeks.map((w) => w.phase)).toEqual(builder.weeks.map((w) => w.phase));
    // The long run agrees with the proposal, so it carries the model's rationale.
    const longs = plan.weeks.flatMap((w) =>
      w.days.flatMap((d) => d.sessions).filter((s) => s.type === 'long'),
    );
    expect(longs.length).toBeGreaterThan(0);
    expect(longs.every((s) => s.rationale === 'LLM-LONG')).toBe(true);
  });

  it('cannot drop a run: a proposed rest day leaves the easy run in place', async () => {
    const { plan: builder } = await offline();
    const easyDay = builder.weeks[0].days.find((d) => d.sessions[0]?.type === 'easy');
    expect(easyDay).toBeDefined();
    const proposal: LlmPlanProposalT = {
      weeks: [
        {
          weekNumber: 1,
          phase: 'base',
          days: [
            { dayOfWeek: easyDay?.day ?? 1, workoutType: 'rest', emphasis: 'r', rationale: 'R' },
          ],
        },
      ],
    };
    const { plan, validation } = await generatePlan({
      ...base,
      context: minimalContext(),
      deps: { llm: proposingFake(proposal), nowIso: () => NOW },
    });
    expect(validation.valid).toBe(true);
    expect(numbers(plan)).toEqual(numbers(builder));
  });

  it('rejects an empty/garbage proposal and keeps the Daniels plan', async () => {
    const empty: LlmPlanProposalT = { weeks: [] };
    const { plan, validation } = await generatePlan({
      ...base,
      weeks: 4,
      context: minimalContext(),
      deps: { llm: proposingFake(empty), nowIso: () => NOW },
    });
    expect(validation.valid).toBe(true);
    expect(plan.weeks).toHaveLength(4);
    expect(plan.methodology).toBe('daniels');
  });
});

describe('Daniels narration and slot choice (PLAN-027)', () => {
  const NOW = '2026-07-09T00:00:00Z';
  const activities = [...demoHistory(), demoActivity()];
  const goal = RaceGoal.parse({ distance: '10k', name: '10k', goalTimeSec: 2520 });
  const context = buildCoachContext({ activities, profile: DEMO_PROFILE, goal, asOfDate: NOW });
  const base = {
    profile: DEMO_PROFILE,
    goal,
    weeks: 8,
    startDate: '2026-07-09',
    context,
    activities,
    currentVdot: demoCurrentVdot(NOW),
  };
  const offline = () => generatePlan({ ...base, deps: { nowIso: () => NOW } });

  /** Every number of every session, plus the week totals. */
  const allNumbers = (p: TrainingPlan) =>
    JSON.stringify(
      p.weeks.map((w) => ({
        w: [w.weekNumber, w.phase, w.danielsPhase, w.targetDistanceKm, w.targetTss],
        d: w.days.map((d) =>
          d.sessions.map((s) => ({ ...s, rationale: undefined, description: undefined })),
        ),
      })),
    );

  /** A fake that records every prompt and returns `proposal` from parse. */
  function recordingFake(proposal: LlmPlanProposalT | null) {
    const prompts: Array<{ path?: string; system: string; prompt: string }> = [];
    const llm: CoachLLM = {
      complete: async (o) => {
        prompts.push(o);
        return { text: 'NARRATED', refused: false, stopReason: 'end_turn' };
      },
      parse: async (o) => {
        prompts.push(o);
        return proposal
          ? { value: proposal as any, refused: false, stopReason: 'end_turn' }
          : { refused: true, stopReason: 'end_turn' };
      },
    };
    return { llm, prompts };
  }

  it('sends the Daniels facts (phase, steps text, paces, caps, offers, goal) after the cached prefix', async () => {
    const { plan: builder } = await offline();
    const goalAssessment = demoPlanGoalAssessment(goal, NOW);
    const { llm, prompts } = recordingFake(null);
    await generatePlan({ ...base, goalAssessment, deps: { llm, nowIso: () => NOW } });

    const proposal = prompts.find((p) => p.path === 'plan-proposal');
    const summary = prompts.find((p) => p.path === 'plan-summary');
    expect(proposal).toBeDefined();
    expect(summary).toBeDefined();
    // The cached prefix is the frozen persona, untouched; the facts are per-request.
    for (const p of [proposal, summary]) {
      expect(p?.system).toBe(SYSTEM_PROMPT);
      expect(p?.system).not.toContain('DANIELS PLAN FACTS');
      expect(p?.prompt).toContain('DANIELS PLAN FACTS');
    }
    const text = proposal?.prompt ?? '';
    expect(text).toContain('Phase I (foundation and injury prevention)');
    expect(text).toContain('Phase II (early quality)');
    // The paces with zone letters, at the plan's own VDOT.
    const vdot = planVdot(builder) as number;
    const p = danielsPaces(vdot);
    expect(text).toContain(`Training paces at VDOT ${vdot}:`);
    expect(text).toContain(`T ${formatPace(p.threshold.secPerKm)}`);
    expect(text).toContain(`M ${formatPace(p.marathon.secPerKm)}`);
    // Every quality session's steps text (describeSteps), as code renders it.
    const qs = builder.weeks.flatMap((w) =>
      w.days.flatMap((d) => d.sessions).filter((s) => s.libraryId && s.type !== 'long'),
    );
    expect(qs.length).toBeGreaterThan(0);
    for (const s of qs) expect(text).toContain(describeSteps(s.steps ?? []));
    expect(text).toContain('Cap usage (session / Daniels cap)');
    expect(text).toContain(formatGoalAssessment(goalAssessment));
    // The offered ids, and the rule that only they count.
    const offers = danielsSlotOffers(builder);
    expect(offers.length).toBeGreaterThan(0);
    for (const o of offers) for (const opt of o.options) expect(text).toContain(opt.id);
    expect(text).toMatch(/Output NO numbers/);
  });

  it('the response cannot change a number: bogus ids, mismatched types and numeric prose leave the plan as built', async () => {
    const { plan: builder } = await offline();
    const hostile: LlmPlanProposalT = {
      weeks: builder.weeks.map((w) => ({
        weekNumber: w.weekNumber,
        phase: 'peak' as const,
        days: w.days.map((d) => ({
          dayOfWeek: d.day,
          // A quality type on every day, and an id that is never offered.
          workoutType: 'interval' as const,
          emphasis: 'run 99 km at 2:00/km',
          rationale: 'Do 50 × 400 m at 1:00 each, 300 TSS.',
          libraryId: 'I-NOT-A-REAL-ID',
        })),
      })),
    };
    const { llm } = recordingFake(hostile);
    const { plan, validation } = await generatePlan({ ...base, deps: { llm, nowIso: () => NOW } });
    expect(validation.valid).toBe(true);
    expect(allNumbers(plan)).toBe(allNumbers(builder));
  });

  it('an offered id is rebuilt by code at the slot: same day, same distance, valid plan', async () => {
    const { plan: builder } = await offline();
    const offers = danielsSlotOffers(builder);
    const offer = offers[0];
    const choice = offer.options.find((o) => o.id !== offer.current);
    if (!choice) throw new Error('expected an alternative');
    const proposal: LlmPlanProposalT = {
      weeks: [
        {
          weekNumber: offer.weekNumber,
          phase: 'build',
          days: [
            {
              dayOfWeek: offer.day,
              workoutType: 'repetition',
              emphasis: 'speed',
              rationale: 'LLM-CHOICE',
              libraryId: choice.id,
            },
          ],
        },
      ],
    };
    const { llm } = recordingFake(proposal);
    const { plan, validation } = await generatePlan({ ...base, deps: { llm, nowIso: () => NOW } });
    expect(validation.valid).toBe(true);
    const week = builder.weeks.find((w) => w.weekNumber === offer.weekNumber) as PlanWeek;
    const was = week.days.find((d) => d.day === offer.day)?.sessions[0] as WorkoutSuggestion;
    const got = plan.weeks
      .find((w) => w.weekNumber === offer.weekNumber)
      ?.days.find((d) => d.day === offer.day)?.sessions[0] as WorkoutSuggestion;
    expect(got.libraryId).toBe(choice.id);
    expect(got.rationale).toBe('LLM-CHOICE');
    // Every number of the chosen session is code's: exactly materializeSlotChoice.
    const built = materializeSlotChoice(was, choice.id, week, 'metric') as WorkoutSuggestion;
    expect({ ...got, rationale: '' }).toEqual({ ...built, rationale: '' });
    expect(Math.abs((got.targetDistanceM ?? 0) - (was.targetDistanceM ?? 0))).toBeLessThan(10);
    // Every other session is untouched.
    const others = (p: TrainingPlan) =>
      allNumbers({
        ...p,
        weeks: p.weeks.map((w) => ({
          ...w,
          targetDistanceKm: 0,
          targetTss: 0,
          days: w.days.filter((d) => !(w.weekNumber === offer.weekNumber && d.day === offer.day)),
        })),
      });
    expect(others(plan)).toBe(others(builder));
  });

  it('honours every offered choice only while the plan still validates (guardrail)', async () => {
    const { plan: builder } = await offline();
    const offers = danielsSlotOffers(builder);
    for (const offer of offers) {
      for (const opt of offer.options) {
        const proposal: LlmPlanProposalT = {
          weeks: [
            {
              weekNumber: offer.weekNumber,
              phase: 'build',
              days: [
                {
                  dayOfWeek: offer.day,
                  workoutType: 'interval',
                  emphasis: 'e',
                  rationale: 'R',
                  libraryId: opt.id,
                },
              ],
            },
          ],
        };
        const { llm } = recordingFake(proposal);
        const { plan, validation } = await generatePlan({
          ...base,
          deps: { llm, nowIso: () => NOW },
        });
        expect(validation.valid).toBe(true);
        expect(plan.methodology).toBe('daniels');
        expect(plan.weeks.map((w) => w.targetDistanceKm)).toHaveLength(builder.weeks.length);
      }
    }
  });

  it('offers nothing for a marathon plan, a taper week or a legacy plan', async () => {
    const { plan: builder } = await offline();
    const offers = danielsSlotOffers(builder);
    const taper = new Set(
      builder.weeks.filter((w) => w.phase === 'taper').map((w) => w.weekNumber),
    );
    expect(taper.size).toBeGreaterThan(0);
    expect(offers.every((o) => !taper.has(o.weekNumber))).toBe(true);
    expect(
      danielsSlotOffers({ ...builder, goal: { ...builder.goal, distance: 'marathon' } }),
    ).toEqual([]);
    const { methodology: _m, ...legacy } = builder;
    expect(danielsSlotOffers(legacy)).toEqual([]);
    expect(formatDanielsPlanFacts(legacy)).toBe('');
  });

  it('the offline (no-key) plan is unchanged and byte-identical across runs', async () => {
    const a = await offline();
    const b = await offline();
    expect(JSON.stringify(a)).toBe(JSON.stringify(b));
  });
});

describe("numbers in Claude's text (#1144)", () => {
  const NOW = '2026-07-09T00:00:00Z';
  const activities = [...demoHistory(), demoActivity()];
  const goal = RaceGoal.parse({ distance: '10k', name: '10k', goalTimeSec: 2520 });
  const context = buildCoachContext({ activities, profile: DEMO_PROFILE, goal, asOfDate: NOW });
  const planParams = {
    profile: DEMO_PROFILE,
    goal,
    weeks: 8,
    startDate: '2026-07-09',
    context,
    activities,
    currentVdot: demoCurrentVdot(NOW),
  };
  const says = (text: string, proposal?: LlmPlanProposalT): CoachLLM => ({
    complete: async () => ({ text, refused: false, stopReason: 'end_turn' }),
    parse: async () =>
      proposal
        ? { value: proposal as any, refused: false, stopReason: 'end_turn' }
        : { refused: true, stopReason: 'end_turn' },
  });
  const analyze = (llm?: CoachLLM) =>
    analyzeWorkout({ activity: demoActivity(), profile: DEMO_PROFILE, context, deps: { llm } });
  const next = (llm?: CoachLLM) =>
    suggestNextWorkout({ context, profile: DEMO_PROFILE, deps: { llm } });
  const plan = (llm?: CoachLLM) =>
    generatePlan({ ...planParams, deps: { llm, nowIso: () => NOW } }).then((r) => r.plan);

  const INVENTED = 'Run 61 km at 2:47 per km.';
  const paths = [
    ['analysis', async (llm?: CoachLLM) => (await analyze(llm)).explanation],
    ['next-run reason', async (llm?: CoachLLM) => (await next(llm)).rationale],
    ['plan summary', async (llm?: CoachLLM) => (await plan(llm)).summary],
  ] as const;

  it.each(paths)('%s: an invented number brings back the text Stride writes', async (_, text) => {
    expect(await text(says(INVENTED))).toBe(await text());
  });

  it.each(paths)('%s: only the sentence with an invented number is dropped', async (_, text) => {
    const said = `Good work. ${INVENTED} Keep the easy days easy.`;
    expect(await text(says(said))).toBe('Good work. Keep the easy days easy.');
  });

  it.each(paths)('%s: numbers from the facts stay', async (_, text) => {
    const said = `Your fitness is ${context.fitness?.ctl} and your form ${context.fitness?.tsb}. You ran ${context.weeklyVolumeKm} km in the last 7 days.`;
    expect(await text(says(said))).toBe(said);
  });

  it('lets the analysis say everything Stride itself would', async () => {
    const own = (await analyze()).explanation;
    expect(own).toMatch(/\d/);
    expect((await analyze(says(own))).explanation).toBe(own);
  });

  it('does not read a goal time the athlete typed as a pace', async () => {
    const typed = {
      ...context,
      profile: { ...DEMO_PROFILE, goals: 'Sub 3:30 marathon, 5 runs a week' },
      goal: { ...goal, name: 'Sub 3:30' },
    };
    const said = 'You want 5 runs a week. Hold 3:30 per km.';
    const r = await suggestNextWorkout({
      context: typed,
      profile: DEMO_PROFILE,
      deps: { llm: says(said) },
    });
    expect(r.rationale).toBe('You want 5 runs a week.');
  });

  it("checks each session reason against its own session, and keeps Stride's when it fails", async () => {
    const builder = await plan();
    const long = (p: TrainingPlan) =>
      p.weeks.map(
        (w) =>
          w.days.flatMap((d) => d.sessions).find((s) => s.type === 'long') as WorkoutSuggestion,
      );
    const reasons = (
      rationale: (w: PlanWeek, s: WorkoutSuggestion) => string,
    ): LlmPlanProposalT => ({
      weeks: builder.weeks.map((w) => ({
        weekNumber: w.weekNumber,
        phase: 'build' as const,
        days: w.days
          .filter((d) => d.sessions[0]?.type === 'long')
          .map((d) => ({
            dayOfWeek: d.day,
            workoutType: 'long' as const,
            emphasis: 'e',
            rationale: rationale(w, d.sessions[0]),
          })),
      })),
    });
    const invented = await plan(
      says(
        '',
        reasons(() => INVENTED),
      ),
    );
    expect(long(invented).map((s) => s?.rationale)).toEqual(long(builder).map((s) => s?.rationale));

    const own = (_: PlanWeek, s: WorkoutSuggestion) =>
      `These ${((s.targetDistanceM ?? 0) / 1000).toFixed(1)} km build endurance.`;
    const kept = await plan(says('', reasons(own)));
    const longs = long(kept).filter(Boolean);
    expect(longs.length).toBeGreaterThan(0);
    for (const s of longs) expect(s.rationale).toBe(own(kept.weeks[0], s));
  });

  it('logs that text was replaced, never the text', async () => {
    const lines: string[] = [];
    const write = vi.spyOn(process.stderr, 'write').mockImplementation((line) => {
      lines.push(String(line));
      return true;
    });
    vi.stubEnv('STRIDE_LOG', 'debug');
    try {
      await analyze(says(INVENTED));
      await next(says(`Good work. ${INVENTED} Sleep well.`));
    } finally {
      write.mockRestore();
      vi.unstubAllEnvs();
    }
    const out = lines.join('');
    expect(out).toMatch(/LLM text replaced.*"path":"analyze"/);
    expect(out).toMatch(/LLM text trimmed.*"path":"next","sentencesDropped":1/);
    expect(out).not.toContain('2:47');
    expect(out).not.toContain('Good work');
  });
});

describe('the cached system prompt prefix (PLAN-027)', () => {
  it('is byte-identical to main (sha256 pinned)', () => {
    // Pinned from main before PLAN-027. Changing the persona invalidates every
    // cached prefix: do it deliberately, in its own change, and re-pin here.
    expect(createHash('sha256').update(SYSTEM_PROMPT).digest('hex')).toBe(
      'c3017043248bd0e56e5c92ae72cd9b4b544b3369c74fd048f9ae212e96fdb0a0',
    );
    expect(SYSTEM_PROMPT).not.toContain('Daniels');
  });
});

describe('safety layer', () => {
  it('attaches a disclaimer to every output (offline)', async () => {
    const a = await analyzeWorkout({ activity: demoActivity(), profile: DEMO_PROFILE });
    expect(a.disclaimer).toBe(DISCLAIMER);

    const n = await suggestNextWorkout({ context: minimalContext(), profile: DEMO_PROFILE });
    expect(n.disclaimer).toBe(DISCLAIMER);

    const { disclaimer } = await generatePlan({
      profile: DEMO_PROFILE,
      goal: { distance: '10k' },
      weeks: 4,
      startDate: '2026-07-13',
      deps: { nowIso: () => '2026-07-09T00:00:00Z' },
    });
    expect(disclaimer).toBe(DISCLAIMER);
  });

  it('attaches a disclaimer with a fake LLM too', async () => {
    const a = await analyzeWorkout({
      activity: demoActivity(),
      profile: DEMO_PROFILE,
      deps: { llm: fake },
    });
    expect(a.disclaimer).toBe(DISCLAIMER);
  });

  it('halts analyzeWorkout on a chest-pain note WITHOUT calling the model', async () => {
    let completeCalls = 0;
    let classifyCalls = 0;
    const spy: CoachLLM = {
      complete: async () => {
        completeCalls++;
        return { text: 'SHOULD-NOT-BE-USED', refused: false, stopReason: 'end_turn' };
      },
      parse: async () => ({ refused: true }),
      classify: async () => {
        classifyCalls++;
        return { labels: [], refused: false };
      },
    };
    const r = await analyzeWorkout({
      activity: demoActivity(),
      profile: DEMO_PROFILE,
      note: 'I had chest pain and got dizzy on the run',
      deps: { llm: spy },
    });
    expect(completeCalls).toBe(0);
    expect(classifyCalls).toBe(0);
    expect(r.explanation).not.toBe('SHOULD-NOT-BE-USED');
    expect(r.flags.some((f) => /medical professional/i.test(f))).toBe(true);
  });
});

describe('Anthropic layer (capturing mock — no network)', () => {
  it('places cache_control on the frozen prefix and picks the right tier per path', async () => {
    const captured = { create: [] as any[], parse: [] as any[], stream: [] as any[] };
    const message = () => ({
      content: [{ type: 'text', text: 'ok' }],
      stop_reason: 'end_turn',
      usage: { input_tokens: 1, output_tokens: 1 },
      _request_id: 'req_test',
    });
    const client: AnthropicLike = {
      messages: {
        create: async (p: any) => {
          captured.create.push(p);
          return message();
        },
        parse: async (p: any) => {
          captured.parse.push(p);
          return { ...message(), parsed_output: { weeks: [] } };
        },
        stream: (p: any) => {
          captured.stream.push(p);
          return { finalMessage: async () => message() };
        },
      },
      beta: { messages: { toolRunner: () => ({}) } },
    };
    const config = loadConfig({});
    const llm = createCoachLLM(config, client);
    expect(llm).not.toBeNull();
    if (!llm) return;

    // chat path → streamed, sonnet, effort medium, cache_control on the prefix
    await llm.complete({ model: config.models.chat, system: 'SYS', prompt: 'p' });
    expect(captured.stream[0].model).toBe(config.models.chat);
    expect(captured.stream[0].system[0].cache_control).toEqual({ type: 'ephemeral' });
    expect(captured.stream[0].output_config.effort).toBe('medium');
    expect(captured.stream[0].thinking).toEqual({ type: 'adaptive' });

    // plan path → structured (parse), opus, effort high, output format present
    await llm.parse({ model: config.models.plan, system: 'SYS', prompt: 'p' }, LlmPlanProposal);
    expect(captured.parse[0].model).toBe(config.models.plan);
    expect(captured.parse[0].output_config.effort).toBe('high');
    expect(captured.parse[0].output_config.format).toBeDefined();
    expect(captured.parse[0].system[0].cache_control).toEqual({ type: 'ephemeral' });

    // classify path → haiku, no thinking, no effort/output_config
    if (llm.classify) {
      await llm.classify({ model: config.models.classify, system: 'SYS', prompt: 'p' });
      expect(captured.create[0].model).toBe(config.models.classify);
      expect(captured.create[0].thinking).toBeUndefined();
      expect(captured.create[0].output_config).toBeUndefined();
    }
  });
});
