/**
 * Today's planned session after the disruption rules (PLAN-033), as `stride
 * next` and `GET /next` show it: a break, illness from the note, and
 * readiness, each deferring or reducing, never adding. Read-only: nothing is
 * saved. The pure rules are in `coach/disruptions.ts`; this module reads the
 * athlete's state from the store (or the demo fixtures).
 */
import {
  type Activity,
  AthleteProfile,
  type DailyLoad,
  type PlanProgress,
  type Readiness,
  type TrainingPlan,
  type WellnessDay,
} from '@stride/schemas';
import { CHECKPOINT_FLAG_WINDOW_DAYS, readinessFlags } from './coach/checkpoints';
import { adaptPlanForToday, type DayReadiness, type TodayAdaptation } from './coach/disruptions';
import { matchPlan } from './coach/matching';
import { planHistoryRuns } from './coach/plan-inputs';
import { localCreatedAt, type StrideConfig } from './config';
import { DEMO_PROFILE, demoActivity, demoHistory, demoWellness } from './fixtures';
import { demoReplanPlan } from './plan-replan-view';
import { addDays, toDateKey } from './science/dates';
import { RUNNING_LOAD_SPORTS } from './science/load-series';
import { toDailyLoads } from './science/pmc';
import { readiness, restingHrTrend } from './science/readiness';
import type { VdotResolution } from './science/vdot-resolver';
import type { LocalStore } from './store/index';
import { demoCurrentVdot, loadCurrentVdot } from './time-trials';

/** What the surfaces print: today's adaptation without the whole plan. */
export type PlanTodayView = Omit<TodayAdaptation, 'plan'>;

/**
 * Readiness for each of the 7 days ending `asOf`, from the resting-HR trend
 * alone (past days have no stored TSB); `today` (the full readiness, form and
 * workload included) replaces the reading for `asOf` when given.
 */
export function readinessByDate(
  wellness: readonly WellnessDay[],
  asOf: string,
  today?: Readiness | null,
): Record<string, DayReadiness> {
  const end = toDateKey(asOf);
  const out: Record<string, DayReadiness> = {};
  for (let k = 6; k >= 0; k--) {
    const d = addDays(end, -k);
    if (!wellness.some((w) => toDateKey(w.date) === d)) continue;
    out[d] = readiness({ rhr: restingHrTrend([...wellness], d) });
  }
  if (today) out[end] = today;
  return out;
}

/**
 * The training days that count as running: all of `dailyLoads` but those whose stored activities are all other sports.
 * A day whose activities are no longer stored stays a running day, so no break is made up.
 *
 * Limit: Strava activities leave the store after 7 days, and the daily loads that stay do not say which sport they were.
 * So on web and the CLI a day with only rides counts as a run again after a week, and a longer break from running then
 * looks shorter. The mobile apps keep the activities and do not have this limit.
 */
export function runningDays(
  dailyLoads: readonly DailyLoad[],
  activities: readonly Activity[],
): DailyLoad[] {
  const ran = new Map<string, boolean>();
  for (const a of activities) {
    const day = toDateKey(a.startDateLocal ?? a.startDate);
    ran.set(day, ran.get(day) === true || RUNNING_LOAD_SPORTS.has(a.sportType));
  }
  return dailyLoads.filter((d) => ran.get(toDateKey(d.date)) !== false);
}

interface TodayState {
  plan: TrainingPlan;
  progress: PlanProgress | null;
  profile: AthleteProfile;
  activities: readonly Activity[];
  dailyLoads: readonly DailyLoad[];
  currentVdot: VdotResolution;
  wellness: readonly WellnessDay[];
}

function view(
  s: TodayState,
  nowIso: string,
  opts: { note?: string; readiness?: Readiness | null },
): PlanTodayView {
  const { plan: _plan, ...rest } = adaptPlanForToday({
    asOf: nowIso,
    plan: s.plan,
    progress: s.progress,
    dailyLoads: s.dailyLoads,
    runningLoads: runningDays(s.dailyLoads, s.activities),
    runs: planHistoryRuns(s.activities),
    profile: s.profile,
    experienceLevel: s.profile.experienceLevel,
    currentVdot: s.currentVdot,
    resolved: s.currentVdot,
    flags: readinessFlags(
      s.wellness,
      addDays(toDateKey(nowIso), -2 * CHECKPOINT_FLAG_WINDOW_DAYS),
      nowIso,
    ),
    ...(opts.note ? { note: opts.note } : {}),
    readiness: readinessByDate(s.wellness, nowIso, opts.readiness),
  });
  return rest;
}

/** The demo: the demo re-plan's Daniels plan, matched against the bundled history. */
export function demoPlanToday(
  nowIso: string,
  opts: { note?: string; readiness?: Readiness | null; wellness?: readonly WellnessDay[] } = {},
): PlanTodayView {
  const plan = demoReplanPlan(nowIso);
  const activities = [...demoHistory(), demoActivity()];
  const progress = matchPlan(plan, activities, [], nowIso, { profile: DEMO_PROFILE });
  return view(
    {
      plan,
      progress,
      profile: DEMO_PROFILE,
      activities,
      dailyLoads: toDailyLoads([...activities], DEMO_PROFILE),
      currentVdot: demoCurrentVdot(nowIso),
      wellness: opts.wellness ?? demoWellness(nowIso),
    },
    nowIso,
    opts,
  );
}

/**
 * The saved plan today; null without one. Progress is matched as `stride sync` would store it.
 * `clock` is the config, so a pinned STRIDE_NOW stays independent of the zone.
 */
export async function loadPlanToday(
  store: LocalStore,
  nowIso: string,
  opts: { note?: string; readiness?: Readiness | null; wellness?: readonly WellnessDay[] } = {},
  clock: Pick<StrideConfig, 'now'> = {},
): Promise<PlanTodayView | null> {
  const plan = await store.loadPlan();
  if (!plan) return null;
  const [activities, storedProfile, dailyLoads, stored, currentVdot, wellness] = await Promise.all([
    store.loadActivities(),
    store.loadProfile(),
    store.loadDailyLoads(),
    store.loadPlanProgress(),
    loadCurrentVdot(store, nowIso),
    opts.wellness ? Promise.resolve([...opts.wellness]) : store.loadWellness(),
  ]);
  const profile = storedProfile ?? AthleteProfile.parse({});
  const prior = stored?.planId === plan.id ? stored : null;
  const progress = matchPlan(plan, activities, prior?.overrides ?? [], nowIso, { profile, prior });
  const dated = { ...plan, createdAt: localCreatedAt(plan.createdAt, clock) };
  return view(
    { plan: dated, progress, profile, activities, dailyLoads, currentVdot, wellness },
    nowIso,
    opts,
  );
}
