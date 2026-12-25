/**
 * Guardrail test for rides and other sports in place of runs (AGENTS.md rule 2, RVP-051): they count toward total
 * load and nothing that limits or raises running. A break from running is a break for the plan's return rules,
 * whatever else was trained, and that only ever eases the plan.
 */
import { type Activity, AthleteProfile, type TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  adaptForGap,
  adaptPlanForToday,
  danielsPlanInputs,
  detectGap,
  detectRunningGap,
  neverAddsLoad,
  planHistoryRuns,
  recentRunSpike,
  validatePlan,
} from '../src/coach/index';
import { runningDays } from '../src/plan-disruption-view';
import {
  addDays,
  buildLoadSeries,
  buildPmcSeries,
  loadOverview,
  resolveCurrentVdot,
} from '../src/science/index';
import { buildPlan, GOALS, live, PROFILE, prng, START } from './disruptions.fixtures';

const FITNESS = AthleteProfile.parse({
  restingHr: 50,
  maxHr: 190,
  lthr: 170,
  thresholdSpeedMps: 3.5,
});
const ASOF = '2026-04-15';

const activity = (date: string, sportType: Activity['sportType'], distance: number): Activity =>
  ({
    id: `${sportType}-${date}`,
    source: 'manual',
    name: sportType,
    sportType,
    startDate: `${date}T07:00:00Z`,
    startDateLocal: `${date}T07:00:00`,
    distance,
    movingTime: 3 * 3600,
    elapsedTime: 3 * 3600,
    totalElevationGain: 0,
    averageHeartrate: 160,
    hasHeartrate: true,
    trainer: false,
    manual: false,
  }) as Activity;

/** Three-hour, 90 km rides on each of the `days` days before `asOf`. */
const rides = (asOf: string, days: number) =>
  Array.from({ length: days }, (_, i) => activity(addDays(asOf, -i - 1), 'other', 90_000));

const loadsOf = (activities: Activity[]) =>
  activities.map((a) => ({
    date: (a.startDateLocal as string).slice(0, 10),
    tss: 100,
    durationSec: a.movingTime,
    distanceM: a.distance,
    method: 'hrtss' as const,
    activityIds: [a.id],
  }));

const planOf = (goal: number, weeks: number, km: number, vdot: number) =>
  buildPlan(GOALS[goal], weeks, km, vdot) as TrainingPlan;

describe('a ride against each running guardrail', () => {
  const plan = planOf(1, 12, 50, 50);
  const lived = live(plan, 50, ASOF, 0);
  const runs = lived.runs.map((r) => activity(r.date, 'run', r.distanceM));
  const withRides = [...runs, ...rides(ASOF, 14)];
  const inputs = (activities: Activity[]) =>
    danielsPlanInputs({
      profile: PROFILE,
      runs: planHistoryRuns(activities),
      asOf: ASOF,
      currentVdot: { vdot: 50, source: 'race' },
    });

  it('counts toward total load only', () => {
    const before = loadOverview(buildLoadSeries(runs, FITNESS), ASOF);
    const after = loadOverview(buildLoadSeries(withRides, FITNESS), ASOF);
    expect(after.total7).toBeGreaterThan(before.total7);
    expect(after.fatigue as number).toBeGreaterThan(before.fatigue as number);
    // The running numbers: the acute to chronic ratio and running fatigue.
    expect(after.runningRatio).toEqual(before.runningRatio);
    expect(after.runningFatigue).toBe(before.runningFatigue);
  });

  it('never raises the weekly distance or the longest run a plan starts from', () => {
    expect(inputs(withRides)).toEqual(inputs(runs));
    expect(inputs(rides(ASOF, 14)).recentRuns).toEqual([]);
  });

  it('never hides a single-run spike', () => {
    const long = { ...activity(addDays(ASOF, -1), 'run', 60_000), id: 'long' };
    const spike = (all: Activity[]) => recentRunSpike(inputs(all).recentRuns, ASOF);
    expect(spike([...runs, long])?.status).toBe('double');
    expect(spike([...withRides, long])).toEqual(spike([...runs, long]));
  });

  it('never changes what the weekly ramp, long-run and spike rules find', () => {
    const check = (activities: Activity[]) => {
      const { recentRuns } = inputs(activities);
      const fitness = buildPmcSeries(buildLoadSeries(activities, FITNESS).running).at(-1);
      return validatePlan(plan, { recentRuns, seedCtl: fitness?.ctl, seedAtl: fitness?.atl });
    };
    expect(check(withRides)).toEqual(check(runs));
  });
});

describe('rides in place of runs are a break from running', () => {
  const plan = planOf(1, 12, 50, 50);
  const adapt = (p: TrainingPlan, km: number, asOf: string, missed: number, cycled: boolean) => {
    const lived = live(p, km, asOf, missed);
    const rode = rides(asOf, missed);
    const dailyLoads = cycled ? [...lived.dailyLoads, ...loadsOf(rode)] : lived.dailyLoads;
    const input = {
      asOf,
      plan: p,
      progress: lived.progress,
      dailyLoads,
      runs: lived.runs,
      profile: PROFILE,
      currentVdot: { vdot: 50, source: 'race' as const },
      readiness: {},
    };
    return { lived, rode, input };
  };

  it('eases the plan as a break without rides would', () => {
    for (const missed of [4, 9, 20]) {
      const { lived, rode, input } = adapt(plan, 50, ASOF, missed, true);
      // The rides alone close the break when every sport counts.
      expect(detectGap(lived.progress, input.dailyLoads, ASOF).band).toBe('none');
      const runningLoads = runningDays(input.dailyLoads, rode);
      expect(runningLoads).toEqual(lived.dailyLoads);
      const eased = adaptPlanForToday({ ...input, runningLoads });
      const without = adaptPlanForToday(adapt(plan, 50, ASOF, missed, false).input);
      expect(eased.gap).toEqual(without.gap);
      expect(eased.plan).toEqual(without.plan);
      expect(eased.reasons).toEqual(without.reasons);
      expect(eased.changes.length).toBeGreaterThan(0);
    }
  });

  it('is not over until the next run, whatever is ridden', () => {
    const { lived, input } = adapt(plan, 50, ASOF, 4, false);
    const ride = (n: number) => ({ date: addDays(ASOF, -n), durationSec: 5400 });
    const gap = (rode: number[], ran: number[] = []) =>
      detectRunningGap(
        lived.progress,
        [...input.dailyLoads, ...[...rode, ...ran].map(ride)],
        [...input.dailyLoads, ...ran.map(ride)],
        ASOF,
      );
    expect(gap([])).toMatchObject({ days: 4, ongoing: true });
    expect(gap([0])).toMatchObject({ days: 4, ongoing: true });
    expect(gap([1])).toMatchObject({ days: 4, ongoing: true });
    expect(gap([1], [0])).toMatchObject({ days: 4, ongoing: false });
  });

  it('a ride that ends the rest does not apply the fitness loss twice', () => {
    for (const [missed, rode] of [
      [10, 2],
      [20, 6],
      [28, 14],
    ] as const) {
      const { lived, input } = adapt(plan, 50, ASOF, missed, false);
      const rides = Array.from({ length: rode }, (_, i) => ({
        date: addDays(ASOF, -1 - i),
        durationSec: 5400,
      }));
      const vdotAt = (dailyLoads: { date: string; durationSec: number }[]) =>
        resolveCurrentVdot({
          asOf: ASOF,
          races: [],
          profile: { vdot: 50, updatedAt: '2026-03-10T00:00:00Z' },
          dailyLoads,
        });
      const gap = detectGap(lived.progress, lived.dailyLoads, ASOF);
      const after = (dailyLoads: { date: string; durationSec: number }[]) =>
        adaptForGap(plan, lived.progress, gap, { ...input, currentVdot: vdotAt(dailyLoads) });
      const rested = after(input.dailyLoads);
      const ridden = after([...input.dailyLoads, ...rides]);
      expect(rested.vdot?.alreadyApplied).toBe(true);
      expect(ridden.vdot?.alreadyApplied).toBe(false);
      const [one, same] = [rested.vdot?.after as number, ridden.vdot?.after as number];
      expect(one).toBeLessThan(50);
      // One factor for the whole break, but for rounding.
      expect(Math.abs(same - one), `${missed} days, ${rode} ridden`).toBeLessThanOrEqual(0.1001);
    }
  });

  it('one or two days on the bike change nothing: no missed session is moved', () => {
    for (const missed of [1, 2]) {
      const { rode, input } = adapt(plan, 50, ASOF, missed, true);
      const runningLoads = runningDays(input.dailyLoads, rode);
      expect(adaptPlanForToday({ ...input, runningLoads })).toEqual(adaptPlanForToday(input));
    }
  });

  it('a day whose activities are no longer stored counts as a run', () => {
    const { input } = adapt(plan, 50, ASOF, 9, true);
    expect(runningDays(input.dailyLoads, [])).toEqual(input.dailyLoads);
    const day = addDays(ASOF, -1);
    const both = [activity(day, 'other', 30_000), activity(day, 'run', 5000)];
    expect(runningDays(loadsOf([both[0]]), both)).toHaveLength(1);
    expect(runningDays(loadsOf([both[0]]), [both[0]])).toEqual([]);
  });

  it('only ever eases: never adds load, on many plans and breaks', () => {
    const rnd = prng(1102);
    let eased = 0;
    for (let k = 0; k < 60; k++) {
      const weeks = 6 + Math.floor(rnd() * 12);
      const km = [30, 50, 80][Math.floor(rnd() * 3)] as number;
      const p = buildPlan(GOALS[k % GOALS.length], weeks, km, 40 + Math.floor(rnd() * 20));
      if (!p) continue;
      const asOf = addDays(START, 7 + Math.floor(rnd() * (weeks * 7 - 14)));
      const missed = 1 + Math.floor(rnd() * 20);
      const { lived, rode, input } = adapt(p, km, asOf, missed, true);
      const runningLoads = runningDays(input.dailyLoads, rode);
      const any = detectGap(lived.progress, input.dailyLoads, asOf);
      const gap = detectRunningGap(lived.progress, input.dailyLoads, runningLoads, asOf);
      expect(gap.days).toBeGreaterThanOrEqual(any.days);
      const r = adaptPlanForToday({ ...input, runningLoads });
      const label = `${weeks} weeks, ${km} km, ${missed} days before ${asOf}`;
      expect(neverAddsLoad(p, r.plan as TrainingPlan, lived.progress, asOf), label).toBe(true);
      if (gap.days > any.days) eased++;
    }
    expect(eased).toBeGreaterThan(20);
  });
});
