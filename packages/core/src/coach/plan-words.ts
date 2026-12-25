/** Plain words for dates and distances in plan messages (no ISO dates, no jargon). */
import type { WorkoutSuggestion } from '@stride/schemas';
import { daysBetween, toDateKey } from '../science/dates';

const WEEKDAYS = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
/** A Monday. */
const MONDAY = '2024-01-01';

/** "Tue 3 Mar" for a date key. */
export function plainDate(date: string): string {
  const key = toDateKey(date);
  const weekday = ((daysBetween(MONDAY, key) % 7) + 7) % 7;
  const [, m, d] = key.split('-').map(Number);
  return `${WEEKDAYS[weekday]} ${d} ${MONTHS[(m as number) - 1]}`;
}

/** "marathon", "half marathon", or km with at most one decimal ("10 km", "16.1 km"). */
export function formatDistanceWords(distanceM: number): string {
  if (Math.abs(distanceM - 42195) <= 100) return 'marathon';
  if (Math.abs(distanceM - 21097.5) <= 100) return 'half marathon';
  const km = (distanceM / 1000).toFixed(1);
  return `${km.endsWith('.0') ? km.slice(0, -2) : km} km`;
}

const SESSION_WORDS: Record<WorkoutSuggestion['type'], string> = {
  easy: 'easy run',
  long: 'long run',
  recovery: 'recovery run',
  tempo: 'tempo run',
  threshold: 'threshold run',
  interval: 'interval run',
  repetition: 'fast repeats',
  race: 'race',
  rest: 'rest day',
  cross_training: 'cross-training',
};

/** A session in plain words, lower case ("threshold run"): the title of a session is its workout notation. */
export function sessionWords(s: Pick<WorkoutSuggestion, 'type' | 'label'>): string {
  if (s.type === 'tempo' && s.label === 'M') return 'marathon-pace run';
  return SESSION_WORDS[s.type];
}
