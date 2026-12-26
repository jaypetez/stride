import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { checkReplyNumbers, unverifiedNumbers } from '../src/coach/index';

/**
 * The number check of the phones, replayed (#1144). `android/core/shared` writes these
 * goldens (`SharedGoldenTest`); this side only reads them, so a changed Kotlin rule fails here.
 */
interface GoldenCase {
  name: string;
  fn: string;
  input: { sentence: string; reply: string; facts: unknown };
  output: unknown;
}
const cases = (file: string): GoldenCase[] =>
  JSON.parse(
    readFileSync(new URL(`../../../contracts/science-golden/${file}`, import.meta.url), 'utf8'),
  ).cases;

const CHECKS: Record<string, (input: GoldenCase['input']) => unknown> = {
  unverifiedNumbers: (i) => unverifiedNumbers(i.sentence, i.facts),
  checkReplyNumbers: (i) => checkReplyNumbers(i.reply, i.facts),
};

describe('the number check matches the phones (goldens written by core:shared)', () => {
  it('has a check for every case of coach-number-check.json', () => {
    const all = cases('coach-number-check.json');
    expect(all.length).toBeGreaterThanOrEqual(30);
    expect(all.filter((c) => !(c.fn in CHECKS))).toEqual([]);
  });

  const replayed = ['coach-number-check.json', 'coach-facts.json'].flatMap((file) =>
    cases(file)
      .filter((c) => c.fn in CHECKS)
      .map((c) => [file, c.name, c] as const),
  );
  it.each(replayed)('%s: %s', (_file, _name, c) => {
    expect(CHECKS[c.fn](c.input)).toEqual(c.output);
  });
});

describe('number check edge cases', () => {
  const facts = { distance_unit: 'km', distance: 10.01, duration_min: 50, avg_pace: '5:00' };

  it('keeps list markers and paragraphs, and drops a line whose sentences all go', () => {
    const reply = '1. You ran 10 km.\n\n\n\n2. Run 70 km.\n3. Keep it easy. Sleep well.';
    expect(checkReplyNumbers(reply, facts)).toEqual({
      text: '1. You ran 10 km.\n\n3. Keep it easy. Sleep well.',
      removed: ['Run 70 km.'],
      rejected: false,
    });
  });

  it('rejects an empty reply', () => {
    expect(checkReplyNumbers(' \n ', facts)).toEqual({ text: '', removed: [], rejected: true });
  });

  it('reads a non-breaking space between a number and its unit', () => {
    expect(unverifiedNumbers('You ran 10\u00a0km.', facts)).toEqual([]);
    expect(unverifiedNumbers('You ran for 10\u00a0minutes.', facts)).toEqual(['10']);
  });

  // A check whose cost grows with the square of the reply would need minutes here, not a test timeout.
  it.each([
    ['digits', '1'],
    ['numbers', '7 '],
    ['ranges', '7-'],
    ['times', '1 h '],
    ['words', 'one hundred '],
    ['letters', 'a'],
    ['weeks', 'weeks '],
    ['spaces', ' '],
    ['new lines', 'a\n'],
    ['full stops', '. '],
    ['clocks', '1:23:'],
    ['commas', '1,111'],
    ['scores', '55/100 '],
    ['paces', '5 min/km '],
    ['pace starts', '5 min per '],
  ])('answers a very long reply of %s', (_name, piece) => {
    const reply = `x${piece.repeat(Math.ceil(200_000 / piece.length))}x`;
    expect(checkReplyNumbers(reply, facts).text.length).toBeLessThanOrEqual(reply.length);
  });
});
