import type { CoachContext, LlmPlanProposal as LlmPlanProposalT } from '@stride/schemas';
import { LlmPlanProposal } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  type AnthropicLike,
  analyzeWorkout,
  buildCoachContext,
  type CoachLLM,
  createCoachLLM,
  DISCLAIMER,
  generatePlan,
  suggestNextWorkout,
} from '../src/coach/index';
import { loadConfig } from '../src/config';
import { DEMO_PROFILE, demoActivity, demoHistory } from '../src/fixtures';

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
