/**
 * Plan progress (PLAN-030): match completed activities to planned sessions.
 *
 * This is the pure core matcher ENGINE-006 (#255) specifies, implemented to
 * that spec here so the local apps can track progress; ENGINE-006 then only
 * wires cloud ingestion and its override endpoint onto it.
 *
 * - A session can be matched by a run on its local date or one day either side
 *   ({@link MATCH_WINDOW_DAYS}). A race is run on its own day or not at all
 *   (#1280): it takes a run of its own local date only, a match made before
 *   that date is not kept, and marking it done before then has no effect.
 * - The closest pairing wins: the same day first, then the distance/duration
 *   closest to plan, then the closest intensity, then the earliest session.
 * - Intensity is a 3-level ladder (easy < moderate < hard): planned from the
 *   step structure (else the label/type), actual from the activity's zone
 *   distribution (`activityZoneSeconds`).
 * - `completed` needs ≥ {@link COMPLETED_MIN_RATIO} of the planned distance or
 *   duration at the planned intensity or harder; anything else that matches
 *   (≥ {@link PARTIAL_MIN_RATIO}, or a lower intensity) is `partial`. A session
 *   whose day has ended with no match is `missed`. `skipped` is user-only.
 * - One activity fulfils at most one session, and one session takes at most
 *   one activity. Activities are deduplicated by id, so re-ingesting one never
 *   double-counts, and matching the same inputs twice gives the same result.
 * - A prior result's matches whose activity is no longer in the input (pruned
 *   past the 7-day Strava cache) are kept as they were: that is what makes the
 *   progress durable.
 * - User overrides always win over the matcher (but see the race above).
 */
import {
  type Activity,
  AthleteProfile,
  type PlanProgress,
  type PlanProgressEntry,
  type PlanProgressOverride,
  type PlanProgressSummary,
  type PlanSessionStatus,
  type StepIntensity,
  type TrainingPlan,
  type WorkoutSuggestion,
  type WorkoutType,
} from '@stride/schemas';
import { addDays, daysBetween, toDateKey } from '../science/dates';
import { activityZoneSeconds } from '../science/zones';
import { sessionTotals } from './steps';

/**
 * Days either side of a session's date that a run may still fulfil it.
 * Engineering default from ENGINE-006 (#255): "same local date (±1 day window)".
 */
export const MATCH_WINDOW_DAYS = 1;

/**
 * Share of the planned distance or duration (whichever is higher) that counts
 * as `completed`. Engineering default from PLAN-030 (#603); no published source.
 */
export const COMPLETED_MIN_RATIO = 0.8;

/**
 * Least share of the planned distance or duration for a run to match the
 * session at all (as `partial`). Below it, the run does not fulfil the session.
 * Engineering default from PLAN-030 (#603); no published source.
 */
export const PARTIAL_MIN_RATIO = 0.4;

/**
 * Share of a session's time above easy at which it counts as moderate or hard
 * (see {@link intensityLevelOf}). Engineering default: 10% keeps strides
 * (a few × 20 s R in an easy run) easy while a 15-20 min tempo or a set of
 * intervals in a 45-60 min session is not. No published source.
 */
export const QUALITY_SHARE_MIN = 0.1;

/**
 * Credit a `partial` session gets in {@link summarizeProgress}'s adherence.
 * Engineering default; no published source.
 */
export const PARTIAL_CREDIT = 0.5;

/** Sport types that can fulfil a running session. */
export const MATCHABLE_SPORTS: ReadonlySet<Activity['sportType']> = new Set([
  'run',
  'trail_run',
  'treadmill_run',
]);

/** Session intensity on a 3-level ladder: 0 easy, 1 moderate, 2 hard. */
export type IntensityLevel = 0 | 1 | 2;

/**
 * Step intensity → ladder level. Daniels E and the recovery modes are easy; M
 * and T sit around the moderate/threshold band (T pace is at threshold, the
 * polarized model's zone 2 to 3 boundary) so both count as moderate; I and R
 * are hard. Engineering default mapping onto the 3-zone buckets in
 * `science/zones.ts`.
 */
export const STEP_LEVEL: Record<StepIntensity, IntensityLevel> = {
  E: 0,
  jog: 0,
  walk: 0,
  rest: 0,
  M: 1,
  T: 1,
  I: 2,
  R: 2,
};

/** Workout type → ladder level, for sessions with no steps and no label. */
export const TYPE_LEVEL: Record<WorkoutType, IntensityLevel> = {
  easy: 0,
  long: 0,
  recovery: 0,
  rest: 0,
  cross_training: 0,
  tempo: 1,
  threshold: 1,
  race: 1,
  interval: 2,
  repetition: 2,
};

/**
 * The ladder level of a split of time: hard when the hard share is at least
 * {@link QUALITY_SHARE_MIN}, else moderate when the moderate + hard share is,
 * else easy. No time at all is easy.
 */
export function intensityLevelOf(split: {
  easy: number;
  moderate: number;
  hard: number;
}): IntensityLevel {
  const total = split.easy + split.moderate + split.hard;
  if (total <= 0) return 0;
  if (split.hard / total >= QUALITY_SHARE_MIN) return 2;
  if ((split.moderate + split.hard) / total >= QUALITY_SHARE_MIN) return 1;
  return 0;
}

/**
 * The planned intensity of a session: from its steps (time per step intensity,
 * via `sessionTotals`) when it has any, else its label (E 0, M/T 1, I/R 2),
 * else its workout type ({@link TYPE_LEVEL}).
 */
export function plannedIntensityLevel(session: WorkoutSuggestion): IntensityLevel {
  if (session.steps && session.steps.length > 0) {
    const { byIntensity } = sessionTotals(session.steps);
    const split = { easy: 0, moderate: 0, hard: 0 };
    for (const [intensity, amount] of Object.entries(byIntensity)) {
      const level = STEP_LEVEL[intensity as StepIntensity];
      const key = level === 2 ? 'hard' : level === 1 ? 'moderate' : 'easy';
      split[key] += amount.durationSec;
    }
    if (split.easy + split.moderate + split.hard > 0) return intensityLevelOf(split);
  }
  if (session.label) return STEP_LEVEL[session.label];
  return TYPE_LEVEL[session.type];
}

/** The actual intensity of an activity, from its easy/moderate/hard seconds. */
export function activityIntensityLevel(
  activity: Activity,
  profile: AthleteProfile,
): IntensityLevel {
  return intensityLevelOf(activityZoneSeconds(activity, profile));
}

/** A session key: `<date>.<index within the day>`, e.g. `2026-07-06.0`. */
export function sessionKey(date: string, index: number): string {
  return `${date}.${index}`;
}

/** One matchable planned session. */
export interface PlannedSession {
  key: string;
  date: string;
  index: number;
  session: WorkoutSuggestion;
}

/**
 * The plan's matchable sessions, by date then index: every dated session that
 * is not a rest day. `index` is the session's position in its day's `sessions`.
 */
export function planSessions(plan: TrainingPlan): PlannedSession[] {
  const out: PlannedSession[] = [];
  for (const week of plan.weeks) {
    for (const day of week.days) {
      day.sessions.forEach((session, index) => {
        const date = session.date ?? day.date;
        if (!date || session.type === 'rest') return;
        const key = toDateKey(date);
        out.push({ key: sessionKey(key, index), date: key, index, session });
      });
    }
  }
  return out.sort((a, b) => a.date.localeCompare(b.date) || a.index - b.index);
}

/** The compact facts about an activity the matcher uses. */
export interface ActivityFacts {
  id: string;
  /** Local date (YYYY-MM-DD). */
  date: string;
  startDate: string;
  distanceM: number;
  durationSec: number;
  /** Average pace (s/km, whole seconds); absent with no distance. */
  paceSecPerKm?: number;
  level: IntensityLevel;
}

export function activityFacts(activity: Activity, profile: AthleteProfile): ActivityFacts {
  const distanceM = Math.round(activity.distance);
  const durationSec = Math.round(activity.movingTime);
  return {
    id: activity.id,
    date: toDateKey(activity.startDateLocal ?? activity.startDate),
    startDate: activity.startDate,
    distanceM,
    durationSec,
    ...(distanceM > 0 && durationSec > 0
      ? { paceSecPerKm: Math.round(durationSec / (distanceM / 1000)) }
      : {}),
    level: activityIntensityLevel(activity, profile),
  };
}

/**
 * How much of a session a run covered: the higher of actual / planned distance
 * and actual / planned duration (either is enough, "distance or duration").
 * A session with neither target counts any run as fully covered (1).
 */
export function coverageRatio(
  session: WorkoutSuggestion,
  distanceM: number,
  durationSec: number,
): number {
  const ratios: number[] = [];
  if (session.targetDistanceM && session.targetDistanceM > 0) {
    ratios.push(distanceM / session.targetDistanceM);
  }
  if (session.targetDurationSec && session.targetDurationSec > 0) {
    ratios.push(durationSec / session.targetDurationSec);
  }
  return ratios.length > 0 ? Math.max(...ratios) : 1;
}

/** The result of pairing one activity with one session. */
export interface SessionMatch {
  key: string;
  status: Extract<PlanSessionStatus, 'completed' | 'partial'>;
  /** {@link coverageRatio} of the pair. */
  ratio: number;
  /** Days between the run and the session (0 or 1). */
  dayGap: number;
  plannedLevel: IntensityLevel;
  actualLevel: IntensityLevel;
}

const isRace = (planned: PlannedSession): boolean => planned.session.type === 'race';

/** Score one activity against one session; null when it cannot fulfil it. */
function pairActivity(facts: ActivityFacts, planned: PlannedSession): SessionMatch | null {
  const dayGap = Math.abs(daysBetween(planned.date, facts.date));
  // A jog on the day before a race is not the race (#1280).
  if (dayGap > (isRace(planned) ? 0 : MATCH_WINDOW_DAYS)) return null;
  const ratio = coverageRatio(planned.session, facts.distanceM, facts.durationSec);
  if (ratio < PARTIAL_MIN_RATIO) return null;
  const plannedLevel = plannedIntensityLevel(planned.session);
  // A race run to the end is done whatever its heart rate or pace says (#1164):
  // a marathon is run below the intensity a race is planned at. That takes the
  // distance on the day: hours on the feet are no finish when a runner drops out.
  const finished =
    isRace(planned) &&
    facts.distanceM >= COMPLETED_MIN_RATIO * (planned.session.targetDistanceM ?? Infinity);
  const hardEnough = finished || facts.level >= plannedLevel;
  const status = ratio >= COMPLETED_MIN_RATIO && hardEnough ? 'completed' : 'partial';
  return { key: planned.key, status, ratio, dayGap, plannedLevel, actualLevel: facts.level };
}

/**
 * The tie-break order of candidate pairs: same day first, then coverage
 * closest to 100%, then the closest intensity, then the earliest session, then
 * the earliest activity.
 */
function comparePairs(
  a: { match: SessionMatch; planned: PlannedSession; facts: ActivityFacts },
  b: { match: SessionMatch; planned: PlannedSession; facts: ActivityFacts },
): number {
  return (
    a.match.dayGap - b.match.dayGap ||
    Math.abs(1 - a.match.ratio) - Math.abs(1 - b.match.ratio) ||
    Math.abs(a.match.plannedLevel - a.match.actualLevel) -
      Math.abs(b.match.plannedLevel - b.match.actualLevel) ||
    a.planned.date.localeCompare(b.planned.date) ||
    a.planned.index - b.planned.index ||
    a.facts.startDate.localeCompare(b.facts.startDate) ||
    a.facts.id.localeCompare(b.facts.id)
  );
}

/**
 * The session one activity fulfils among `sessions`, or null. The same rules
 * and tie-breaks as {@link matchPlan}, for one activity on its own (a running
 * activity only; any other sport returns null).
 */
export function matchActivityToSession(
  activity: Activity,
  sessions: readonly PlannedSession[],
  profile: AthleteProfile,
): SessionMatch | null {
  if (!MATCHABLE_SPORTS.has(activity.sportType)) return null;
  const facts = activityFacts(activity, profile);
  const pairs = sessions
    .map((planned) => ({ planned, facts, match: pairActivity(facts, planned) }))
    .filter((p): p is typeof p & { match: SessionMatch } => p.match !== null)
    .sort(comparePairs);
  return pairs[0]?.match ?? null;
}

/**
 * A race was marked done before its day (#1280), as `asOfDate` or the mark's own
 * time tells. `setAt` can be in UTC: the race's day starts nowhere before 10:00
 * UTC on the day before (UTC+14), so a mark from before then is surely early.
 */
function markedDoneEarly(
  planned: PlannedSession,
  override: PlanProgressOverride,
  asOfDate: string,
): boolean {
  if (!isRace(planned) || override.action !== 'done') return false;
  return asOfDate < planned.date || override.setAt < `${addDays(planned.date, -1)}T10:00`;
}

/**
 * Whether `override` marks a race of `plan` done before its day, as of `asOf`
 * (ISO). {@link matchPlan} drops such a mark, so callers refuse it before it
 * replaces the runner's saved mark.
 */
export function markedTooEarly(
  plan: TrainingPlan,
  override: PlanProgressOverride,
  asOf: string,
): boolean {
  const planned = planSessions(plan).find((s) => s.key === override.key);
  return planned !== undefined && markedDoneEarly(planned, override, toDateKey(asOf));
}

export interface MatchPlanOptions {
  /** The athlete's anchors, for each activity's intensity. Default: no anchors (all easy). */
  profile?: AthleteProfile;
  /** The stored progress, so matches of already-pruned activities are kept. */
  prior?: PlanProgress | null;
  /** Activities deleted upstream: their kept matches are dropped. */
  removedActivityIds?: Iterable<string>;
}

/**
 * Match a plan's sessions to activities as of `asOf` (ISO): see the module
 * comment for the rules. `overrides` are the user's; one per key (the latest
 * `setAt` wins) and only keys of this plan count. Deterministic: the same
 * inputs give the same output, and feeding the output back as `prior` with
 * the same activities gives it again.
 */
export function matchPlan(
  plan: TrainingPlan,
  activities: readonly Activity[],
  overrides: readonly PlanProgressOverride[],
  asOf: string,
  options: MatchPlanOptions = {},
): PlanProgress {
  const profile = options.profile ?? AthleteProfile.parse({});
  const asOfDate = toDateKey(asOf);
  const sessions = planSessions(plan);
  const keys = new Set(sessions.map((s) => s.key));

  const overrideByKey = new Map<string, PlanProgressOverride>();
  for (const o of [...overrides].sort((a, b) => a.setAt.localeCompare(b.setAt))) {
    if (keys.has(o.key)) overrideByKey.set(o.key, o);
  }
  // Dropped, not only passed over: it must not take effect by itself on the race's day.
  for (const s of sessions) {
    const o = overrideByKey.get(s.key);
    if (o && markedDoneEarly(s, o, asOfDate)) overrideByKey.delete(s.key);
  }
  const races = new Map(sessions.filter(isRace).map((s) => [s.key, s.date]));
  /** A race's match dated before the race was some other run's. */
  const matchedEarly = (e: PlanProgressEntry): boolean =>
    e.matchedAt !== undefined && toDateKey(e.matchedAt) < (races.get(e.key) ?? '');

  // Deduplicate by id (the last copy wins) and keep running activities only.
  const byId = new Map<string, Activity>();
  for (const a of activities) if (MATCHABLE_SPORTS.has(a.sportType)) byId.set(a.id, a);
  const removed = new Set(options.removedActivityIds ?? []);

  const prior = options.prior?.planId === plan.id ? options.prior : null;
  const priorByKey = new Map((prior?.entries ?? []).map((e) => [e.key, e]));

  // Kept matches: the activity is gone from the input (pruned) but was not
  // deleted upstream, and no skip/unlink override has released the session.
  const kept = new Map<string, PlanProgressEntry>();
  for (const e of prior?.entries ?? []) {
    const action = overrideByKey.get(e.key)?.action;
    if (
      e.activityId !== undefined &&
      keys.has(e.key) &&
      !byId.has(e.activityId) &&
      !removed.has(e.activityId) &&
      !matchedEarly(e) &&
      action !== 'skipped' &&
      action !== 'unlink'
    ) {
      kept.set(e.key, e);
    }
  }

  const eligible = sessions.filter((s) => {
    const action = overrideByKey.get(s.key)?.action;
    return !kept.has(s.key) && action !== 'skipped' && action !== 'unlink';
  });
  const facts = [...byId.values()].map((a) => activityFacts(a, profile));
  const pairs = facts
    .flatMap((f) =>
      eligible.map((planned) => ({ planned, facts: f, match: pairActivity(f, planned) })),
    )
    .filter((p): p is typeof p & { match: SessionMatch } => p.match !== null)
    .sort(comparePairs);

  const matched = new Map<string, { match: SessionMatch; facts: ActivityFacts }>();
  const usedActivities = new Set<string>();
  for (const p of pairs) {
    if (matched.has(p.planned.key) || usedActivities.has(p.facts.id)) continue;
    matched.set(p.planned.key, { match: p.match, facts: p.facts });
    usedActivities.add(p.facts.id);
  }

  const entries: PlanProgressEntry[] = [];
  for (const s of sessions) {
    const action = overrideByKey.get(s.key)?.action;
    const base = { key: s.key, date: s.date, index: s.index };
    if (action === 'skipped') {
      entries.push({ ...base, status: 'skipped', source: 'user' });
      continue;
    }
    const keptEntry = kept.get(s.key);
    const hit = matched.get(s.key);
    let entry: PlanProgressEntry | undefined;
    if (keptEntry) {
      entry = keptEntry;
    } else if (hit) {
      const previous = priorByKey.get(s.key);
      entry = {
        ...base,
        status: hit.match.status,
        activityId: hit.facts.id,
        actualDistanceM: hit.facts.distanceM,
        actualDurationSec: hit.facts.durationSec,
        ...(hit.facts.paceSecPerKm !== undefined
          ? { actualPaceSecPerKm: hit.facts.paceSecPerKm }
          : {}),
        matchedAt:
          previous?.activityId === hit.facts.id && previous.matchedAt && !matchedEarly(previous)
            ? previous.matchedAt
            : asOf,
        source: 'matcher',
      };
    }
    if (action === 'done') {
      entries.push({ ...(entry ?? base), status: 'completed', source: 'user' });
    } else if (entry) {
      entries.push(entry);
    } else if (s.date < asOfDate) {
      entries.push({ ...base, status: 'missed', source: 'matcher' });
    }
  }

  return {
    planId: plan.id,
    updatedAt: asOf,
    entries,
    overrides: [...overrideByKey.values()].sort((a, b) => a.key.localeCompare(b.key)),
  };
}

/**
 * Session counts for `progress` against `plan` as of `asOf`. `pending` is every
 * matchable session with no decided status yet. Adherence is (completed +
 * {@link PARTIAL_CREDIT} × partial) / decided sessions, as a whole percent.
 */
export function summarizeProgress(
  plan: TrainingPlan,
  progress: PlanProgress | null,
  asOf: string,
): PlanProgressSummary {
  const sessions = planSessions(plan);
  const keys = new Set(sessions.map((s) => s.key));
  const entries =
    progress?.planId === plan.id ? progress.entries.filter((e) => keys.has(e.key)) : [];
  const count = (status: PlanSessionStatus) => entries.filter((e) => e.status === status).length;
  const completed = count('completed');
  const partial = count('partial');
  const missed = count('missed');
  const skipped = count('skipped');
  const decided = completed + partial + missed + skipped;
  return {
    planId: plan.id,
    asOf: toDateKey(asOf),
    total: sessions.length,
    completed,
    partial,
    missed,
    skipped,
    pending: sessions.length - decided,
    adherencePct:
      decided > 0 ? Math.round((100 * (completed + PARTIAL_CREDIT * partial)) / decided) : null,
  };
}

/** The Monday on or before `date` (YYYY-MM-DD). */
export function mondayOnOrBefore(date: string): string {
  const key = toDateKey(date);
  const weekday = new Date(`${key}T00:00:00Z`).getUTCDay(); // 0 = Sunday
  return addDays(key, -((weekday + 6) % 7));
}
