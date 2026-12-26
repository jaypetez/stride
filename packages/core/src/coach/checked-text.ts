/**
 * Claude's text as Stride may show it (#1144): the number check, and one rule on top.
 *
 * The number check drops single sentences. When a dropped sentence was the warning, the
 * go-ahead beside it must not stand alone: "Your readiness is 45/100, so rest. Your fitness
 * is good." would become "Your fitness is good." Then none of the text is shown and the text
 * Stride wrote itself stays. A false alarm only costs Claude's wording.
 */
import { type CheckedReply, checkReplyNumbers } from './number-check';

/** Words that plainly hold the runner back. English, like the rest of the coach. */
const CAUTION =
  /\b(?:rest(?:ing)?|stop(?:ping)?|eas(?:e|ing|ier)|skip(?:ping)?|avoid|careful|caution|(?:back|hold|cut|slow|scale|dial)(?:ing)?\s(?:off|back|down)|readiness|doctor|physio\w*|medical|pain\w*|hurts?|injur\w*|ill(?:ness)?|sick|unwell|too\s(?:hot|hard|much|fast|soon)|do\snot|don['’]t|never|no\s(?:hard|long|running))\b/i;

/**
 * Words that may hold the runner back or may be plain description ("an easy run"). They count
 * when their sentence is dropped, never as the caution that is still there.
 */
const MAYBE_CAUTION =
  /\b(?:easy|easily|days?\soff|fatigue\w*|tired\w*|exhaust\w*|recover\w*|reduc\w*|less|fewer|short(?:er|en)|light(?:er)?|limit\w*|risk\w*)\b/i;

/**
 * {@link checkReplyNumbers}, and rejected as a whole when a dropped sentence carried a caution
 * and no sentence that stays holds the runner back.
 */
export function checkClaudeText(text: string, facts: unknown): CheckedReply {
  const checked = checkReplyNumbers(text, facts);
  const lostCaution = checked.removed.some((s) => CAUTION.test(s) || MAYBE_CAUTION.test(s));
  return lostCaution && !CAUTION.test(checked.text)
    ? { ...checked, text: '', rejected: true }
    : checked;
}
