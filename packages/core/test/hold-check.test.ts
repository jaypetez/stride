import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import {
  buildCoachContext,
  type CoachLLM,
  HEAD_COLD_REASON,
  keepsToLimit,
  NECK_CHECK_NOTE,
  suggestNextWorkout,
} from '../src/coach/index';
import { DEMO_PROFILE, demoActivity, demoHistory } from '../src/fixtures';

/** The phones' check of Claude's words against a day's limit, replayed (#1195). `core:shared` writes the golden. */
interface HoldCase {
  name: string;
  fn: string;
  input: {
    maxMin: number;
    paces: { unit: '/km' | '/mi'; paces: Array<{ zone: string; pace: string }> } | null;
    replies: string[];
  };
  output: boolean[];
}
const golden: { cases: HoldCase[] } = JSON.parse(
  readFileSync(
    new URL('../../../contracts/science-golden/coach-hold-check.json', import.meta.url),
    'utf8',
  ),
);

describe('the limit check matches the phones (golden written by core:shared)', () => {
  it.each(golden.cases.map((c) => [c.name, c] as const))('%s', (_name, c) => {
    expect(c.fn).toBe('keepsToLimit');
    const { maxMin, paces, replies } = c.input;
    const verdicts = replies.map((r) => [r, keepsToLimit(r, { maxMin }, paces)]);
    expect(verdicts).toEqual(replies.map((r, i) => [r, c.output[i]]));
  });

  // A reply is at most 4,096 tokens, about 16,000 characters.
  it.each([
    'no ',
    'do not run ',
    'not to ',
    'run ',
    'easy ',
    'one ',
    '1',
    '45 minutes ',
    'your week ',
    'more than ',
    'interval waits ',
    ' ',
    'today ',
    'than 45 minutes ',
  ])('answers a very long reply of "%s"', (piece) => {
    const reply = `do not run ${piece.repeat(Math.ceil(20_000 / piece.length))}`;
    for (const maxMin of [0, 45]) expect(typeof keepsToLimit(reply, { maxMin })).toBe('boolean');
  });
});

describe('Claude and a head cold', () => {
  const context = buildCoachContext({
    activities: [...demoHistory(), demoActivity()],
    profile: DEMO_PROFILE,
    asOfDate: '2026-07-09T00:00:00Z',
  });
  const next = (text?: string, note = 'I have a cold') => {
    const llm: CoachLLM = {
      complete: async () => ({ text: text ?? '', refused: false, stopReason: 'end_turn' }),
      parse: async () => ({ refused: true }),
    };
    return suggestNextWorkout({
      context,
      profile: DEMO_PROFILE,
      note,
      deps: { llm: text === undefined ? null : llm },
    });
  };

  it.each([
    'You are fresh enough, so push a little today.',
    'Keep it easy today. Tomorrow you can do your intervals.',
    'Run easy for more than 45 minutes today.',
  ])('replaces "%s"', async (text) => {
    expect((await next(text)).rationale).toBe((await next()).rationale);
    // Without the illness the same words are only checked for numbers.
    expect((await next(text, 'legs feel great')).rationale).not.toBe(
      (await next(undefined, 'legs feel great')).rationale,
    );
  });

  it('keeps words that stay within the limit', async () => {
    const run = await next();
    const minutes = Math.round((run.targetDurationSec ?? 0) / 60);
    const text = `With a cold, ${minutes} minutes easy is enough today. Stop if you feel worse.`;
    // The limit and when to see a clinician stay in front of them.
    expect((await next(text)).rationale).toBe(`${HEAD_COLD_REASON} ${NECK_CHECK_NOTE} ${text}`);
  });
});
