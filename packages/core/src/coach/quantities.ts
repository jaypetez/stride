/**
 * The quantities the number check compares (`number-check.ts`, #1144): a number,
 * digits or words, with the unit written after it. Claude's text and the facts go
 * through the same reader, so "three easy runs", "3 runs" and `runs: 3` are one
 * quantity, while "3 weeks" is another.
 *
 * The twin of `Quantities.kt` in `android/core/shared`, which owns the rules and
 * their golden (`coach-number-check.json`). Change both together.
 *
 * Text next to a number is read from a short slice, never the whole reply, so the
 * cost grows with the length of the reply and not with its square.
 */

/** What a number counts. Units of one kind convert into each other; kilometres and miles deliberately do not. */
export type QuantityKind =
  | 'metres'
  | 'miles'
  | 'minutes'
  | 'bpm'
  | 'percent'
  /** A fraction such as ACWR or the intensity factor: the only kind a percentage may restate. */
  | 'ratio'
  | 'runs'
  | 'reps'
  | 'days'
  | 'weeks'
  | 'months'
  | 'years'
  | 'milliseconds'
  /** Points out of 100, "55/100": only a bare score is one, never a time or a distance. */
  | 'score'
  /** Minutes a kilometre, a mile or a 400 m lap: "5 min/km" is not a run of five minutes. */
  | 'pacePerKm'
  | 'pacePerMi'
  | 'pacePerLap'
  /** "12 km/h". No fact is a speed, so it never matches one. */
  | 'speed';

/** A unit: its kind and how many base units (metres, minutes, ...) it is. */
export interface QuantityUnit {
  kind: QuantityKind;
  factor: number;
}

const unitOf = (kind: QuantityKind, factor = 1): QuantityUnit => ({ kind, factor });

export const KILOMETRES = unitOf('metres', 1000);
export const METRES = unitOf('metres');
export const MILES = unitOf('miles');
export const HOURS = unitOf('minutes', 60);
export const MINUTES = unitOf('minutes');
export const SECONDS = unitOf('minutes', 1 / 60);
export const BPM = unitOf('bpm');
export const PERCENT = unitOf('percent');
export const RATIO = unitOf('ratio');
export const RUNS = unitOf('runs');
export const DAYS = unitOf('days');
export const WEEKS = unitOf('weeks');
export const MONTHS = unitOf('months');
export const YEARS = unitOf('years');
export const MILLISECONDS = unitOf('milliseconds');
export const SEC_PER_KM = unitOf('pacePerKm', 1 / 60);
export const SEC_PER_MI = unitOf('pacePerMi', 1 / 60);
const SCORE = unitOf('score');

/** The words each unit is written with, as regex alternatives. */
const UNIT_WORDS: ReadonlyArray<readonly [string, QuantityUnit]> = [
  // Before the distances: the first alternative that fits is taken.
  [
    'kph|mph|(?:km|kilomet(?:re|er)s?|mi|miles?)(?:\\s?\\/\\s?|\\s(?:per|an)\\s)(?:h|hr|hour)',
    unitOf('speed'),
  ],
  ['km|kms|k|kilomet(?:re|er)s?', KILOMETRES],
  ['mi|miles?', MILES],
  ['m|met(?:re|er)s?', METRES],
  ['h|hrs?|hours?', HOURS],
  ['min|mins|minutes?', MINUTES],
  ['s|secs?|seconds?', SECONDS],
  ['bpm|beats?', BPM],
  ['%|percent|per\\scent', PERCENT],
  ['runs?|sessions?|workouts?', RUNS],
  ['x|×|reps?|repeats?|repetitions?|sets?|intervals', unitOf('reps')],
  ['days?', DAYS],
  ['weeks?', WEEKS],
  ['months?', MONTHS],
  ['years?', YEARS],
  ['ms|milliseconds?', MILLISECONDS],
];
const UNIT_PATTERNS = UNIT_WORDS.map(
  ([words, unit]) => [new RegExp(`^(?:${words})$`, 'i'), unit] as const,
);

/** Words that may stand between a number and what it counts: "4 easy runs", "two more rest days". */
const FILLERS =
  'more|extra|additional|other|further|total|full|whole|consecutive|straight|easy|steady|hard|quality|long|short|rest|' +
  'recovery|running|training|threshold|tempo|key|weekly';

/** The unit right after a number: "10 km", "10-minute", "4 easy runs", "5th week". */
const UNIT_AFTER = new RegExp(
  `^(?:st|nd|rd|th)?[\\s-]?(?:(?:${FILLERS})[\\s-]){0,2}(${UNIT_WORDS.map(([w]) => w).join('|')})(?![A-Za-z])`,
  'i',
);

/** The scale of a score: "55/100", "55 out of 100". */
const SCALE_AFTER = /^\s?(?:\/|out\sof)\s?100(?!\d|[.,]\d)/i;

const KM_WORD = 'km|kms|kilomet(?:re|er)s?';
const MILE_WORD = 'mi|miles?';
/** What makes minutes a pace: "5 min/km", "5 minutes per mile", "90 s a lap", "5-minute kilometres". */
const PACE_AFTER = new RegExp(
  `^(?:\\s?(?:\\/|per\\s|an?\\s|(?:for\\s)?(?:each|every)\\s)\\s?(?:(${KM_WORD})|(${MILE_WORD})|lap|400\\s?m(?:et(?:re|er)s?)?)|` +
    `[\\s-](?:(${KM_WORD})|(${MILE_WORD})))(?![A-Za-z])`,
  'i',
);
/** The distance after a bare number: "5/km", "5 per km" is five minutes. */
const BARE_PACE = /^\s?(?:\/|per\s)/i;

const ONES = ['one', 'two', 'three', 'four', 'five', 'six', 'seven', 'eight', 'nine'];
const TEENS = [
  'ten',
  'eleven',
  'twelve',
  'thirteen',
  'fourteen',
  'fifteen',
  'sixteen',
  'seventeen',
  'eighteen',
  'nineteen',
];
const TENS = ['twenty', 'thirty', 'forty', 'fifty', 'sixty', 'seventy', 'eighty', 'ninety'];

const WORD_VALUES: ReadonlyMap<string, number> = new Map([
  ...ONES.map((w, i) => [w, i + 1] as const),
  ...TEENS.map((w, i) => [w, i + 10] as const),
  ...TENS.map((w, i) => [w, (i + 2) * 10] as const),
]);

const BELOW_HUNDRED = `(?:(?:${TENS.join('|')})(?:[\\s-](?:${ONES.join('|')}))?|${[...TEENS, ...ONES].join('|')})`;

const DIGITS = '[-−]?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?';

/** A number in digits (group 1) or words: "7", "1,200", "8.7", "ten", "twenty-five", "one hundred and twenty". */
const NUMBER = new RegExp(
  `(${DIGITS})|\\b${BELOW_HUNDRED}(?:\\s(?:hundred|thousand)(?:(?:\\sand)?\\s${BELOW_HUNDRED})?)?\\b`,
  'gi',
);

/** Words between two numbers of one range: "7 to 8 km", "7–8 km"; "7-8 km" reads its dash as the second one's sign. */
const RANGE = /^\s?(?:-|–|—|to|or)\s?$/i;
const BETWEEN = /\bbetween\s$/i;
const AND = /^\sand\s$/i;

/** "week 5", but not "this week 32 ...", where the number is not the week's. No pointer is longer than 8 letters. */
const WEEK_BEFORE = /(?:\b([a-z]{1,20})\s)?\bweeks?\s$/i;
const WEEK_POINTERS: ReadonlySet<string> = new Set([
  'this',
  'last',
  'next',
  'per',
  'a',
  'each',
  'every',
  'one',
  'previous',
  'past',
]);
const LOOK_BACK = /\b(?:last|past|previous|prior)\s$/i;

/** "the 800s": rep distances in the plural, not seconds. */
const REP_DISTANCES: ReadonlySet<number> = new Set([200, 300, 400, 600, 800, 1000, 1200, 1600]);

/**
 * The engine's own averaging windows: 7 days (ATL), 28 (ACWR) and 42 (CTL). "Your 42-day fitness"
 * names the method, and "the last two weeks" a period; neither is a claim a fact has to back.
 */
const METHOD_WINDOW_DAYS: ReadonlySet<number> = new Set([7, 28, 42]);
const LOOK_BACK_DAYS: ReadonlySet<number> = new Set([...METHOD_WINDOW_DAYS, 14]);
const LOOK_BACK_WEEKS: ReadonlySet<number> = new Set([1, 2, 4, 6]);

/** Below this a number word without a unit is ordinary language ("one of", "two things"). Engineering default. */
const LOOSE_WORD_BELOW = 11;

/** How far a reply may round a fact it restates in another unit ("3 hours" for 176 minutes). Engineering default. */
const CONVERTED_TOLERANCE = 0.05;
const EPSILON = 1e-9;

/** How much text after a number is read: more than the longest unit with its fillers, or pace distance. */
export const AFTER_WINDOW = 64;
/** How much text before a number is read: more than the longest "previous weeks ". */
const BEFORE_WINDOW = 40;

/** One stated quantity: `value` in `unit` (null for a bare number), written with `decimals` decimals. */
export interface Quantity {
  text: string;
  value: number;
  decimals: number;
  unit: QuantityUnit | null;
  isWord: boolean;
  /** Names an averaging or look-back window instead of stating a number. */
  isWindow: boolean;
}

const COUNTED: ReadonlySet<QuantityKind> = new Set(['days', 'weeks', 'runs', 'reps']);

/** A small number word that counts nothing the facts could hold: "one of", "two things", "one easy day". */
export function isLooseWord(q: Quantity): boolean {
  if (!q.isWord) return false;
  return q.unit === null ? q.value < LOOSE_WORD_BELOW : q.value === 1 && COUNTED.has(q.unit.kind);
}

const PACES: ReadonlySet<QuantityKind> = new Set(['pacePerKm', 'pacePerMi', 'pacePerLap']);

/** The seconds of a pace, or null when `q` is none. A pace is compared to the second, never rounded. */
export function paceSeconds(q: { value: number; unit: QuantityUnit | null }): number | null {
  return q.unit && PACES.has(q.unit.kind) ? Math.abs(q.value) * q.unit.factor * 60 : null;
}

/** True when two paces are the same to the second. */
export const samePace = (a: number, b: number) => Math.abs(a - b) <= 0.5 + EPSILON;

const near = (a: number, b: number, tolerance: number) =>
  Math.abs(Math.abs(a) - Math.abs(b)) <= tolerance;

/** True when `stated` is the same quantity as `fact`, at the precision `stated` is written with. */
export function restates(
  stated: Quantity,
  fact: { value: number; unit: QuantityUnit | null },
): boolean {
  const written = 0.5 * 10 ** -stated.decimals + EPSILON;
  const from = stated.unit;
  const to = fact.unit;
  if (from === null) return near(stated.value, fact.value, written);
  // A score out of 100 is a bare score in the facts.
  if (to === null) return from.kind === 'score' && near(stated.value, fact.value, written);
  if (from.kind === 'percent' && to.kind === 'ratio') {
    return near(stated.value, fact.value * 100, written);
  }
  // "5 seconds faster" restates a change of 5 seconds per km.
  const same = from.kind === to.kind || (from.kind === 'minutes' && PACES.has(to.kind));
  if (!same) return false;
  const pace = paceSeconds(stated);
  if (pace !== null) return samePace(pace, paceSeconds(fact) ?? 0);
  if (from.factor === to.factor) return near(stated.value, fact.value, written);
  const base = fact.value * to.factor;
  return near(
    stated.value * from.factor,
    base,
    Math.min(written * from.factor, Math.abs(base) * CONVERTED_TOLERANCE + EPSILON),
  );
}

/** A quantity still being read: where its number and its unit end. */
interface Found {
  start: number;
  numberEnd: number;
  end: number;
  quantity: Quantity;
}

function wordValue(text: string): number {
  let total = 0;
  for (const word of text.toLowerCase().split(/[\s-]/)) {
    if (word === 'hundred') total *= 100;
    else if (word === 'thousand') total *= 1000;
    else total += WORD_VALUES.get(word) ?? 0;
  }
  return total;
}

function unitNamed(word: string): QuantityUnit | null {
  return UNIT_PATTERNS.find(([pattern]) => pattern.test(word))?.[1] ?? null;
}

const textBefore = (text: string, end: number) => text.slice(Math.max(0, end - BEFORE_WINDOW), end);

function findQuantity(text: string, m: RegExpMatchArray): Found {
  const start = m.index ?? 0;
  const digits = m[1] ?? '';
  const cleaned = digits.replaceAll(',', '').replace('−', '-');
  const value = digits === '' ? wordValue(m[0]) : Number(cleaned);
  const numberEnd = start + m[0].length;
  const before = textBefore(text, start);
  const after = UNIT_AFTER.exec(text.slice(numberEnd, numberEnd + AFTER_WINDOW));
  const afterText = after?.[0] ?? '';

  let unit: QuantityUnit | null = null;
  if (after) {
    const repDistance = afterText.toLowerCase() === 's' && REP_DISTANCES.has(value);
    unit = repDistance ? METRES : unitNamed(after[1]);
  } else {
    const weekLabel = WEEK_BEFORE.exec(before);
    if (weekLabel && !WEEK_POINTERS.has((weekLabel[1] ?? '').toLowerCase())) unit = WEEKS;
  }

  const lookBack = LOOK_BACK.test(before);
  const isWindow =
    unit?.kind === 'days'
      ? (lookBack && LOOK_BACK_DAYS.has(value)) ||
        (METHOD_WINDOW_DAYS.has(value) && afterText.slice(1).toLowerCase() === 'day')
      : unit?.kind === 'weeks' && lookBack && LOOK_BACK_WEEKS.has(value);

  let end = numberEnd + afterText.length;
  const rest = text.slice(end, end + AFTER_WINDOW);
  const scale = after ? null : SCALE_AFTER.exec(rest);
  const pace =
    unit?.kind === 'minutes' || (!after && BARE_PACE.test(rest)) ? PACE_AFTER.exec(rest) : null;
  if (scale) {
    unit = SCORE;
    end += scale[0].length;
  } else if (pace) {
    const kind = pace[1] || pace[3] ? 'pacePerKm' : pace[2] || pace[4] ? 'pacePerMi' : 'pacePerLap';
    unit = unitOf(kind, unit?.factor ?? 1);
    end += pace[0].length;
  }

  return {
    start,
    numberEnd,
    end,
    quantity: {
      text: m[0],
      value,
      decimals: (cleaned.split('.')[1] ?? '').length,
      unit,
      isWord: digits === '',
      isWindow,
    },
  };
}

/** "1 hour 20 minutes", "1h20" and "5 min 30 s" as one time; null when `a` and `b` are not one. */
function compoundTime(text: string, a: Found, b: Found): Found | null {
  const gap = text.slice(a.end, b.start);
  const big = a.quantity.unit;
  const small = b.quantity.unit ?? (gap === '' && big === HOURS ? MINUTES : null);
  if (big?.kind !== 'minutes' || !small || small.factor >= big.factor) return null;
  // "5 min 30 s per km" is one pace.
  if (small.kind !== 'minutes' && !PACES.has(small.kind)) return null;
  if (gap.trim() !== '' && !AND.test(gap)) return null;
  return {
    start: a.start,
    numberEnd: b.numberEnd,
    end: b.end,
    quantity: {
      text: text.slice(a.start, b.end).trim(),
      value: (a.quantity.value * big.factor + b.quantity.value * small.factor) / small.factor,
      decimals: b.quantity.decimals,
      unit: small,
      isWord: false,
      isWindow: false,
    },
  };
}

/** True when bare number `a` shares the unit of `b`: "7 to 8 km", "between 7 and 8 km". */
function isRange(text: string, a: Found, b: Found): boolean {
  if (a.quantity.unit !== null || b.quantity.unit === null || a.end !== a.numberEnd) return false;
  const gap = text.slice(a.end, b.start);
  return (
    RANGE.test(gap) ||
    (gap === '' && /^[-−]/.test(b.quantity.text)) ||
    (AND.test(gap) && BETWEEN.test(textBefore(text, a.start)))
  );
}

/** Every quantity `text` states, in order. Dates, clock times and names with digits must be taken out first. */
export function quantitiesIn(text: string): Quantity[] {
  const out: Found[] = [];
  // Right to left, so a range's first number finds the unit of the second.
  for (const m of [...text.matchAll(NUMBER)].reverse()) {
    const found = findQuantity(text, m);
    // The 100 of "55/100" and the 400 of "/400 m" belong to the number before them.
    while ((out.at(-1)?.start ?? found.end) < found.end) out.pop();
    const next = out.at(-1);
    const time = next ? compoundTime(text, found, next) : null;
    if (time) {
      out[out.length - 1] = time;
    } else if (next && isRange(text, found, next)) {
      out.push({ ...found, quantity: { ...found.quantity, unit: next.quantity.unit } });
    } else {
      out.push(found);
    }
  }
  return out.reverse().map((f) => f.quantity);
}
