/**
 * Today's planned session after the disruption rules (PLAN-033), as `stride
 * next` and `GET /next` show it: a break, illness from the note or a kept one
 * (#1279), and readiness, each deferring or reducing, never adding. Read-only: nothing is
 * saved. The pure rules are in `coach/disruptions.ts`; this module reads the
 * athlete's state from the store (or the demo fixtures).
 */
import { isDeepStrictEqual } from 'node:util';
import {
  type Activity,
  AthleteProfile,
  type DailyLoad,
  type PlanProgress,
  type Readiness,
  type TrainingPlan,
  type WellnessDay,
} from '@stride/schemas';
import { noteSetsTheDay } from './coach/check-in-hold';
import { CHECKPOINT_FLAG_WINDOW_DAYS, readinessFlags } from './coach/checkpoints';
import { adaptPlanForToday, type DayReadiness, type TodayAdaptation } from './coach/disruptions';
import { matchPlan } from './coach/matching';
import { planHistoryRuns } from './coach/plan-inputs';
import { planAsShown } from './coach/plan-shown';
import { planDayDate } from './coach/replan';
import { classifyIllness } from './coach/safety';
import { localCreatedAt, type StrideConfig } from './config';
import { DEMO_PROFILE, demoActivity, demoHistory, demoWellness } from './fixtures';
import { type KeptCheckIn, loadKeptCheckIn, pausedReasons, planAsHeld } from './kept-check-in';
import { demoReplanPlan } from './plan-replan-view';
import { addDays, toDateKey } from './science/dates';
import { runningDays } from './science/load-series';
import { toDailyLoads } from './science/pmc';
import { readiness, restingHrTrend } from './science/readiness';
import type { VdotResolution } from './science/vdot-resolver';
import type { LocalStore } from './store/index';
import { demoCurrentVdot, loadCurrentVdot } from './time-trials';

/** What the surfaces print: today's adaptation without the whole plan. A kept illness (#1279) eases it unnamed: `illness` is then `none`. */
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

interface TodayState {
  plan: TrainingPlan;
  progress: PlanProgress | null;
  profile: AthleteProfile;
  activities: readonly Activity[];
  dailyLoads: readonly DailyLoad[];
  currentVdot: VdotResolution;
  wellness: readonly WellnessDay[];
  kept?: KeptCheckIn;
}

/**
 * What the kept answer adds to the rules for today (#1279). Nothing when the note of this
 * request is stricter, or says the same for the first day: then the note speaks for itself.
 * The kept days still hold after that ({@link planAsHeld}).
 */
function keptIllness(kept: KeptCheckIn | undefined, note: string | undefined, today: string) {
  const hold = kept?.hold;
  if (!hold) return null;
  const illness = classifyIllness(note);
  const same = illness === hold.symptom && !kept.unreadable;
  if (same ? hold.since === today : noteSetsTheDay(illness, hold, today)) return null;
  return {
    kind: hold.symptom,
    sickSince: hold.since,
    // Told again today, saved or not: it counts from today.
    symptomFreeSince: same ? today : hold.answeredOn,
    ...(same ? {} : { unnamed: true }),
  };
}

/** The sessions `plan` has on `date`; undefined outside the plan. */
function dayOf(plan: TrainingPlan, date: string) {
  for (const w of plan.weeks) {
    const day = w.days.find((d) => planDayDate(plan, w, d) === date);
    if (day) return day.sessions;
  }
  return undefined;
}

function view(
  s: TodayState,
  nowIso: string,
  opts: { note?: string; readiness?: Readiness | null },
): PlanTodayView {
  const today = toDateKey(nowIso);
  const ill = keptIllness(s.kept, opts.note, today);
  const { plan, ...asPlanned } = adaptPlanForToday({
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
    ...(ill ?? {}),
    readiness: readinessByDate(s.wellness, nowIso, opts.readiness),
  });
  const shownDay = (p: TrainingPlan | null) => p && dayOf(planAsShown(p, s.progress), today);
  // The words only: the rules above read the plans as they are. A day no rule changed must not look changed by its name.
  const words = (left: TrainingPlan | null) => {
    const now = asPlanned.today && (shownDay(left) ?? asPlanned.today);
    const same = left !== null && isDeepStrictEqual(dayOf(s.plan, today), dayOf(left, today));
    return {
      planned: same ? now : asPlanned.planned && (shownDay(s.plan) ?? asPlanned.planned),
      today: now,
    };
  };
  const rest = { ...asPlanned, ...words(plan) };
  const named = ill?.unnamed ? { ...rest, illness: 'none' as const } : rest;
  if (rest.halted) {
    const paused = ill?.unnamed ? pausedReasons(s.kept) : null;
    return paused ? { ...named, reasons: paused } : named;
  }
  // The hold last, as in the apps: no other rule puts a harder session back on the day.
  const held = plan && planAsHeld(plan, s.kept, nowIso, s.progress);
  if (held === plan || !held) return named;
  return { ...named, ...words(held) };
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
  opts: {
    note?: string;
    readiness?: Readiness | null;
    wellness?: readonly WellnessDay[];
    /** #1279: the kept illness, when the caller has just saved it; read from the store otherwise. */
    kept?: KeptCheckIn;
  } = {},
  clock: Pick<StrideConfig, 'now'> = {},
): Promise<PlanTodayView | null> {
  const plan = await store.loadPlan();
  if (!plan) return null;
  const [activities, storedProfile, dailyLoads, stored, currentVdot, wellness, kept] =
    await Promise.all([
      store.loadActivities(),
      store.loadProfile(),
      store.loadDailyLoads(),
      store.loadPlanProgress(),
      loadCurrentVdot(store, nowIso),
      opts.wellness ? Promise.resolve([...opts.wellness]) : store.loadWellness(),
      opts.kept ? Promise.resolve(opts.kept) : loadKeptCheckIn(store, nowIso),
    ]);
  const profile = storedProfile ?? AthleteProfile.parse({});
  const prior = stored?.planId === plan.id ? stored : null;
  const progress = matchPlan(plan, activities, prior?.overrides ?? [], nowIso, { profile, prior });
  const dated = { ...plan, createdAt: localCreatedAt(plan.createdAt, clock) };
  return view(
    { plan: dated, progress, profile, activities, dailyLoads, currentVdot, wellness, kept },
    nowIso,
    opts,
  );
}
