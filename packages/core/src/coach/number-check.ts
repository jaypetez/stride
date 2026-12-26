/**
 * The number check on Claude's text (#1144, compute-in-code): a sentence that
 * states a number the facts do not hold is dropped before anyone reads it.
 *
 * The phones run the same check. `android/core/shared` (`NumberCheck.kt`) owns the
 * rules and writes their goldens, `contracts/science-golden/coach-number-check.json`
 * and the check cases of `coach-facts.json`; `number-check.test.ts` replays both.
 * Change the Kotlin rule, its golden and this file together.
 */
import {
  AllowedFacts,
  CLOCK,
  DATE,
  NAMED,
  PER_400M,
  WRITTEN_DATES,
  ZONE_REF,
} from './allowed-facts';
import { isLooseWord, quantitiesIn } from './quantities';

/** Claude's text after the check. */
export interface CheckedReply {
  /** Only the sentences whose numbers all come from the facts; empty when `rejected`. */
  text: string;
  /** The sentences that were dropped. */
  removed: string[];
  /** Too much of the reply was unverifiable to show any of it. */
  rejected: boolean;
}

/** A numbered or bulleted list marker at the start of a line; never a number or a sentence of its own. */
const LIST_MARKER = /^\s*(?:\d{1,2}[.)]|[-*•])\s+/;
const SENTENCE_END = /(?<=[.!?])\s+/;

function unverified(sentence: string, allowed: AllowedFacts): string[] {
  const bad: string[] = [];
  let rest = sentence.replace(LIST_MARKER, '');
  for (const [date] of rest.matchAll(DATE)) if (!allowed.holdsIsoDate(date)) bad.push(date);
  rest = rest.replace(DATE, ' ');
  for (const written of WRITTEN_DATES) {
    for (const m of rest.matchAll(written)) if (!allowed.holdsWrittenDate(m)) bad.push(m[0]);
    rest = rest.replace(written, ' ');
  }
  for (const m of rest.matchAll(CLOCK)) {
    if (!allowed.holdsClock(m[0], rest, m.index)) bad.push(m[0]);
  }
  rest = rest
    .replace(CLOCK, ' ')
    .replace(ZONE_REF, ' ')
    .replace(NAMED, ' ')
    .replace(PER_400M, 'per lap');
  for (const q of quantitiesIn(rest)) {
    if (!q.isWindow && !isLooseWord(q) && !allowed.holds(q)) bad.push(q.text);
  }
  return bad;
}

/** The numbers in `sentence`, digits or words, that are not in `facts`. Empty: the sentence is verifiable. */
export function unverifiedNumbers(sentence: string, facts: unknown): string[] {
  return unverified(sentence, new AllowedFacts(facts));
}

/**
 * Drop every sentence of `reply` that states a number `facts` does not hold;
 * reject the whole reply when nothing is left or more than half of it had to go.
 */
export function checkReplyNumbers(reply: string, facts: unknown): CheckedReply {
  const allowed = new AllowedFacts(facts);
  const removed: string[] = [];
  let total = 0;
  const lines: string[] = [];
  for (const line of reply.trim().split(/\r\n|\n|\r/)) {
    if (line.trim() === '') {
      lines.push('');
      continue;
    }
    const marker = LIST_MARKER.exec(line)?.[0] ?? '';
    const kept: string[] = [];
    for (const sentence of line.slice(marker.length).split(SENTENCE_END)) {
      if (sentence.trim() === '') continue;
      total++;
      if (unverified(sentence, allowed).length === 0) kept.push(sentence);
      else removed.push(sentence.trim());
    }
    // A line whose every sentence was dropped disappears entirely.
    if (kept.length > 0) lines.push(marker + kept.join(' '));
  }
  const text = lines
    .join('\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();
  const rejected = text === '' || removed.length * 2 > total;
  return { text: rejected ? '' : text, removed, rejected };
}
