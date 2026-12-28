import {
  buildCoachContext,
  DEMO_PROFILE,
  demoActivity,
  demoGoal,
  demoHistory,
  demoPlanToday,
  demoWellness,
  detectRedFlags,
  heatConditionsError,
  keptFlags,
  loadPlanToday,
  localTodayKey,
  type PlanTodayView,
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
import { coachDeps, getProfile, keptFor, loadApp, refNowIso } from '../app';
import {
  dim,
  errorMsg,
  heading,
  printDisclaimer,
  printFlags,
  printKept,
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

  // #1279: kept first, so a stop is remembered also when there is nothing to suggest from.
  const kept = await keptFor(app, opts);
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
      if (kept) {
        const stops = detectRedFlags({ text: opts.note }).filter((f) => f.severity === 'stop');
        printFlags([...stops.map((f) => f.message), ...keptFlags(kept, opts.note)]);
        printKept(kept, opts.note);
      }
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
    ...(opts.demo ? {} : { today: localTodayKey(app.config) }),
    dailyLoads,
    wellness,
    conditions,
  });
  const suggested = await suggestNextWorkout({
    context,
    profile,
    note: opts.note,
    hold: kept?.hold,
    deps: coachDeps(app),
  });
  const workout = kept
    ? { ...suggested, flags: [...suggested.flags, ...keptFlags(kept, opts.note)] }
    : suggested;

  // PLAN-033: today's planned session after breaks, illness and readiness (read-only).
  const planOpts = { note: opts.note, readiness: context.readiness ?? null, wellness };
  const planToday = opts.demo
    ? demoPlanToday(asOfDate, planOpts)
    : await loadPlanToday(
        app.store,
        asOfDate,
        { ...planOpts, ...(kept ? { kept } : {}) },
        app.config,
      );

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
          planToday,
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
  if (kept) printKept(kept, opts.note);
  if (planToday) printPlanToday(planToday);
  printDisclaimer(workout.disclaimer);
  if (!app.llm) dim('\n  (Set ANTHROPIC_API_KEY for an LLM-written rationale.)');
}

function sessionWords(s: PlanTodayView['today']): string {
  if (!s || s.length === 0) return 'Rest';
  return s
    .map((x) => {
      if (x.type === 'rest') return 'Rest';
      const km = x.targetDistanceM ? `, ${(x.targetDistanceM / 1000).toFixed(1)} km` : '';
      return `${x.title}${km}`;
    })
    .join(' + ');
}

/** PLAN-033: today's planned session, and what a break, illness or readiness changed and why. */
export function printPlanToday(v: PlanTodayView): void {
  heading("Today's plan");
  if (v.halted && v.illness === 'cardiac') {
    console.log('  Halted: no training plan until a clinician has cleared you.');
  } else if (v.halted) {
    // A kept answer (#1279): the reasons below say how it ends.
    console.log('  Rest');
  } else if (v.planned === null) {
    console.log('  Today is outside your plan.');
  } else if (v.changes.length === 0 && v.reasons.length === 0) {
    console.log(`  ${sessionWords(v.today)} (as planned)`);
  } else {
    console.log(`  Planned: ${sessionWords(v.planned)}`);
    console.log(`  Now:     ${sessionWords(v.today)}`);
    if (v.deferred) {
      console.log(
        v.deferred.to
          ? `  Deferred: ${v.deferred.title} moves to ${v.deferred.to} (deferral ${v.deferred.count}).`
          : `  Dropped: ${v.deferred.title}, not made up.`,
      );
    }
  }
  for (const r of v.reasons) console.log(`  - ${r}`);
  for (const c of v.changes.filter((x) => x.date !== v.date).slice(0, 7)) {
    dim(`  ${c.date}: ${c.before} -> ${c.after}`);
  }
}
