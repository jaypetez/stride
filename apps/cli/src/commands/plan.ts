import { mkdir, writeFile } from 'node:fs/promises';
import path from 'node:path';
import {
  BUILD_MAX_WEEKS,
  BUILD_MIN_WEEKS,
  buildCoachContext,
  CustomDistanceM,
  DEMO_PROFILE,
  demoCurrentVdot,
  demoHistory,
  demoPlanGoalAssessment,
  EXTRA_LONG_RUN_MAY_BE_SHORTER,
  EXTRA_LONG_RUN_STOP,
  FIT_WORKOUT_INSTRUCTIONS,
  formatRaceTime,
  GoalTimeSec,
  generatePlan,
  isHeldOn,
  keptFlags,
  loadCurrentVdot,
  loadLongRunsReplaced,
  loadLongRunsWait,
  loadPlanGoalAssessment,
  loadReplacedPlan,
  PLAN_RACE_CHOICES,
  type PlanGoalAssessment,
  type PlanGoalErrorCode,
  pacesProvenance,
  parseRaceTime,
  planAsHeld,
  planFitWorkouts,
  planToIcs,
  resolvePlanGoal,
  seedSummary,
} from '@stride/core';
import {
  type Activity,
  type AthleteProfile,
  type DailyLoad,
  IsoDate,
  type PlanPreferencesInput,
  type RaceDistance,
  type RaceGoal as RaceGoalType,
  type Units,
} from '@stride/schemas';
import { coachDeps, getProfile, keptFor, loadApp, refNowIso, todayIso } from '../app';
import {
  dim,
  errorMsg,
  type PrintPlanOptions,
  printDisclaimer,
  printFlags,
  printKept,
  printPlan,
  success,
  warn,
} from '../ui';

/** PLAN-025: goal-resolution errors in the CLI's own flag names. */
const CLI_GOAL_ERRORS: Record<PlanGoalErrorCode, string> = {
  'build-has-no-race': 'A --build plan has no race; drop --goal-time/--distance-m.',
  'distance-needs-custom': '--distance-m needs --race custom.',
  'custom-needs-distance': 'A custom race needs --distance-m <meters> (e.g. --distance-m 15000).',
  'race-in-the-past': '--date is in the past; give the date of a race that is still to come.',
  'invalid-preferences':
    'Invalid availability: --run-days is 3-7 and at least 3 days must be free.',
};

const WEEKDAYS = ['mon', 'tue', 'wed', 'thu', 'fri', 'sat', 'sun'] as const;

/** PLAN-026: `--long-run-day` as 1 (Monday) .. 7 (Sunday): `mon`..`sun`, a full name, or 1-7. */
export function parseWeekday(value: string): number | null {
  const v = value.trim().toLowerCase();
  if (/^[1-7]$/.test(v)) return Number(v);
  const i = WEEKDAYS.findIndex((d) => v.length >= 3 && d === v.slice(0, 3));
  if (i < 0) return null;
  const full = ['monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday', 'sunday'];
  return v.length === 3 || full[i]?.startsWith(v) ? i + 1 : null;
}

/** PLAN-025: the one-line goal rating printed above the plan (null = nothing to say). */
export function goalAssessmentLine(a: PlanGoalAssessment): string | null {
  if (a.rating === null || a.goalTimeSec === undefined || a.predictedTimeSec === undefined) {
    return null;
  }
  const goal = formatRaceTime(a.goalTimeSec);
  const predicted = formatRaceTime(a.predictedTimeSec);
  const base = `Goal ${goal}: ${a.rating} (prediction ${predicted}, needs VDOT ${a.requiredVdot}, now ${a.currentVdot})`;
  return a.suggestedGoalSec !== undefined
    ? `${base}. Consider ${formatRaceTime(a.suggestedGoalSec)} instead.`
    : `${base}.`;
}

export async function planCommand(opts: {
  demo?: boolean;
  /** MVP-026: a no-race "build my fitness" plan (4-16 weeks). */
  build?: boolean;
  race?: string;
  /** PLAN-025: custom race distance in meters (with `--race custom`). */
  distanceM?: string;
  /** PLAN-025: goal finish time, `h:mm:ss` or `mm:ss`. */
  goalTime?: string;
  /** PLAN-026: run days a week, 3-7 (stored with the goal). */
  runDays?: string;
  /** PLAN-026: the long-run day, `mon`..`sun` or 1-7 (stored with the goal). */
  longRunDay?: string;
  /** #1219: long runs of 28-32 km in a marathon plan (stored with the goal). */
  extraLongRuns?: boolean;
  weeks?: string;
  start?: string;
  date?: string;
  json?: boolean;
  note?: string;
  /** RACE-025: also write the plan as an iCalendar (.ics) file to this path. */
  ics?: string;
  /** PLAN-046: print only this week of the plan (1-based). */
  week?: string;
  /** PLAN-046: distances and paces in miles (printed plan and calendar). */
  miles?: boolean;
  /** PLAN-068: write a Garmin FIT workout file per session with steps into this directory. */
  fitWorkouts?: string;
}): Promise<void> {
  const app = loadApp();

  let weekFilter: number | undefined;
  if (opts.week !== undefined) {
    const n = Number(opts.week);
    if (!Number.isInteger(n) || n < 1) {
      errorMsg(`Invalid --week "${opts.week}"; expected a week number (1, 2, ...).`);
      return;
    }
    weekFilter = n;
  }

  // Validate user-supplied dates BEFORE planning: garbage would otherwise
  // become NaN-NaN-NaN dates in a persisted plan.
  for (const [flag, value] of [
    ['--start', opts.start],
    ['--date', opts.date],
  ] as const) {
    if (value !== undefined && !IsoDate.safeParse(value).success) {
      errorMsg(`Invalid ${flag} "${value}"; expected a real date in YYYY-MM-DD format.`);
      return;
    }
  }

  const build = opts.build === true;
  if (build && (opts.race !== undefined || opts.date !== undefined)) {
    errorMsg('A --build plan has no race; drop --race/--date (or omit --build for a race plan).');
    return;
  }
  if (opts.race !== undefined && !(PLAN_RACE_CHOICES as readonly string[]).includes(opts.race)) {
    errorMsg(`Unknown race "${opts.race}". Choose one of: ${PLAN_RACE_CHOICES.join(', ')}.`);
    return;
  }
  let goalTimeSec: number | undefined;
  if (opts.goalTime !== undefined) {
    const sec = parseRaceTime(opts.goalTime);
    if (sec === null || !GoalTimeSec.safeParse(sec).success) {
      errorMsg(`Invalid --goal-time "${opts.goalTime}"; expected h:mm:ss or mm:ss (e.g. 41:00).`);
      return;
    }
    goalTimeSec = sec;
  }
  let customDistanceM: number | undefined;
  if (opts.distanceM !== undefined) {
    const m = Number(opts.distanceM);
    if (opts.distanceM.trim() === '' || !CustomDistanceM.safeParse(m).success) {
      errorMsg(`Invalid --distance-m "${opts.distanceM}"; expected meters, e.g. 15000.`);
      return;
    }
    customDistanceM = m;
  }
  // PLAN-026: availability (PLAN-021), merged over the stored preferences.
  const preferences: PlanPreferencesInput = {};
  if (opts.runDays !== undefined) {
    const n = Number(opts.runDays);
    if (!Number.isInteger(n) || n < 3 || n > 7) {
      errorMsg(`Invalid --run-days "${opts.runDays}"; expected a whole number from 3 to 7.`);
      return;
    }
    preferences.runDaysPerWeek = n;
  }
  if (opts.longRunDay !== undefined) {
    const day = parseWeekday(opts.longRunDay);
    if (day === null) {
      errorMsg(`Invalid --long-run-day "${opts.longRunDay}"; expected mon..sun or 1-7.`);
      return;
    }
    preferences.longRunDay = day;
  }
  if (opts.extraLongRuns !== undefined) preferences.extraLongRuns = opts.extraLongRuns;

  let profile: AthleteProfile = DEMO_PROFILE;
  let activities: Activity[];
  let storedGoal: RaceGoalType | null = null;
  let dailyLoads: DailyLoad[] | undefined;

  if (opts.demo) {
    activities = demoHistory();
  } else {
    profile = await getProfile(app.store);
    activities = await app.store.loadActivities();
    storedGoal = await app.store.loadGoal();
    dailyLoads = await app.store.loadDailyLoads();
  }

  // PLAN-025: one shared rule folds the flags into the stored goal, so a stored
  // goal time / custom distance is kept when the flags are left out.
  const today = refNowIso(app.config, opts.demo).slice(0, 10);
  const resolved = resolvePlanGoal(storedGoal, {
    build,
    race: opts.race as RaceDistance | undefined,
    date: opts.date,
    today,
    goalTimeSec,
    customDistanceM,
    ...(Object.keys(preferences).length > 0 ? { preferences } : {}),
  });
  if ('error' in resolved) {
    errorMsg(CLI_GOAL_ERRORS[resolved.code]);
    return;
  }
  const { goal } = resolved;
  // Guard the numeric --weeks input against NaN (e.g. `--weeks abc`) before it
  // reaches the plan engine; clamp valid values to the supported 1–52 range
  // (a build plan must be 4–16 weeks).
  let weeks = 8;
  if (opts.weeks !== undefined) {
    const n = Number(opts.weeks);
    if (!Number.isFinite(n)) {
      errorMsg(`Invalid --weeks "${opts.weeks}"; expected a number between 1 and 52.`);
      return;
    }
    weeks = Math.max(1, Math.min(52, Math.round(n)));
    if (build && (weeks < BUILD_MIN_WEEKS || weeks > BUILD_MAX_WEEKS)) {
      errorMsg(
        `Invalid --weeks "${opts.weeks}" for --build; a build plan lasts ${BUILD_MIN_WEEKS}-${BUILD_MAX_WEEKS} weeks.`,
      );
      return;
    }
  }
  const asOfDate = refNowIso(app.config, opts.demo);
  const startDate = opts.start ?? asOfDate.slice(0, 10);

  // #1279: the illness this note tells of, or an earlier one: no plan while it stops training.
  const kept = await keptFor(app, opts);

  const context = buildCoachContext({ activities, profile, goal, asOfDate, dailyLoads });
  // PLAN-026: the Daniels builder plans at the resolved current VDOT (races,
  // time trials, profile, training estimate) from the recent runs.
  const currentVdot = opts.demo
    ? demoCurrentVdot(asOfDate)
    : await loadCurrentVdot(app.store, asOfDate);
  // PLAN-025: the goal time rated against current fitness (additive). Since
  // PLAN-026 the plan also uses it: race-day pace, and a marathon's goal VDOT.
  // A build plan has no goal race to rate. PLAN-027: rated before the plan so
  // the coach can narrate it among the Daniels facts.
  const ratedGoal = build ? null : goal;
  const goalAssessment = opts.demo
    ? demoPlanGoalAssessment(ratedGoal, asOfDate)
    : await loadPlanGoalAssessment(app.store, ratedGoal, profile, asOfDate);
  const made = await generatePlan({
    profile,
    goal,
    weeks,
    kind: build ? 'build' : 'race',
    startDate,
    context,
    activities,
    currentVdot,
    longRunsWait: opts.demo ? undefined : () => loadLongRunsWait(app.store, asOfDate),
    longRunsReplaced: opts.demo ? undefined : () => loadLongRunsReplaced(app.store, asOfDate),
    goalAssessment,
    note: opts.note,
    ...(kept ? { kept, replaces: () => loadReplacedPlan(app.store) } : {}),
    deps: coachDeps(app),
  });
  const { validation, disclaimer, seed, halted, extraLongRuns } = made;
  const flags = kept ? [...made.flags, ...keptFlags(kept, opts.note)] : made.flags;
  // What is printed and exported: the new plan as the kept illness leaves it. The plan itself is saved.
  const plan = halted ? made.plan : planAsHeld(made.plan, kept, asOfDate);

  // PLAN-046: the printed view's units, clock and VDOT provenance plate.
  const units: Units | undefined = opts.miles ? 'imperial' : undefined;
  const printOpts: PrintPlanOptions = {
    units,
    week: weekFilter,
    asOf: asOfDate,
    vdotPlate: pacesProvenance(currentVdot)?.plate ?? null,
  };

  // A plan that still breaks a guardrail after repair is never saved.
  if (!validation.valid) {
    if (opts.json) console.log(JSON.stringify({ validation, disclaimer, flags }, null, 2));
    else printPlan(plan, validation, printOpts);
    errorMsg('Plan failed guardrail validation after repair; it was not saved.');
    return;
  }
  if (weekFilter !== undefined && !plan.weeks.some((w) => w.weekNumber === weekFilter)) {
    errorMsg(`Invalid --week "${opts.week}"; this plan has weeks 1-${plan.weeks.length}.`);
    return;
  }

  // A STOP: the week of rest is shown, but never replaces the stored plan and
  // goal, or a calendar or workout files exported earlier (#1060).
  const saved = !opts.demo && !halted;
  if (saved) {
    await app.store.saveNewPlan(made.plan);
    if (!build) await app.store.saveGoal(goal);
  }

  // RACE-025: the calendar export. DTSTAMP comes from the same reference clock
  // as the plan, so the file is byte-identical across runs with STRIDE_NOW pinned.
  // Live, DTSTAMP is a true UTC timestamp, not the local-day clock.
  let icsPath: string | undefined;
  if (opts.ics !== undefined && !halted) {
    icsPath = path.resolve(opts.ics);
    await writeFile(
      icsPath,
      planToIcs(plan, { now: opts.demo ? asOfDate : todayIso(app.config), units }),
      'utf8',
    );
  }

  // PLAN-068: one FIT workout file per session with steps (rest days and
  // sessions without steps get none), only `--week` when given. The bytes
  // carry no clock, so demo files are byte-identical with STRIDE_NOW pinned.
  let fitFiles: string[] | undefined;
  if (opts.fitWorkouts !== undefined && !halted) {
    const dir = path.resolve(opts.fitWorkouts);
    await mkdir(dir, { recursive: true });
    fitFiles = [];
    for (const w of planFitWorkouts(plan, { week: weekFilter })) {
      // A race on a held day has no targets, so it is no workout for a watch.
      if (kept && w.session.type === 'race' && isHeldOn(kept, w.date, asOfDate)) continue;
      const file = path.join(dir, w.fileName);
      await writeFile(file, w.bytes);
      fitFiles.push(file);
    }
  }

  if (opts.json) {
    console.log(
      JSON.stringify(
        {
          plan,
          validation,
          disclaimer,
          flags,
          seed,
          goalAssessment,
          ...(extraLongRuns ? { extraLongRuns } : {}),
          ...(halted ? { halted, saved } : {}),
          ...(fitFiles ? { fitWorkouts: fitFiles } : {}),
        },
        null,
        2,
      ),
    );
    return;
  }

  if (saved) success(`Saved plan to ${app.store.dir}`);
  if (icsPath) success(`Wrote calendar to ${icsPath}`);
  if (fitFiles) {
    success(
      `Wrote ${fitFiles.length} Garmin workout file${fitFiles.length === 1 ? '' : 's'} to ${path.resolve(opts.fitWorkouts ?? '.')}`,
    );
    for (const f of fitFiles) dim(`  ${path.basename(f)}`);
    for (const line of FIT_WORKOUT_INSTRUCTIONS) dim(`  ${line}`);
  }
  // Safety flags (esp. a STOP) go first so they can't be missed.
  printFlags(flags);
  if (halted) {
    warn(
      'No training plan was made, only this week of rest. Nothing was saved: a plan and goal you already have are unchanged.',
    );
  }
  const goalLine = goalAssessmentLine(goalAssessment);
  if (goalLine) {
    if (goalAssessment.rating === 'realistic') dim(`  ${goalLine}`);
    else warn(goalLine);
  }
  if (extraLongRuns) {
    if (extraLongRuns.on) {
      dim(
        `  Longer long runs are on. ${EXTRA_LONG_RUN_MAY_BE_SHORTER} ${EXTRA_LONG_RUN_STOP} They cost more recovery, so the week after each is easier.`,
      );
    } else warn(`No longer long runs: ${extraLongRuns.reason}`);
  }
  if (build && !halted) {
    console.log(
      seed
        ? `  ${seedSummary(seed)}.`
        : '  Not enough recent runs — starting from a gentle default.',
    );
  }
  printPlan(plan, validation, printOpts);
  if (kept) printKept(kept, opts.note);
  printDisclaimer(disclaimer);
  if (!app.llm) dim('\n  (Set ANTHROPIC_API_KEY for an LLM-written plan overview.)');
}
