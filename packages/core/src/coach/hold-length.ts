/**
 * How long a run Claude's words suggest on an easy day (`hold-check.ts`): a time, or a
 * distance at the slow end of the easy pace, as the engine counts an easy run. A length that
 * cannot be worked out counts as too long. The twin of `HoldLength.kt` in `android/core/shared`.
 */
import { isLooseWord, paceSeconds, type Quantity, quantitiesIn } from './quantities';

/** The easy pace as the check reads it: "6:03" or "6:03–5:23" per km or per mile. */
export interface LimitPaces {
  unit: '/km' | '/mi';
  paces: ReadonlyArray<{ zone: string; pace: string }>;
}

const METRES_PER_KM = 1000;
const METRES_PER_MILE = 1609.344;

/** What the rounding of a quoted distance and pace may add to a run of exactly the limit. */
const ROUNDING_SEC = 15;

const NUMBER_WORD = [
  String.raw`one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|`,
  String.raw`seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand`,
].join('');
const TIME_WORD = String.raw`minutes?|mins?|hours?|hrs?`;
const DISTANCE_WORD = String.raw`kms?|k|kilomet(?:re|er)s?|mi|miles?|met(?:re|er)s?`;

/** One written length, e.g. "97 minutes", "1h 37m", "7.5 km", "forty-five minutes". */
export const LENGTH = [
  String.raw`(?:\d[\d.,]*|(?:${NUMBER_WORD})(?:[ -](?:${NUMBER_WORD}))*)[ -]?(?:${TIME_WORD}|h|${DISTANCE_WORD})`,
  String.raw`(?: ?\d+ ?(?:minutes?|mins?))?(?![\w-])`,
].join('');

const CLOCK = /\b(\d{1,2}):(\d\d)\b/g;

/** Every clock time in `text`, in seconds. */
export function clockSeconds(text: string): number[] {
  return [...text.matchAll(CLOCK)].map((m) => Number(m[1]) * 60 + Number(m[2]));
}

/** Both ends of the easy pace in `paces`, in seconds; empty when it holds none. */
export function easyPaces(paces: LimitPaces | null): number[] {
  return clockSeconds(paces?.paces.find((p) => p.zone === 'E')?.pace ?? '');
}

/** Times in words the quantity reader does not know, written so that it does. */
const SPELLED: ReadonlyArray<readonly [RegExp, string]> = [
  [/\bhundred and /g, 'hundred '],
  [/\bthree[- ]quarters of an hour\b/g, '45 minutes'],
  [/\b(?:a )?quarter(?: of an|-| )? ?hour\b/g, '15 minutes'],
  [/\b(?:a )?half[- ](?:an )?hour\b/g, '30 minutes'],
  [/\ba (?:few|couple of) minutes\b/g, '5 minutes'],
  [/\ban hour\b/g, '1 hour'],
  [/(\d) ?m(?![\w-])/g, '$1 minutes'],
  [/(\d) ?'(?!\w)/g, '$1 minutes'],
];

const PACE = new RegExp(
  String.raw`\b\d{1,2}:\d\d(?: ?(?:min|minutes)?(?: ?/ ?| per )(?:${DISTANCE_WORD})\b)?`,
  'g',
);
const UNIT = new RegExp(String.raw`(?<![a-z])(?:${TIME_WORD}|${DISTANCE_WORD})(?![a-z])`, 'g');

/** What stands before a unit that the quantity reader can count, or that counts nothing ("per km", "a mile"). */
const COUNTED = new RegExp(
  String.raw`(?:\d|\b(?:${NUMBER_WORD}))(?:[ -](?:easy|more|total|full|whole|short|long|further))*[ -]?$|(?:/|\bper|\ba|\bevery|\beach) ?$`,
);
/** How much text before a unit is read, so the cost does not grow with the square of the reply. */
const COUNTED_WINDOW = 120;

/** A length told without one: "your usual loop", "as long as you like". */
const VAGUE = new RegExp(
  [
    String.raw`\b(?:(?:usual|normal|regular|full|whole|entire|original|planned|same) (?:loop|route|distance|length|time|amount|duration)|`,
    String.raw`as (?:far|much|long) as you (?:like|want|can|wish|planned)|(?:laps?|loops?|circuits?)|`,
    String.raw`(?:run|do|cover|jog) (?:a|the|your) (?:half[- ])?marathon)\b`,
  ].join(''),
);
const RUN_VERB = /\b(?:run|jog|cover)\b/;

/** Past the length it is written with. "No more than 45 minutes" is not. */
const OR_MORE = new RegExp(
  [
    String.raw`\b(?:over|at least|above|beyond|past|minimum|another|twice|again|each way|or more|plus)\b|\d ?\+|`,
    String.raw`\b(?:no|not|never|don't)(?: \w+){0,3} (?:less than|under)\b`,
  ].join(''),
);
const MORE_THAN = /\bmore than\b/;
const NO_MORE_THAN = /\b(?:no|(?:not|never|avoid|don't)(?: \w+){0,3}) more than\b/g;

/** A second run in one sentence: its lengths would have to be added up. */
const SECOND_RUN = /\b(?:then|plus|followed|later|evening|tonight|afternoon)\b/;

/** What the runner's weeks add up to, and nights: no run's length. */
const WEEK_TOTAL =
  /^(?:your |the )?(?:this week|last week|week)\w*(?:'s)?\b.* (?:is|was|are|were)\b/;
const ADVICE = /\b(?:run|today|tomorrow|can|could|should|aim|add|do)\b/;
const SLEEP = /\bsleep\b/;

export function spellOutTimes(sentence: string): string {
  return SPELLED.reduce((text, [words, number]) => text.replace(words, number), sentence);
}

function lengths(text: string): Quantity[] {
  return quantitiesIn(text.replace(PACE, '')).filter(
    (q) => q.unit !== null && ['minutes', 'metres', 'miles'].includes(q.unit.kind),
  );
}

/** Two lengths and a second run: "30 minutes, then 30 more minutes this evening". */
export function addsRunsUp(sentence: string): boolean {
  return SECOND_RUN.test(sentence) && lengths(sentence).length > 1;
}

/** How long `length` takes, in seconds; null when that is not known. */
function runSeconds(length: Quantity, paces: LimitPaces | null): number | null {
  if (length.unit === null) return null;
  const amount = Math.abs(length.value) * length.unit.factor;
  if (length.unit.kind === 'minutes') return amount * 60;
  const easy = easyPaces(paces);
  if (easy.length === 0) return null;
  const metres = length.unit.kind === 'miles' ? amount * METRES_PER_MILE : amount;
  const per = paces?.unit === '/mi' ? METRES_PER_MILE : METRES_PER_KM;
  return (metres / per) * Math.max(...easy) - ROUNDING_SEC;
}

/**
 * Whether no run in `clause` is longer than `maxMin` minutes. Without the easy pace in `paces`
 * no distance is known to be short enough. A pace in minutes ("5 min/km") and a speed are not
 * checked here, so the clause counts as unclear.
 */
export function lengthKeeps(clause: string, paces: LimitPaces | null, maxMin: number): boolean {
  if (WEEK_TOTAL.test(clause) && !ADVICE.test(clause)) return true;
  if (SLEEP.test(clause) && !RUN_VERB.test(clause)) return true;
  const text = clause.replace(PACE, '');
  const stated = lengths(text);
  const uncounted = [...text.matchAll(UNIT)].some(
    (m) => !COUNTED.test(text.slice(Math.max(0, m.index - COUNTED_WINDOW), m.index)),
  );
  const found = quantitiesIn(text);
  const paced = found.some((q) => paceSeconds(q) !== null || q.unit?.kind === 'speed');
  const bare = found.some((q) => (q.unit === null || q.unit.kind === 'score') && !isLooseWord(q));
  if (VAGUE.test(text) || paced || uncounted || (RUN_VERB.test(text) && bare)) return false;
  const open = OR_MORE.test(text) || MORE_THAN.test(text.replace(NO_MORE_THAN, ''));
  if (stated.length > 0 && open) return false;
  return stated.every((q) => {
    const sec = runSeconds(q, paces);
    return sec !== null && sec <= maxMin * 60;
  });
}
