import {
  buildCoachContext,
  DEMO_PROFILE,
  demoActivity,
  demoGoal,
  demoHistory,
  demoWellness,
  heatConditionsError,
  restingHrTrend,
  suggestNextWorkout,
  upsertWellnessDay,
} from '@stride/core';
import type {
  Activity,
  AthleteProfile,
  DailyLoad,
  RaceGoal as RaceGoalType,
  WellnessDay,
} from '@stride/schemas';
import { coachDeps, getProfile, loadApp, refNowIso } from '../app';
import {
  dim,
  errorMsg,
  heading,
  printDisclaimer,
  printFlags,
  printReadiness,
  printWorkout,
} from '../ui';
import { parseRhr } from './wellness';

const NUMBER_RE = /^-?\d+(?:\.\d+)?$/;

/**
 * Parse `--temp` / `--dewpoint` (RACE-022). Both or neither: one without the
 * other is an error, as is a dew point above the temperature.
 */
export function parseConditions(
  temp: string | undefined,
  dewpoint: string | undefined,
): { conditions?: { tempC: number; dewPointC: number } } | { error: string } {
  if (temp === undefined && dewpoint === undefined) return {};
  if (temp === undefined || dewpoint === undefined) {
    return { error: '--temp and --dewpoint must be given together (both in °C).' };
  }
  const tempC = NUMBER_RE.test(temp.trim()) ? Number(temp.trim()) : Number.NaN;
  const dewPointC = NUMBER_RE.test(dewpoint.trim()) ? Number(dewpoint.trim()) : Number.NaN;
  const error = heatConditionsError(tempC, dewPointC);
  return error ? { error } : { conditions: { tempC, dewPointC } };
}

export async function nextCommand(opts: {
  demo?: boolean;
  json?: boolean;
  note?: string;
  /** Today's resting HR (RACE-023): saved as today's check-in (demo: in memory only). */
  rhr?: string;
  /** Today's air temperature, °C (RACE-022): heat-adjusts target paces. Not stored. */
  temp?: string;
  /** Today's dew point, °C (RACE-022). Not stored. */
  dewpoint?: string;
}): Promise<void> {
  const app = loadApp();
  const asOfDate = refNowIso(app.config, opts.demo);
  let todayRhr: number | undefined;
  if (opts.rhr !== undefined) {
    const parsed = parseRhr(opts.rhr);
    if ('error' in parsed) {
      errorMsg(parsed.error);
      return;
    }
    todayRhr = parsed.bpm;
  }
  const parsedConditions = parseConditions(opts.temp, opts.dewpoint);
  if ('error' in parsedConditions) {
    errorMsg(parsedConditions.error);
    return;
  }
  const { conditions } = parsedConditions;
  const today = asOfDate.slice(0, 10);

  let profile: AthleteProfile = DEMO_PROFILE;
  let activities: Activity[];
  let goal: RaceGoalType | undefined;
  let dailyLoads: DailyLoad[] | undefined;
  let wellness: WellnessDay[];

  if (opts.demo) {
    activities = [...demoHistory(), demoActivity()];
    goal = demoGoal(asOfDate);
    // Demo is read-only: today's reading joins the bundled series in memory.
    wellness =
      todayRhr === undefined
        ? demoWellness(asOfDate)
        : upsertWellnessDay(demoWellness(asOfDate), { date: today, restingHr: todayRhr });
  } else {
    profile = await getProfile(app.store);
    activities = await app.store.loadActivities();
    dailyLoads = await app.store.loadDailyLoads();
    // The durable daily-load series can still drive a suggestion after the raw
    // 7-day cache has expired, so only bail when we have neither.
    if (activities.length === 0 && dailyLoads.length === 0) {
      errorMsg('No activities stored. Run `stride sync` first, or try `stride next --demo`.');
      return;
    }
    goal = (await app.store.loadGoal()) ?? undefined;
    wellness =
      todayRhr === undefined
        ? await app.store.loadWellness()
        : await app.store.upsertWellness({ date: today, restingHr: todayRhr });
  }

  const context = buildCoachContext({
    activities,
    profile,
    goal,
    asOfDate,
    dailyLoads,
    wellness,
    conditions,
  });
  const workout = await suggestNextWorkout({
    context,
    profile,
    note: opts.note,
    deps: coachDeps(app),
  });

  if (opts.json) {
    console.log(
      JSON.stringify(
        {
          fitness: context.fitness,
          acwr: context.acwr,
          weeklyDistribution: context.weeklyDistribution,
          goal: context.goal,
          daysToRace: context.daysToRace,
          planPhase: context.planPhase,
          readiness: context.readiness ?? null,
          heat: context.heat ?? null,
          workout,
        },
        null,
        2,
      ),
    );
    return;
  }

  // Safety flags (esp. a STOP) go first so they can't be missed.
  printFlags(workout.flags);

  heading('Current form');
  if (context.fitness) {
    console.log(
      `  CTL ${context.fitness.ctl} (fitness) · ATL ${context.fitness.atl} (fatigue) · TSB ${context.fitness.tsb} (form)`,
    );
  }
  if (context.acwr) console.log(`  ACWR ${context.acwr.acwr} (${context.acwr.flag})`);
  if (context.weeklyDistribution) {
    const d = context.weeklyDistribution;
    console.log(
      `  Last 7 days: ${context.weeklyVolumeKm} km · ${d.easyPct}% easy / ${d.hardPct}% hard`,
    );
  }

  if (context.readiness) printReadiness(context.readiness, restingHrTrend(wellness, asOfDate));

  if (context.goal?.date && context.daysToRace !== undefined) {
    const phase = context.planPhase ? `, ${context.planPhase} phase` : '';
    console.log(
      `  Goal: ${context.goal.name ?? context.goal.distance} on ${context.goal.date} (${context.daysToRace} days${phase})`,
    );
  }

  printWorkout(workout);
  printDisclaimer(workout.disclaimer);
  if (!app.llm) dim('\n  (Set ANTHROPIC_API_KEY for an LLM-written rationale.)');
}
