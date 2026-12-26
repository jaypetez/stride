/**
 * Claude's text as Stride may show it (#1144): the number check, and one rule on top.
 *
 * The number check drops single sentences. When a dropped sentence was the warning, the
 * go-ahead beside it must not stand alone: "Your readiness is 45/100, so rest. Your fitness
 * is good." would become "Your fitness is good." Then none of the text is shown and the text
 * Stride wrote itself stays. A false alarm only costs Claude's wording.
 */
import { type CheckedReply, checkReplyNumbers } from './number-check';

/** Words of a sentence that may hold the runner back. English, like the rest of the coach. */
const CAUTION =
  /\b(?:rest(?:ing)?|stop(?:ping)?|eas(?:e|ing|ier)|skip(?:ping)?|avoid|careful|caution|(?:back|hold|cut|slow|scale|dial)(?:ing)?\s(?:off|back|down)|readiness|doctor|physio\w*|medical|pain\w*|hurts?|injur\w*|ill(?:ness)?|sick|unwell|too\s(?:hot|hard|much|fast|soon)|do\snot|don['’]t|never|no\s(?:hard|long|running))\b/i;

/** {@link checkReplyNumbers}, and rejected as a whole when a dropped sentence carried a caution. */
export function checkClaudeText(text: string, facts: unknown): CheckedReply {
  const checked = checkReplyNumbers(text, facts);
  return checked.removed.some((sentence) => CAUTION.test(sentence))
    ? { ...checked, text: '', rejected: true }
    : checked;
}
