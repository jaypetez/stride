/**
 * The single-run spike as information about a run already done or planned: how
 * it compares with the longest run of the 30 days before it. The plan's own cap
 * (`guardrail-daniels.ts`) uses the same limit; this only informs.
 */
import type { Units } from '@stride/schemas';
import { addDays, toDateKey } from '../science/dates';
import {
  SINGLE_RUN_SPIKE_TOLERANCE_M,
  SINGLE_RUN_SPIKE_WINDOW_DAYS,
  singleRunLimitM,
} from './guardrail-daniels';

/** Engineering default: runs needed in the 30 days before, else there is nothing to compare with. */
export const RUN_SPIKE_MIN_RUNS = 3;
/** Above this multiple of the longest run: Frandsen et al. 2025's "moderate" spike (+30%). */
export const RUN_SPIKE_MODERATE_RATIO = 1.3;
/** Above this multiple: their "large" spike (more than double). */
export const RUN_SPIKE_LARGE_RATIO = 2;

/** What the evidence is, and is not. */
export const RUN_SPIKE_EVIDENCE =
  'From one large study that followed about 5,200 runners (Frandsen 2025). Injuries were more common after a run more than 10% longer than the longest of the 30 days before. It shows a link, not a cause, and it has better support than weekly load ratios.';

export interface RunDistance {
  /** Local day (YYYY-MM-DD or ISO). */
  date: string;
  distanceM: number;
}

export type RunSpikeStatus = 'usual' | 'longer' | 'much_longer' | 'double' | 'no_data';

export interface RunSpike {
  date: string;
  distanceM: number;
  status: RunSpikeStatus;
  word: string;
  /** The longest run of the 30 days before, and its day. */
  longestM: number | null;
  longestDate: string | null;
  /** Longer than this is a spike. */
  limitM: number | null;
  /** How much longer than the longest, whole percent (negative = shorter). */
  percentLonger: number | null;
  /** Runs in the 30 days before. */
  runs: number;
  sentence: string;
}

const WORDS: Record<RunSpikeStatus, string> = {
  usual: 'Usual',
  longer: 'Longer than usual',
  much_longer: 'Much longer than usual',
  double: 'More than double',
  no_data: 'Not enough data yet',
};

/** What to do after a spike, at the end of its sentence. */
const SPIKE_ADVICE = ', so keep the next days easy';

function distanceText(m: number, units: Units): string {
  return units === 'imperial' ? `${(m / 1609.344).toFixed(1)} mi` : `${(m / 1000).toFixed(1)} km`;
}

/**
 * Compares `run` with the runs of the 30 days before its day. Informational: it never changes a plan. While a check-in
 * rests today (`resting`) the sentence says nothing about the days to come.
 */
export function runSpike(
  run: RunDistance,
  history: readonly RunDistance[],
  units: Units = 'metric',
  resting = false,
): RunSpike {
  const date = toDateKey(run.date);
  const from = addDays(date, -SINGLE_RUN_SPIKE_WINDOW_DAYS);
  const prior = history
    .map((r) => ({ date: toDateKey(r.date), distanceM: r.distanceM }))
    .filter((r) => r.distanceM > 0 && r.date >= from && r.date < date);
  const base = { date, distanceM: run.distanceM, runs: prior.length };
  if (prior.length < RUN_SPIKE_MIN_RUNS) {
    return {
      ...base,
      status: 'no_data',
      word: WORDS.no_data,
      longestM: null,
      longestDate: null,
      limitM: null,
      percentLonger: null,
      sentence: `Only ${prior.length} run${prior.length === 1 ? '' : 's'} in the 30 days before (needs ${RUN_SPIKE_MIN_RUNS}), so there is nothing to compare this run with yet.`,
    };
  }
  // The latest of equally long runs.
  const longest = prior.reduce((a, b) =>
    b.distanceM > a.distanceM || (b.distanceM === a.distanceM && b.date > a.date) ? b : a,
  );
  const limitM = singleRunLimitM(longest.distanceM);
  const ratio = run.distanceM / longest.distanceM;
  const status: RunSpikeStatus =
    run.distanceM <= limitM + SINGLE_RUN_SPIKE_TOLERANCE_M
      ? 'usual'
      : ratio > RUN_SPIKE_LARGE_RATIO
        ? 'double'
        : ratio > RUN_SPIKE_MODERATE_RATIO
          ? 'much_longer'
          : 'longer';
  const percentLonger = Math.round((ratio - 1) * 100);
  const what = `This run of ${distanceText(run.distanceM, units)}`;
  const advice = resting ? '' : SPIKE_ADVICE;
  const than = `your longest of the 30 days before (${distanceText(longest.distanceM, units)})`;
  return {
    ...base,
    status,
    word: WORDS[status],
    longestM: longest.distanceM,
    longestDate: longest.date,
    limitM,
    percentLonger,
    sentence:
      status === 'usual'
        ? `${what} is ${ratio > 1 ? 'about as long as' : 'no longer than'} ${than}.`
        : `${what} is ${percentLonger}% longer than ${than}. Runs like this were followed by more injuries in a large study${advice}.`,
  };
}

/**
 * The longest-run check of the last `days` days: the biggest spike, else the longest run that has nothing to compare it
 * with yet (`no_data`), which is no all-clear. Null only when every run was as long as usual, or none was run.
 */
export function longestRunCheck(
  runs: readonly RunDistance[],
  asOf: string,
  units: Units = 'metric',
  days = 7,
  resting = false,
): RunSpike | null {
  const spike = recentRunSpike(runs, asOf, units, days, resting);
  if (spike !== null) return spike;
  const end = toDateKey(asOf);
  const from = addDays(end, -(days - 1));
  let longest: RunSpike | null = null;
  for (const r of runs) {
    const d = toDateKey(r.date);
    if (d < from || d > end || r.distanceM <= 0) continue;
    const s = runSpike(r, runs, units, resting);
    if (s.status !== 'no_data') continue;
    if (longest === null || s.distanceM > longest.distanceM) longest = s;
  }
  return longest;
}

/** The biggest spike among the runs of the last `days` days, or null when none was one. */
export function recentRunSpike(
  runs: readonly RunDistance[],
  asOf: string,
  units: Units = 'metric',
  days = 7,
  resting = false,
): RunSpike | null {
  const end = toDateKey(asOf);
  const from = addDays(end, -(days - 1));
  let worst: RunSpike | null = null;
  for (const r of runs) {
    const d = toDateKey(r.date);
    if (d < from || d > end) continue;
    const s = runSpike(r, runs, units, resting);
    if (s.status === 'usual' || s.status === 'no_data') continue;
    if (worst === null || (s.percentLonger as number) > (worst.percentLonger as number)) worst = s;
  }
  return worst;
}
