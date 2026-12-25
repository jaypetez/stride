import http from 'node:http';
import type { AddressInfo } from 'node:net';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  analyzeWorkout,
  type CoachLLM,
  createCoachLLM,
  generatePlan,
  LLM_LIMITS,
  type LlmLimits,
  suggestNextWorkout,
  withLlmBudget,
} from '../src/coach/index';
import { loadConfig } from '../src/config';
import { DEMO_PROFILE, demoActivity } from '../src/fixtures';

// The real SDK client against a local server that misbehaves (#1063): each coach
// function must still answer, with its deterministic text.

// An attempt's time starts before the request leaves, so it must outlast the
// client's own start-up on a busy machine or the server never sees the request.
const LIMIT = { attemptMs: 500, totalMs: 1500 };
const SHORT: LlmLimits = { prose: LIMIT, proposal: LIMIT, classify: LIMIT, maxRetries: 0 };
const NOW = '2026-07-09T00:00:00Z';

type Misbehaviour = 'silent' | 'headers-only' | 'retry-in-an-hour';

let server: http.Server;
let mode: Misbehaviour;
let requests: number;

beforeEach(async () => {
  requests = 0;
  server = http.createServer((req, res) => {
    requests++;
    req.resume();
    if (mode === 'headers-only') {
      res.writeHead(200, { 'content-type': 'text/event-stream' });
      res.flushHeaders();
    } else if (mode === 'retry-in-an-hour') {
      res.writeHead(429, { 'content-type': 'application/json', 'retry-after': '3600' });
      res.end('{}');
    }
    // 'silent': the connection is accepted and never answered.
  });
  await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address() as AddressInfo;
  vi.stubEnv('ANTHROPIC_BASE_URL', `http://127.0.0.1:${port}`);
});

afterEach(async () => {
  vi.unstubAllEnvs();
  server.closeAllConnections();
  await new Promise((resolve) => server.close(resolve));
});

function stalledLlm(limits: LlmLimits = SHORT): CoachLLM {
  const llm = createCoachLLM(
    loadConfig({ ANTHROPIC_API_KEY: 'fake-key-for-tests' }),
    undefined,
    limits,
  );
  if (!llm) throw new Error('expected an LLM');
  return llm;
}

const analyze = (llm?: CoachLLM) =>
  analyzeWorkout({ activity: demoActivity(), profile: DEMO_PROFILE, deps: { llm } });

describe('a Claude API that stalls (#1063)', () => {
  // Loads and starts the client once, outside any timed attempt that is counted.
  beforeAll(async () => {
    vi.stubEnv('ANTHROPIC_BASE_URL', 'http://127.0.0.1:9');
    await analyze(stalledLlm());
    vi.unstubAllEnvs();
  });

  it('analyze falls back when the server never answers', async () => {
    mode = 'silent';
    expect(await analyze(stalledLlm())).toEqual(await analyze());
    expect(requests).toBe(1);
  });

  it('analyze falls back when a stream stops after its headers', async () => {
    mode = 'headers-only';
    expect(await analyze(stalledLlm())).toEqual(await analyze());
    expect(requests).toBe(1);
  });

  it('analyze does not sit out a long retry-after', async () => {
    mode = 'retry-in-an-hour';
    expect(await analyze(stalledLlm({ ...SHORT, maxRetries: 1 }))).toEqual(await analyze());
    expect(requests).toBe(1);
  });

  it('retries a stalled request only as often as the limit says', async () => {
    mode = 'silent';
    const patient = { ...SHORT, prose: { ...LIMIT, totalMs: 10_000 }, maxRetries: 1 };
    expect(await analyze(stalledLlm(patient))).toEqual(await analyze());
    expect(requests).toBe(2);
  });

  it('next falls back after both the note check and the prose time out', async () => {
    mode = 'silent';
    const next = (llm?: CoachLLM) =>
      suggestNextWorkout({
        context: { generatedAt: NOW, profile: DEMO_PROFILE, recentActivities: [] },
        profile: DEMO_PROFILE,
        note: 'legs feel a bit heavy',
        deps: { llm, nowIso: () => NOW },
      });
    expect(await next(stalledLlm())).toEqual(await next());
    expect(requests).toBe(2);
  });

  it('plan keeps the Daniels plan and its own summary', async () => {
    mode = 'silent';
    const plan = (llm?: CoachLLM) =>
      generatePlan({
        profile: DEMO_PROFILE,
        goal: { distance: '10k', date: '2026-09-06' },
        weeks: 8,
        startDate: '2026-07-13',
        currentVdot: { vdot: 45, source: 'race' },
        context: { generatedAt: NOW, profile: DEMO_PROFILE, recentActivities: [] },
        deps: { llm, nowIso: () => NOW },
      });
    expect(await plan(stalledLlm())).toEqual(await plan());
    expect(requests).toBe(2);
  });

  it('one budget covers every call of a request, then the plan is still complete', async () => {
    mode = 'silent';
    const patient = { attemptMs: 20_000, totalMs: 20_000 };
    const slow = stalledLlm({
      prose: patient,
      proposal: patient,
      classify: patient,
      maxRetries: 0,
    });
    const plan = (llm?: CoachLLM) =>
      generatePlan({
        profile: DEMO_PROFILE,
        goal: { distance: '10k', date: '2026-09-06' },
        weeks: 8,
        startDate: '2026-07-13',
        note: 'legs feel a bit heavy',
        currentVdot: { vdot: 45, source: 'race' },
        context: { generatedAt: NOW, profile: DEMO_PROFILE, recentActivities: [] },
        deps: { llm, nowIso: () => NOW },
      });
    const expected = await plan();
    const start = performance.now();
    expect(await plan(withLlmBudget(slow, 700))).toEqual(expected);
    // Three calls of 20 seconds each without the budget.
    expect(performance.now() - start).toBeLessThan(10_000);
    expect(requests).toBe(1);
  });

  it('the shipped limits stay far below the SDK default of 10 minutes', () => {
    const { prose, proposal, classify, maxRetries } = LLM_LIMITS;
    // The longest command makes a proposal call, then a summary call.
    expect(proposal.totalMs + prose.totalMs).toBeLessThanOrEqual(240_000);
    expect(classify.totalMs + prose.totalMs).toBeLessThanOrEqual(120_000);
    expect(maxRetries).toBe(1);
  });
});
