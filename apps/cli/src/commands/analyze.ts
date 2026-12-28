import {
  analyzeWorkout,
  buildCoachContext,
  computeActivityMetrics,
  DEMO_PROFILE,
  demoActivity,
  demoGoal,
  demoHistory,
  depsInHold,
  keptFlags,
} from '@stride/core';
import type { Activity, DailyLoad, RaceGoal as RaceGoalType } from '@stride/schemas';
import { coachDeps, getProfile, keptFor, loadApp, mostRecent, refNowIso } from '../app';
import {
  dim,
  errorMsg,
  heading,
  printAttribution,
  printDisclaimer,
  printFlags,
  printKept,
  printMetrics,
} from '../ui';

export async function analyzeCommand(opts: {
  demo?: boolean;
  id?: string;
  json?: boolean;
  note?: string;
}): Promise<void> {
  const app = loadApp();
  // #1279: kept first, so a stop is remembered also when there is nothing to analyze.
  const kept = await keptFor(app, opts);

  let activity: Activity | undefined;
  let profile = DEMO_PROFILE;
  let activities: Activity[];
  let goal: RaceGoalType | undefined;
  let dailyLoads: DailyLoad[] | undefined;

  if (opts.demo) {
    activity = demoActivity();
    activities = [...demoHistory(), activity];
    goal = demoGoal(refNowIso(app.config, true));
  } else {
    profile = await getProfile(app.store);
    activities = await app.store.loadActivities();
    if (activities.length === 0) {
      errorMsg('No activities stored. Run `stride sync` first, or try `stride analyze --demo`.');
      return;
    }
    activity = opts.id ? activities.find((a) => a.id === opts.id) : mostRecent(activities);
    if (!activity) {
      errorMsg(`Activity "${opts.id}" not found.`);
      return;
    }
    goal = (await app.store.loadGoal()) ?? undefined;
    dailyLoads = await app.store.loadDailyLoads();
  }

  const context = buildCoachContext({
    activities,
    profile,
    goal,
    // The athlete's LOCAL day of the run (day keys use startDateLocal).
    asOfDate: activity.startDateLocal ?? activity.startDate,
    dailyLoads,
  });
  const metrics = computeActivityMetrics(activity, profile);
  const analysis = await analyzeWorkout({
    activity,
    profile,
    context,
    note: opts.note,
    deps: depsInHold(coachDeps(app), kept),
  });
  const result = kept
    ? { ...analysis, flags: [...analysis.flags, ...keptFlags(kept, opts.note)] }
    : analysis;

  if (opts.json) {
    console.log(JSON.stringify({ metrics, analysis: result }, null, 2));
    return;
  }

  // Safety flags (esp. a STOP) go first so they can't be missed.
  printFlags(result.flags);
  printMetrics(activity, metrics);
  heading('Coach');
  console.log(`  ${result.explanation}`);
  printAttribution(activity);
  if (kept) printKept(kept, opts.note);
  printDisclaimer(result.disclaimer);
  if (!app.llm) dim('\n  (Set ANTHROPIC_API_KEY for richer, LLM-written analysis.)');
}
