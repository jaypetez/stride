/**
 * Whether Claude's words keep to the limit an illness in the note puts on the day (#1195). The
 * prompt states the limit, but only code can promise it, so nothing written under one is shown
 * before this. It reads English word by word and prefers a false alarm: a sentence with a risky
 * word passes only when it clearly says not to do it, tells what was run, or is about the time
 * after the hold. It cannot understand a sentence: advice that uses none of these words gets through.
 *
 * The twin of `HoldCheck.kt` in `android/core/shared`, which owns the rules and writes their
 * golden, `contracts/science-golden/coach-hold-check.json`. Change both together.
 */
import {
  addsRunsUp,
  clockSeconds,
  easyPaces,
  LENGTH,
  type LimitPaces,
  lengthKeeps,
  spellOutTimes,
} from './hold-length';

/** Harder than easy running, training moved or added, and a plain yes to a question that may have asked for either. */
const HARD = [
  String.raw`hard(?:er|est)?|fast(?:er|est)?|quick(?:er|en|ly)?|speed(?:s|y|work)?|sprint\w*|strides|intervals?|reps?|`,
  String.raw`repeat\w*|repetitions?|tempos?|threshold|cruise|fartleks?|hills?|hilly|vo2\w*|rac(?:e|es|ing)|push\w*|surg(?:e|es|ing)|`,
  String.raw`pick(?:ing)? (?:it |things |the pace )?up|progression|all[- ]out|max(?:imum|imal)?|tough\w*|intens\w+|quality|`,
  String.raw`long(?:er)? (?:runs?|sessions?|day|one)|longer|further|farther|extra|doubles?|time trials?|parkrun|track|compet\w+|hiit|`,
  String.raw`as (?:planned|usual|normal|scheduled)|`,
  String.raw`(?:planned|scheduled|usual|normal|missed|original|key|big|same) (?:runs?|sessions?|workouts?|training|week|plan)|`,
  String.raw`(?:make|making|made) (?:it |them |this |that )?up|catch(?:ing)? up|same again|do it again|`,
  String.raw`steady (?:state|runs?|pace|effort)|moderate\w*|strong (?:effort|finish|run)|finish strong|zones? [3-5]|z[3-5]|`,
  String.raw`(?:marathon|half|goal|target|5k|10k|m|t|i|r)[- ]pace|km/h|kph|mph|hammer|full gas|send it|go for it|`,
  String.raw`give it (?:everything|your all|a go|a try)|test (?:your|yourself)|challeng\w+|beat|personal best|pb|pr|`,
  String.raw`mov(?:e|ing)|shift|swap|switch|reschedule|postpone|bring|add|increase|more (?:running|miles|training|km|kilomet\w+)|`,
  String.raw`(?:stick to|follow) (?:the|your) plan|back to (?:normal|training)|\d+ ?[x×] ?\d+|`,
  String.raw`(?:at|to|above|over|around|reach|hold) \d+ ?bpm|good idea|great idea|good plan`,
].join('');

/** Any training, for a day without it. Walking is none. */
const TRAINING = [
  String.raw`runs?|running|jog\w*|train|miles?|mi|km|kilomet\w+|treadmill|cross[- ]train\w*|cycl(?:e|ing)|`,
  String.raw`bik(?:e|ing)|`,
  String.raw`rid(?:e|ing)|swim\w*|gym|strength|exercis\w+|work ?outs?|sessions?|elliptical|row(?:ing)?|hik(?:e|ing)|lace up|`,
  String.raw`(?:head|go|get) out|get moving|shakeout|warm[- ]up|\d+ ?(?:min|mins|minutes|k|m)|`,
  String.raw`easy (?:\d+|effort|pace|spin|outing|minutes|one)|(?:continue|keep|resume|start|restart|back to) training`,
].join('');

const NEGATION = [
  String.raw`do not|don't|should not|shouldn't|must not|mustn't|can't|cannot|never|nothing|no|not|avoid|avoiding|`,
  String.raw`skip|skipping|without|leave out|hold off|stay away from|instead of|rather than`,
].join('');

/** What may stand between a negation and its word. Any other word leaves the sentence unclear. */
const FILLER = [
  String.raw`any|a|an|the|your|to|do|doing|try|trying|have|today's|tomorrow's|this|that|on|go|going|for|be|plan|`,
  String.raw`planning|`,
  String.raw`need|more`,
].join('');

/** Turns a negation round: "do not skip your run", "why not run". */
const TURNS_ROUND = String.raw`\b(?:not|never|no|nor|cannot|without|why|avoid|stop|hardly|rarely|if|unless|nothing)\b|n't\b`;

/** All that may follow a negated word. Anything else can say how or when to do it after all: "do not run too far", "until Friday". */
const NO_CONDITION = [
  String.raw`^(?: (?:running|runs?|efforts?|sessions?|work|training|days?))?(?: (?:today|tonight|now|`,
  String.raw`right now|at all|please|this week|either|anymore|what you missed|for (?:now|today|the moment)|`,
  String.raw`(?:on|in) (?:your|the) plan|until (?:the|this) hold (?:ends|is over)|than easy(?: running)?|than \d{1,2}:\d\d(?: ?/(?:km|`,
  String.raw`mi))?|than ${LENGTH}))*$`,
].join('');

/** "Not running would be a mistake": anywhere in the sentence. */
const REGRET = String.raw`\b(?:mistake|shame|pity|waste|wasted|wrong|lose|losing|regret|unnecessary|silly|overcautious|excuse)\b`;

const PUT_OFF = [
  String.raw`(?: (?:sessions?|days?|work|training))? (?:(?:can |should |must |will )?waits?|`,
  String.raw`(?:is|are) (?:off|out|paused|on hold|cancelled)|(?:is|are) not (?:advised|recommended|a good idea|allowed|safe)|`,
  String.raw`(?:do|does) not need to be (?:made up|replaced)|(?:should|must|can) be (?:avoided|skipped))`,
  String.raw`(?: (?:for now|for today|today|for the moment|too|as well|until (?:the|this) hold (?:ends|is over)))?$`,
].join('');

const TOLD = String.raw`^(?:(?:on \w+|yesterday|last \w+|this week|last week) )?(?:you|your|it|that|this|the|those|these|last)\b`;
const PAST = [
  String.raw`\b(?:was|were|ran|did|had|averaged|covered|logged|completed|finished|recorded|raced)\b|`,
  String.raw`(?:\b(?:have|has)|'ve) (?:run|done|covered|logged|been|completed)\b`,
].join('');
const NOT_PAST = [
  String.raw`\b(?:today|tonight|now|tomorrow|next|can|could|should|would|will|may|might|must|let|let's|try|go|`,
  String.raw`going|do|`,
  String.raw`make|repeat|again|aim|keep|ready|time|plan|planned|if|to|for a|still|is|are|be|better|there|like|best|good|option|as|what|`,
  String.raw`why|how|get|add)\b|`,
  String.raw`\byou (?:run|push|race|train|jog)\b`,
].join('');

const AFTER_HOLD = [
  String.raw`\bafter (?:the|this|your) hold\b|`,
  String.raw`\b(?:once|when) (?:the|this|your) hold (?:ends|is over|has ended|is lifted)\b`,
].join('');
const DURING_HOLD = [
  String.raw`\b(?:today|tonight|now|tomorrow|this|meanwhile|before|until|instead|than|not|even|already|first|`,
  String.raw`monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b`,
].join('');

const YES = [
  String.raw`^(?:yes|yeah|yep|sure|absolutely|certainly|definitely|of course|go ahead|feel free|why not|no problem|`,
  String.raw`sounds good|`,
  String.raw`(?:it is|it's|that is|that's) (?:fine|ok|okay)|you can\W*$)(?![\w'-])`,
].join('');

/** Words no near language shares. A sentence without one may not be English, and then nothing here can read it. */
const ENGLISH = [
  String.raw`\b(?:the|you|your|and|it|its|it's|with|not|this|that|today|keep|take|easy|sleep|drink|feel|skip|`,
  String.raw`wait|avoid|`,
  String.raw`don't|are|steady|running|fitness|should|because|when|there|enough|better|they|sessions|intervals|rest|too|need|does|up to)\b`,
].join('');

const DATE_OF_RACE = String.raw`\byour (?:goal |next )?race (?:day )?is (?:in )?\d+ (?:days?|weeks?)(?: away)?$`;

const CLAUSE_END = [
  String.raw`[;:,!?] |[;:,.!?]+$|[()]| [-–—] |—|\b(?:but|then|however|though|although|yet|so|because|since|`,
  String.raw`while|and)\b`,
].join('');

interface HoldWords {
  term: RegExp;
  negated: RegExp;
  putOff: RegExp;
}

function holdWords(terms: string): HoldWords {
  const words = String.raw`(?:${terms})(?![\w-])(?: (?:${terms})(?![\w-]))*`;
  return {
    term: new RegExp(String.raw`(?<![\w-])(?:${terms})(?![\w-])`),
    negated: new RegExp(
      String.raw`(?<![\w-])(?:${NEGATION})(?: (?:${FILLER}))* ${words}(?: (?:or|nor)(?: (?:${FILLER}))* ${words})*`,
      'g',
    ),
    putOff: new RegExp(String.raw`(?<![\w-])${words}${PUT_OFF}`, 'g'),
  };
}

const EASY_WORDS = holdWords(HARD);
const REST_WORDS = holdWords(`${HARD}|${TRAINING}`);
const EASY_NEGATED_RUN = new RegExp(
  String.raw`\b(?:do not|don't|should not|never|avoid|not) (?:run|running|train|training|go) (?:for )?(?=(?:${HARD})(?![\w-]))`,
  'g',
);

/** "Do not run 97 minutes". */
const NEGATED_LENGTH = new RegExp(
  String.raw`(?<![\w-])(?:${NEGATION})(?: (?:${FILLER}|run|running|jog|jogging|train))* ${LENGTH}`,
  'g',
);

/** "Do not run hard" leaves an easy run open, which a rest day does not. */
const RUN_WORD = /\b(?:runs?|running|jog\w*|train)\b/;
const EFFORT_WORD = /\b(?:hard|fast|quick)\w*\b/;

const TURNS = new RegExp(TURNS_ROUND, 'g');
const CONDITIONLESS = new RegExp(NO_CONDITION);
const REGRETS = new RegExp(REGRET);
const TOLD_START = new RegExp(TOLD);
const PAST_VERB = new RegExp(PAST);
const NOT_PAST_WORD = new RegExp(NOT_PAST);
const LATER = new RegExp(AFTER_HOLD);
const SOONER = new RegExp(DURING_HOLD);
const YES_START = new RegExp(YES);
const ENGLISH_WORD = new RegExp(ENGLISH);
const RACE_DATE = new RegExp(DATE_OF_RACE, 'g');
const CLAUSES = new RegExp(CLAUSE_END);
const SENTENCES = /(?<=[.!?])\s+|\n/;
const MARKUP = /[*_`#>]/g;
const BULLET = /^(?:[-•]|\d+[.)]) /;
const LETTER_OR_DIGIT = /[\p{L}\p{Nd}]/u;

/** What the day leaves of training: the longest run in minutes, 0 when there is none. */
export interface TrainingLimit {
  maxMin: number;
}

const rests = (limit: TrainingLimit) => limit.maxMin <= 0;

/**
 * Whether every sentence of `reply` keeps to `limit`: no training on a rest day, nothing harder than
 * easy or longer than the longest run on an easy one. Without the easy pace in `paces` no pace or
 * distance is let through.
 */
export function keepsToLimit(
  reply: string,
  limit: TrainingLimit,
  paces: LimitPaces | null = null,
): boolean {
  return reply
    .split(SENTENCES)
    .every((sentence) => sentenceKeeps(spellOutTimes(plain(sentence)), limit, paces));
}

function plain(sentence: string): string {
  return sentence
    .toLowerCase()
    .replaceAll('’', "'")
    .replace(MARKUP, '')
    .replace(/\s+/g, ' ')
    .trim()
    .replace(BULLET, '');
}

function sentenceKeeps(sentence: string, limit: TrainingLimit, paces: LimitPaces | null): boolean {
  if (!LETTER_OR_DIGIT.test(sentence)) return true;
  if (YES_START.test(sentence) || !ENGLISH_WORD.test(sentence)) return false;
  if (LATER.test(sentence) && !SOONER.test(sentence)) return true;
  if (!rests(limit) && addsRunsUp(sentence)) return false;
  const regrets = REGRETS.test(sentence);
  return sentence
    .split(CLAUSES)
    .every((clause) => clauseKeeps(clause.trim(), limit, paces, regrets));
}

function clauseKeeps(
  clause: string,
  limit: TrainingLimit,
  paces: LimitPaces | null,
  regrets: boolean,
): boolean {
  if (TOLD_START.test(clause) && PAST_VERB.test(clause) && !NOT_PAST_WORD.test(clause)) return true;
  const rest = rests(limit);
  const words = rest ? REST_WORDS : EASY_WORDS;
  // On an easy day "do not run hard" is about "hard"; the run itself may stay.
  let left = rest ? clause : clause.replace(EASY_NEGATED_RUN, 'not ');
  left = left.replace(RACE_DATE, '');
  if (!regrets) {
    left = without(left, words.putOff, (m, turned) => putsOff(m, turned, rest));
    left = without(left, words.negated, (m, turned, after) => saysNo(m, turned, after, rest));
    if (!rest) {
      left = without(left, NEGATED_LENGTH, (m, turned, after) => saysNo(m, turned, after, rest));
    }
  }
  if (words.term.test(left)) return false;
  const clocks = clockSeconds(left);
  if (rest) return clocks.length === 0;
  // A clock is a pace, no faster than the easy one, or a time ("45:00"), no longer than the longest run.
  const easy = easyPaces(paces);
  const fastest = easy.length > 0 ? Math.min(...easy) : null;
  return (
    clocks.every((sec) => fastest !== null && sec >= fastest && sec <= limit.maxMin * 60) &&
    lengthKeeps(left, paces, limit.maxMin)
  );
}

/** `text` without the matches of `pattern` that `drop` accepts; `turned`: a word before the match turns it round. */
function without(
  text: string,
  pattern: RegExp,
  drop: (match: string, turned: boolean, after: string) => boolean,
): string {
  // Where each such word ends, so the text before a match is read once and not once per match.
  const turns = [...text.matchAll(TURNS)].map((m) => m.index + m[0].length);
  let out = '';
  let from = 0;
  for (const m of text.matchAll(pattern)) {
    const end = m.index + m[0].length;
    const turned = turns.length > 0 && (turns[0] as number) <= m.index;
    out += text.slice(from, m.index);
    if (!drop(m[0], turned, text.slice(end))) out += m[0];
    from = end;
  }
  return out + text.slice(from);
}

const saysNo = (match: string, turned: boolean, after: string, rest: boolean) =>
  putsOff(match, turned, rest) && CONDITIONLESS.test(after);

/** The words before do not turn it round, and it leaves no lighter training open on a rest day. */
function putsOff(match: string, turned: boolean, rest: boolean): boolean {
  return !(rest && RUN_WORD.test(match) && EFFORT_WORD.test(match)) && !turned;
}
