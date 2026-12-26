/**
 * What Claude's text may quote on each path (#1144), as the number check reads it
 * (`number-check.ts`): the numbers its prompt gave it (`prompts.ts`,
 * `plan-facts.ts`) and the session's own, listed under the FACTS keys the check
 * knows the units of. Nothing here is a new calculation.
 *
 * Left out on purpose, so a sentence that quotes one is dropped:
 * - the names of runs: someone typed "20 miler", nothing measured it;
 * - most thresholds of the cached persona and the prompts ("20% hard", "a TSB of
 *   -30"): they are general knowledge, and as facts they would let through
 *   "add 20% next week". The phones drop them too.
 */
import type {
  Activity,
  ActivityMetrics,
  CoachContext,
  PlanWeek,
  RaceGoal,
  TrainingPlan,
  Units,
  WorkoutSuggestion,
} from '@stride/schemas';
import { danielsPaces } from '../science/daniels';
import { formatRaceTime, type GoalAssessment, goalDistanceM } from '../science/predictions';
import { formatPace } from '../science/util';
import { CLOCK } from './allowed-facts';
import { weekIntensityVsCaps } from './plan-visuals';
import { CONTEXT_RUNS_SHOWN } from './prompts';
import { describeSteps, flattenSteps } from './steps';

/** Facts by key; every value of a key has that key's unit. `scores` have none (CTL, VDOT, TSS). */
export type CheckFacts = Record<string, Array<string | number>>;

type Maybe<T> = T | null | undefined;

/** One bundle of facts; missing values are left out. */
function facts(
  entries: Record<string, ReadonlyArray<Maybe<string | number>> | undefined>,
): CheckFacts {
  const out: CheckFacts = {};
  for (const [key, values] of Object.entries(entries)) {
    const known = (values ?? []).filter((v) => v !== null && v !== undefined);
    if (known.length > 0) out[key] = known;
  }
  return out;
}

function merge(parts: readonly CheckFacts[]): CheckFacts {
  const all: CheckFacts = {};
  for (const part of parts) {
    for (const [key, values] of Object.entries(part)) {
      all[key] ??= [];
      all[key].push(...values);
    }
  }
  return all;
}

/** The FACTS document for the check: all `parts` together. Stride's prompts give paces and distances in km. */
export function checkDocument(...parts: CheckFacts[]): Record<string, unknown> {
  return { distance_unit: 'km', ...merge(parts) };
}

const minutes = (sec: Maybe<number>) => (sec === null || sec === undefined ? null : sec / 60);
const km = (m: Maybe<number>) => (m ? m / 1000 : null);

/**
 * The athlete's own words are theirs to hear back, except a clock time: the "3:30"
 * of "sub 3:30 marathon" would also let through "run at 3:30 per km".
 */
const typed = (words: Maybe<string>) => words?.replace(CLOCK, ' ');

/** The race: its name, date, distance and goal time. */
export function goalCheckFacts(goal: Maybe<RaceGoal>): CheckFacts {
  if (!goal) return {};
  return facts({
    date: [goal.date],
    title: [typed(goal.name)],
    distance: [km(goalDistanceM(goal))],
    time: [goal.goalTimeSec ? formatRaceTime(goal.goalTimeSec) : null],
    duration_min: [minutes(goal.goalTimeSec)],
  });
}

/** The numbers of `formatContext`. */
export function contextCheckFacts(ctx: Maybe<CoachContext>): CheckFacts {
  if (!ctx) return {};
  const { profile, fitness, weeklyDistribution: split, fitnessSeed: seed, heat, readiness } = ctx;
  const runs = ctx.recentActivities.slice(0, CONTEXT_RUNS_SHOWN);
  const own = facts({
    date: [ctx.generatedAt, ctx.today, ...runs.map((r) => r.date)],
    title: [typed(profile.goals)],
    steps: [profile.age ? `${profile.age} years` : null],
    days: [ctx.daysToRace],
    scores: [
      fitness?.ctl,
      fitness?.atl,
      fitness?.tsb,
      ctx.rampRatePerWeek,
      seed?.vdot,
      readiness && !readiness.insufficientData ? readiness.score : null,
      heat?.tempC,
      heat?.dewPointC,
      heat?.sumF,
      ...runs.map((r) => r.tss),
    ],
    acwr: [ctx.acwr?.acwr],
    // The key the check counts in percent. 80 is the easy share the prompt names as the target.
    aerobic_decoupling_pct: [
      ...(split ? [split.easyPct, split.moderatePct, split.hardPct, 80] : []),
      heat?.pct,
    ],
    distance: [ctx.weeklyVolumeKm, ...runs.map((r) => r.distanceKm)],
    duration_min: [
      seed?.weeklyMinutes,
      seed?.longestRunMin,
      ...runs.map((r) => minutes(r.durationSec)),
    ],
    runs: [seed?.runCount],
    // "Last 4 weeks".
    week: seed ? [4] : [],
    today_reasons: readiness?.reasons,
    avg_hr_bpm: runs.map((r) => r.avgHr),
    pace: runs.map((r) => (r.avgPaceSecPerKm ? formatPace(r.avgPaceSecPerKm) : null)),
  });
  return merge([own, goalCheckFacts(ctx.goal)]);
}

/** The numbers of `formatMetrics`: one run's own. */
export function activityCheckFacts(activity: Activity, m: ActivityMetrics): CheckFacts {
  const split = m.zoneDistribution;
  const pace = (sec: number | undefined) => (sec ? formatPace(sec) : null);
  return facts({
    date: [activity.startDateLocal ?? activity.startDate],
    distance: [km(m.distanceM)],
    duration_min: [minutes(m.durationSec)],
    scores: [m.tss, m.efficiencyFactor],
    intensity_factor: [m.intensityFactor],
    pace: [pace(m.averagePaceSecPerKm), pace(m.gradeAdjustedPaceSecPerKm)],
    avg_hr_bpm: [m.averageHr],
    aerobic_decoupling_pct: [
      m.aerobicDecouplingPct,
      // "<5% is good durability", as the prompt says next to it.
      m.aerobicDecouplingPct === undefined ? null : 5,
      split?.easyPct,
      split?.moderatePct,
      split?.hardPct,
    ],
  });
}

/** One session's own numbers. `units`: what its steps are written in. */
export function sessionCheckFacts(s: WorkoutSuggestion, units: Units = 'metric'): CheckFacts {
  const steps = s.steps ?? [];
  const ranges = flattenSteps(steps).flatMap((step) => step.paceRange ?? []);
  const paces = [
    s.targetPaceSecPerKm,
    ...ranges.flatMap((r) => [r.fastSecPerKm, r.slowSecPerKm]),
  ].filter((sec) => sec !== undefined);
  // A race's description holds its name as the athlete typed it (`typed`).
  const described = s.type === 'race' ? null : s.description;
  return facts({
    title: [s.title],
    steps: [steps.length > 0 ? describeSteps(steps, units) : described],
    distance: [km(s.targetDistanceM)],
    duration_min: [minutes(s.targetDurationSec)],
    scores: [s.targetTss, s.vdot],
    pace: [...new Set(paces.map(formatPace))],
  });
}

/** What a session's reason may quote: the session, its week's number, volume and focus, and the race. */
export function rationaleCheckFacts(
  s: WorkoutSuggestion,
  week: PlanWeek,
  goal: RaceGoal,
  units: Units,
): Record<string, unknown> {
  return checkDocument(
    sessionCheckFacts(s, units),
    facts({
      week: [week.weekNumber],
      week_focus: [week.focus],
      distance: [week.targetDistanceKm],
      scores: [week.targetTss],
    }),
    goalCheckFacts(goal),
  );
}

/** The plan prompts name every session but the easy ones. */
const UNNAMED: ReadonlySet<WorkoutSuggestion['type']> = new Set(['easy', 'recovery', 'rest']);

/** The numbers of the plan summary prompt's outline and Daniels facts. */
export function planCheckFacts(
  plan: TrainingPlan,
  opts: { vdot: number | null; units: Units; goalAssessment?: GoalAssessment | null },
): CheckFacts {
  const parts: CheckFacts[] = [facts({ weeks_total: [plan.weeks.length] })];
  if (opts.vdot !== null) {
    const p = danielsPaces(opts.vdot);
    parts.push(
      facts({
        scores: [opts.vdot],
        pace: [p.easy.fast, p.easy.slow, p.marathon, p.threshold, p.interval, p.repetition].map(
          (set) => formatPace(set.secPerKm),
        ),
        per_400m: [p.interval, p.repetition].map((set) => formatRaceTime(set.secPer400)),
      }),
    );
  }
  const goal = opts.goalAssessment;
  if (goal) {
    const times = [goal.goalTimeSec, goal.predictedTimeSec];
    parts.push(
      facts({
        scores: [goal.requiredVdot, goal.currentVdot],
        time: times.map((sec) => (sec ? formatRaceTime(sec) : null)),
        duration_min: times.map(minutes),
        today_reasons: [goal.rating === null ? goal.reason : null],
      }),
    );
  }
  for (const week of plan.weeks) {
    const caps = weekIntensityVsCaps(week);
    parts.push(
      facts({
        week: [week.weekNumber],
        week_focus: [week.focus],
        scores: [week.targetTss],
        distance: [
          week.targetDistanceKm,
          ...caps.zones.flatMap((z) => (z.sessionKm ? [z.sessionKm, z.capKm] : [])),
          caps.long?.km,
          caps.long?.capKm,
        ],
      }),
    );
    for (const day of week.days) {
      for (const s of day.sessions) {
        if (s.libraryId === undefined && UNNAMED.has(s.type)) continue;
        parts.push(sessionCheckFacts(s, opts.units));
      }
    }
  }
  return merge(parts);
}
