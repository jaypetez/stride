/**
 * PLAN-032: VDOT checkpoints. A race-proven raise is capped at 3%, comes no
 * more often than every third week, the unproven +1 needs 4 weeks of
 * completed quality work, a slower race never lowers VDOT (a flagged one
 * deloads), and a raise re-paces only the sessions from the checkpoint on.
 */
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import {
  Activity,
  AthleteProfile,
  type PlanProgress,
  type PlanProgressEntry,
  type RaceGoal,
  type TrainingPlan,
  type WellnessDay,
} from '@stride/schemas';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import {
  applyCheckpoint,
  buildAthletePlan,
  CHECKPOINT_MAX_RAISE,
  CHECKPOINT_MIN_GAP_DAYS,
  type CheckpointResolution,
  checkpointFor,
  checkpointVdot,
  danielsPlanInputs,
  editPlan,
  evaluateCheckpoint,
  gapReturnDays,
  newRaceMinDays,
  type PlanHistoryRun,
  planDayDate,
  planSessions,
  planTrainingVdot,
  QUALITY_TYPES,
  readinessFlags,
  resolveRaceDistanceM,
  withCheckpoint,
} from '../src/coach/index';
import { checkpointStoredPlan, replanStoredPlan } from '../src/plan-replan-view';
import {
  addDays,
  daysBetween,
  isoWeekday,
  resolveCurrentVdot,
  type VdotRaceInput,
  vdotHistory,
} from '../src/science/index';
import { LocalStore } from '../src/store/index';
import { loadVdotHistoryView } from '../src/vdot-history-view';
import { GOALS, live, history as steady } from './disruptions.fixtures';

const START = '2026-03-02';
const PROFILE = AthleteProfile.parse({});
const TENK: RaceGoal = { distance: '10k', name: '10k' };
const MARATHON: RaceGoal = { distance: 'marathon', name: 'marathon' };

function history(weeklyKm = 40): PlanHistoryRun[] {
  const out: PlanHistoryRun[] = [];
  for (let k = 1; k <= 42; k++) {
    const dow = k % 7;
    if (dow === 0 || dow === 3) continue;
    const km = dow === 1 ? weeklyKm * 0.3 : (weeklyKm * 0.7) / 4;
    out.push({ date: addDays(START, -k), distanceM: km * 1000, sportType: 'run' });
  }
  return out;
}

function makePlan(goal: RaceGoal = TENK, weeks = 12, vdot = 50): TrainingPlan {
  const inputs = danielsPlanInputs({
    profile: PROFILE,
    runs: history(),
    asOf: addDays(START, -1),
    currentVdot: { vdot, source: 'race' },
  });
  return buildAthletePlan(inputs, {
    goal: { ...goal, date: addDays(START, weeks * 7 - 1) },
    startDate: START,
    weeks,
    asOf: `${START}T07:00:00Z`,
    planId: 'p1',
  }).result.plan;
}

/** Progress as of `asOf`: every session before it completed, except where `missed(key)`. */
function progressOf(
  plan: TrainingPlan,
  asOf: string,
  missed: (key: string, n: number) => boolean = () => false,
  weeklyKm = 40,
): { progress: PlanProgress; runs: PlanHistoryRun[] } {
  const entries: PlanProgressEntry[] = [];
  const runs = history(weeklyKm);
  planSessions(plan).forEach((s, n) => {
    if (s.date >= asOf) return;
    const base = { key: s.key, date: s.date, index: s.index };
    if (missed(s.key, n)) {
      entries.push({ ...base, status: 'missed', source: 'matcher' });
      return;
    }
    const m = s.session.targetDistanceM ?? 0;
    runs.push({ date: s.date, distanceM: m, sportType: 'run' });
    entries.push({ ...base, status: 'completed', actualDistanceM: m, source: 'matcher' });
  });
  return { progress: { planId: plan.id, updatedAt: asOf, entries, overrides: [] }, runs };
}

/** A race (VDOT `vdot`, normalised as is) on `date`. */
function race(id: string, date: string, vdot: number): VdotRaceInput {
  return { activityId: id, date, distance: 10_000, movingTime: 2400, vdot, isRace: true };
}

/** The resolver as of `asOf` over the plan's starting VDOT and the given races. */
function resolved(asOf: string, races: VdotRaceInput[] = []): CheckpointResolution {
  return resolveCurrentVdot({
    asOf,
    races,
    profile: { vdot: 50, updatedAt: addDays(START, -1) },
  });
}

describe('planTrainingVdot', () => {
  it("is the builder's VDOT on a 10k plan, and null on a legacy plan", () => {
    const plan = makePlan();
    expect(planTrainingVdot(plan, START)).toBe(50);
    const legacy: TrainingPlan = {
      ...plan,
      weeks: plan.weeks.map((w) => ({
        ...w,
        days: w.days.map((d) => ({
          ...d,
          sessions: d.sessions.map(({ vdot: _v, ...s }) => s),
        })),
      })),
    };
    expect(planTrainingVdot(legacy, START)).toBeNull();
    expect(evaluateCheckpoint(legacy, null, resolved(START), START).action).toBe('none');
  });
});

describe('evaluateCheckpoint: race-proven raises', () => {
  it('a race 4% faster raises by the 3% cap', () => {
    const plan = makePlan();
    const asOf = addDays(START, 20);
    const e = evaluateCheckpoint(
      plan,
      null,
      resolved(asOf, [race('r1', addDays(START, 18), 52)]),
      asOf,
    );
    expect(e).toMatchObject({ action: 'raise', from: 50, source: 'race', sourceRef: 'r1' });
    expect(e.to).toBe(Number((50 * (1 + CHECKPOINT_MAX_RAISE)).toFixed(1)));
    expect(e.to).toBe(51.5);
  });

  it('a race 3% faster raises to its own VDOT (under the cap)', () => {
    const plan = makePlan();
    const asOf = addDays(START, 20);
    const e = evaluateCheckpoint(plan, null, resolved(asOf, [race('r1', asOf, 51.5)]), asOf);
    expect(e).toMatchObject({ action: 'raise', to: 51.5 });
  });

  it('a race within 2% changes nothing', () => {
    const plan = makePlan();
    const asOf = addDays(START, 20);
    const e = evaluateCheckpoint(plan, null, resolved(asOf, [race('r1', asOf, 50.9)]), asOf);
    expect(e.action).toBe('none');
    expect(e.reason).toContain('confirms');
  });

  it('a race from before the plan is not new evidence', () => {
    const plan = makePlan();
    const asOf = addDays(START, 20);
    const e = evaluateCheckpoint(
      plan,
      null,
      resolved(asOf, [race('r0', addDays(START, -3), 53)]),
      asOf,
    );
    expect(e.action).not.toBe('raise');
  });

  it('a second faster race 2 weeks after a raise is deferred to week 3', () => {
    const plan = makePlan();
    const day1 = addDays(START, 14);
    const races = [race('r1', addDays(START, 13), 52)];
    const first = evaluateCheckpoint(plan, null, resolved(day1, races), day1);
    expect(first.action).toBe('raise');
    const { progress, runs } = progressOf(plan, day1);
    const applied = applyCheckpoint(plan, progress, first, {
      asOf: day1,
      profile: PROFILE,
      runs,
    });
    const raised = applied.plan;
    expect(raised.checkpoints).toEqual([applied.checkpoint]);
    expect(planTrainingVdot(raised, day1)).toBe(51.5);

    const races2 = [...races, race('r2', addDays(day1, 13), 54)];
    const day2 = addDays(day1, 14);
    const deferred = evaluateCheckpoint(raised, null, resolved(day2, races2), day2);
    expect(deferred.action).toBe('none');
    expect(deferred.deferredUntil).toBe(addDays(day1, CHECKPOINT_MIN_GAP_DAYS));
    expect(deferred.reason).toContain('every third week');

    const day3 = addDays(day1, CHECKPOINT_MIN_GAP_DAYS);
    const later = evaluateCheckpoint(raised, null, resolved(day3, races2), day3);
    expect(later).toMatchObject({ action: 'raise', from: 51.5, to: 53, sourceRef: 'r2' });
  });

  it('a time trial proves a raise too', () => {
    const plan = makePlan();
    const asOf = addDays(START, 20);
    const res = resolveCurrentVdot({
      asOf,
      timeTrials: [{ id: 'tt1', date: addDays(START, 19), distanceM: 5000, timeSec: 1140 }],
      profile: { vdot: 50, updatedAt: addDays(START, -1) },
    });
    const e = evaluateCheckpoint(plan, null, res, asOf);
    expect(e).toMatchObject({ action: 'raise', source: 'time_trial', sourceRef: 'tt1', to: 51.5 });
  });
});

describe('evaluateCheckpoint: slower races never lower', () => {
  it('a slower race keeps the VDOT', () => {
    const plan = makePlan();
    const asOf = addDays(START, 20);
    const res = resolved(asOf, [race('r1', addDays(START, 19), 47)]);
    const e = evaluateCheckpoint(plan, null, res, asOf);
    expect(e).toMatchObject({ action: 'none', from: 50 });
    expect(e.reason).toContain('never lowers');
    expect(checkpointVdot(plan, e, res)).toEqual({ vdot: 50, source: res.source });
  });

  it('a slower race with a readiness flag deloads, still without a downgrade', () => {
    const plan = makePlan();
    const asOf = addDays(START, 20);
    const res = resolved(asOf, [race('r1', addDays(START, 19), 47)]);
    const e = evaluateCheckpoint(plan, null, res, asOf, {
      flags: [{ date: addDays(START, 17), kind: 'readiness' }],
    });
    expect(e).toMatchObject({ action: 'deload', from: 50, sourceRef: 'r1' });
    expect(e.to).toBeUndefined();
    expect(checkpointFor(e, asOf)).toBeNull();
    expect(checkpointVdot(plan, e, res).vdot).toBe(50);
  });

  it('a flag long before the slower race does not deload', () => {
    const plan = makePlan();
    const asOf = addDays(START, 30);
    const res = resolved(asOf, [race('r1', addDays(START, 29), 47)]);
    const e = evaluateCheckpoint(plan, null, res, asOf, {
      flags: [{ date: addDays(START, 2), kind: 'illness' }],
    });
    expect(e.action).toBe('none');
  });

  it('a break (the detraining factor) or an expired source may lower the re-plan VDOT', () => {
    const plan = makePlan();
    const e = evaluateCheckpoint(plan, null, resolved(START), START);
    const base = resolved(START);
    const detrained: CheckpointResolution = {
      ...base,
      vdot: 46.6,
      adjustments: [{ kind: 'detraining', applied: true, factor: 0.931, gapDays: 28, note: '' }],
    };
    expect(checkpointVdot(plan, e, detrained).vdot).toBe(46.6);
    expect(checkpointVdot(plan, e, { ...base, vdot: 45, freshness: 'expired' }).vdot).toBe(45);
    expect(checkpointVdot(plan, e, { ...base, vdot: 45, freshness: 'fresh' }).vdot).toBe(50);
  });
});

describe('evaluateCheckpoint: the unproven +1', () => {
  /** A day by which {@link makePlan} has had 4 quality sessions: after 4 weeks it had 2. */
  const LATER = addDays(START, 42);

  it('raises by 1 once 4 quality sessions are completed', () => {
    const plan = makePlan();
    const at = (asOf: string) =>
      evaluateCheckpoint(plan, progressOf(plan, asOf).progress, resolved(asOf), asOf);
    expect(at(LATER)).toMatchObject({ action: 'raise', from: 50, to: 51, source: 'unproven' });
    const early = at(addDays(START, 28));
    expect(early.action).toBe('none');
    expect(early.reason).toContain('so 2 more to go.');
  });

  it('not before 4 weeks', () => {
    const plan = makePlan();
    const asOf = addDays(START, 27);
    const { progress } = progressOf(plan, asOf);
    expect(evaluateCheckpoint(plan, progress, resolved(asOf), asOf).action).toBe('none');
  });

  it('not with under 80% of the quality sessions completed', () => {
    const plan = makePlan();
    const asOf = LATER;
    const q = planSessions(plan).filter(
      (s) => s.date < asOf && s.session.type !== 'race' && QUALITY_TYPES.has(s.session.type),
    );
    expect(q.length).toBeGreaterThanOrEqual(2);
    const skip = new Set(q.slice(0, Math.ceil(q.length * 0.25)).map((s) => s.key));
    const { progress } = progressOf(plan, asOf, (key) => skip.has(key));
    const e = evaluateCheckpoint(plan, progress, resolved(asOf), asOf);
    expect(e.action).toBe('none');
    expect(e.reason).toContain('80%');
    // Missing an easy run does not count against it.
    const easy = planSessions(plan).find((s) => s.date < asOf && s.session.type === 'easy');
    const { progress: p2 } = progressOf(plan, asOf, (key) => key === easy?.key);
    expect(evaluateCheckpoint(plan, p2, resolved(asOf), asOf).action).toBe('raise');
  });

  it('not before 4 quality sessions were completed, and says how many are missing', () => {
    const plan = makePlan();
    const asOf = LATER;
    const { progress } = progressOf(plan, asOf);
    const quality = planSessions(plan).filter(
      (s) => s.date < asOf && s.session.type !== 'race' && QUALITY_TYPES.has(s.session.type),
    );
    /** The plan with only `n` of its quality sessions so far, the last `missed` of them not run. */
    const first = (n: number, missed = 0) => {
      const easy = new Set(quality.slice(n).map((s) => s.key));
      const lost = new Set(quality.slice(n - missed, n).map((s) => s.key));
      const weeks = plan.weeks.map((w) => ({
        ...w,
        days: w.days.map((d) => ({
          ...d,
          sessions: d.sessions.map((s, i) =>
            easy.has(`${planDayDate(plan, w, d)}.${i}`) ? { ...s, type: 'easy' as const } : s,
          ),
        })),
      }));
      const entries = progress.entries.map((e) =>
        lost.has(e.key) ? { ...e, status: 'missed' as const } : e,
      );
      const p = { ...progress, entries };
      return evaluateCheckpoint({ ...plan, weeks }, p, resolved(asOf), asOf);
    };
    expect(quality.length).toBeGreaterThanOrEqual(4);
    expect(first(0)).toMatchObject({ action: 'none' });
    for (const n of [1, 2, 3]) {
      const e = first(n);
      expect(e.action, `${n} of ${n}`).toBe('none');
      expect(e.reason).toContain(`${n} of ${n} quality sessions completed`);
      expect(e.reason).toContain(`so ${4 - n} more to go.`);
    }
    // 3 of 4 is 75%: one more completed is 4 of 5.
    expect(first(4, 1).reason).toContain('so 1 more to go.');
    // 2 of 4 needs six more: 8 of 10.
    expect(first(4, 2).reason).toContain('so 6 more to go.');
    expect(first(4).action).toBe('raise');
  });

  it('not in the last 14 days before the race, unless a race proves it', () => {
    const plan = makePlan();
    const raceDay = plan.goal.date as string;
    const at = (left: number, races: VdotRaceInput[] = [], p = plan) => {
      const asOf = addDays(raceDay, -left);
      return evaluateCheckpoint(p, progressOf(plan, asOf).progress, resolved(asOf, races), asOf);
    };
    expect(at(15)).toMatchObject({ action: 'raise', source: 'unproven' });
    for (const left of [14, 7, 1]) {
      expect(at(left).action, `${left} days left`).toBe('none');
      expect(at(left).reason).toContain(`Your race on ${raceDay} is 14 days away or less`);
    }
    const proof = [race('r1', addDays(raceDay, -15), 52)];
    expect(at(14, proof)).toMatchObject({ action: 'raise', source: 'race' });
    // A plan to build fitness has no race.
    expect(at(14, [], { ...plan, kind: 'build' })).toMatchObject({ action: 'raise' });
  });

  it('says since when the sessions count, not at which level', () => {
    const plan = makePlan();
    const { progress } = progressOf(plan, LATER);
    const { reason } = evaluateCheckpoint(plan, progress, resolved(LATER), LATER);
    expect(reason).toContain(`quality sessions completed since ${START} with no warning signs`);
    expect(reason).toContain('steps up to VDOT 51');
    expect(reason).not.toContain('50');
  });

  it('not when readiness was flagged', () => {
    const plan = makePlan();
    const asOf = addDays(START, 28);
    const { progress } = progressOf(plan, asOf);
    const e = evaluateCheckpoint(plan, progress, resolved(asOf), asOf, {
      flags: [{ date: addDays(START, 10), kind: 'readiness' }],
    });
    expect(e.action).toBe('none');
  });

  it('never twice without a race', () => {
    const plan = makePlan();
    const asOf = addDays(START, 56);
    const { progress } = progressOf(plan, asOf);
    const once = withCheckpoint(plan, {
      date: addDays(START, 28),
      from: 50,
      to: 51,
      source: 'unproven',
      reason: 'x',
    });
    const e = evaluateCheckpoint(once, progress, resolved(asOf), asOf);
    expect(e.action).toBe('none');
    expect(e.reason).toContain('once without a race');
  });

  it('never on a marathon plan (its goal-VDOT schedule is the ceiling)', () => {
    const plan = makePlan(MARATHON, 18);
    const asOf = addDays(START, 35);
    const { progress } = progressOf(plan, asOf);
    const e = evaluateCheckpoint(plan, progress, resolved(asOf), asOf);
    expect(e.action).toBe('none');
    expect(e.reason).toContain('marathon');
    // A race still proves more.
    const r = evaluateCheckpoint(plan, progress, resolved(asOf, [race('m1', asOf, 55)]), asOf);
    expect(r.action).toBe('raise');
  });
});

describe('applyCheckpoint', () => {
  it('re-paces only the sessions from the checkpoint on and records it', () => {
    const plan = makePlan();
    const asOf = addDays(START, 17);
    const { progress, runs } = progressOf(plan, asOf);
    const e = evaluateCheckpoint(plan, progress, resolved(asOf, [race('r1', asOf, 52)]), asOf);
    const r = applyCheckpoint(plan, progress, e, { asOf, profile: PROFILE, runs });
    expect(r.validation.valid).toBe(true);
    expect(r.plan.checkpoints).toEqual([
      { date: asOf, from: 50, to: 51.5, source: 'race', sourceRef: 'r1', reason: e.reason },
    ]);
    expect(r.plan.replanReason).toBe(e.reason);
    for (const s of planSessions(r.plan)) {
      if (s.date < asOf) expect(s.session.vdot).toBe(50);
      else if (s.session.vdot !== undefined) expect(s.session.vdot).toBe(51.5);
    }
    // History is byte for byte the same.
    const before = new Map(
      plan.weeks.flatMap((w) => w.days.map((d) => [planDayDate(plan, w, d), d] as const)),
    );
    for (const w of r.plan.weeks) {
      for (const d of w.days) {
        const date = planDayDate(r.plan, w, d);
        if (date < asOf) expect(d).toEqual(before.get(date));
      }
    }
  });

  it('refuses anything but a raise', () => {
    const plan = makePlan();
    const e = evaluateCheckpoint(plan, null, resolved(START), START);
    expect(() =>
      applyCheckpoint(plan, null, e, { asOf: START, profile: PROFILE, runs: [] }),
    ).toThrow(RangeError);
  });

  it('the VDOT chart picks the recorded checkpoint up', () => {
    const plan = makePlan();
    const asOf = addDays(START, 17);
    const { progress, runs } = progressOf(plan, asOf);
    const e = evaluateCheckpoint(plan, progress, resolved(asOf, [race('r1', asOf, 52)]), asOf);
    const r = applyCheckpoint(plan, progress, e, { asOf, profile: PROFILE, runs });
    const h = vdotHistory({
      asOf: addDays(asOf, 1),
      profile: { vdot: 50, updatedAt: addDays(START, -1) },
      checkpoints: r.plan.checkpoints,
    });
    const step = h.steps.find((s) => s.source === 'checkpoint');
    expect(step).toMatchObject({ date: asOf, vdot: 51.5 });
  });
});

describe('readinessFlags', () => {
  it('flags the days whose resting HR trend is elevated', () => {
    const days: WellnessDay[] = [];
    for (let k = 0; k < 30; k++) days.push({ date: addDays(START, k), restingHr: 48 });
    days.push({ date: addDays(START, 30), restingHr: 60 });
    const flags = readinessFlags(days, START, addDays(START, 40));
    expect(flags).toEqual([{ date: addDays(START, 30), kind: 'readiness' }]);
    expect(readinessFlags(days, START, addDays(START, 29))).toEqual([]);
  });
});

describe('stored checkpoints (sync and --replan)', () => {
  let dir: string;
  beforeEach(async () => {
    dir = await mkdtemp(path.join(tmpdir(), 'stride-checkpoint-'));
  });
  afterEach(async () => {
    await rm(dir, { recursive: true, force: true });
  });

  const asActivity = (r: PlanHistoryRun, i: number) =>
    Activity.parse({
      id: `h${i}`,
      source: 'strava',
      sportType: 'run',
      name: 'Run',
      startDate: `${r.date}T07:00:00Z`,
      startDateLocal: `${r.date}T07:00:00Z`,
      distance: r.distanceM,
      movingTime: Math.round(r.distanceM * 0.33),
      elapsedTime: Math.round(r.distanceM * 0.34),
    });

  async function seed(
    store: LocalStore,
    plan: TrainingPlan,
    upTo: string,
    weeklyKm = 40,
    more: PlanHistoryRun[] = [],
  ) {
    await store.savePlan(plan);
    await store.saveProfile(
      AthleteProfile.parse({ vdot: 50, anchorsUpdatedAt: `${addDays(START, -1)}T00:00:00Z` }),
    );
    const { runs } = progressOf(plan, upTo, undefined, weeklyKm);
    await store.saveActivities([...runs, ...more].map(asActivity));
  }

  it('without a race nothing changes at 2 weeks, and the plan is not re-saved', async () => {
    const store = new LocalStore(dir);
    const plan = makePlan();
    const asOf = addDays(START, 14);
    await seed(store, plan, asOf);
    const run = await checkpointStoredPlan(store, `${asOf}T08:00:00Z`);
    expect(run).toMatchObject({ applied: false, checkpoint: { action: 'none', from: 50 } });
    expect(await store.loadPlan()).toEqual(plan);
    expect(await checkpointStoredPlan(new LocalStore(path.join(dir, 'empty')), asOf)).toBeNull();
  });

  it('a raise waits while a pain check-in saved in the plan holds today or later', async () => {
    const plan = makePlan();
    const asOf = addDays(START, 17);
    const holdTo = async (offset: number) => {
      const store = new LocalStore(path.join(dir, `to${offset}`));
      const to = addDays(asOf, offset);
      const hold = {
        from: addDays(START, 14),
        to,
        kind: 'easy',
        share: 0.7,
        cause: 'pain',
      } as const;
      const held = { ...plan, holds: [hold] };
      await seed(store, held, asOf);
      const tt = { id: 'tt1', date: addDays(START, 16), distanceM: 5000, timeSec: 1140 };
      await store.upsertTimeTrial(tt);
      return { store, held };
    };
    for (const offset of [0, 5]) {
      const { store, held } = await holdTo(offset);
      const run = await checkpointStoredPlan(store, `${asOf}T08:00:00Z`);
      expect(run).toMatchObject({ applied: false, checkpoint: { action: 'none', from: 50 } });
      expect(run?.checkpoint.reason).not.toMatch(/pain|hurt|injur/i);
      expect(await store.loadPlan()).toEqual(held);
      const view = await replanStoredPlan(store, `${asOf}T08:00:00Z`);
      if ('error' in view) throw new Error(view.error);
      expect(view.replan.vdot).toBe(50);
    }
    const { store } = await holdTo(-1);
    expect((await checkpointStoredPlan(store, `${asOf}T08:00:00Z`))?.applied).toBe(true);
  });

  it('a runner who misses Wednesday to Friday every week still gets a raise', async () => {
    const plan = makePlan();
    // A Saturday; on Monday the easy-only days after that week's gap are over.
    const trial = addDays(START, 26);
    const asOf = addDays(START, 28);
    const since = planSessions(plan)
      .filter((s) => s.date <= asOf && s.date !== trial && ![3, 4, 5].includes(isoWeekday(s.date)))
      .map((s) => ({
        date: s.date,
        distanceM: s.session.targetDistanceM ?? 5000,
        sportType: 'run' as const,
      }));
    const store = new LocalStore(dir);
    const run = { date: trial, distanceM: 5000, sportType: 'run' as const };
    await seed(store, plan, START, 40, [...since, run]);
    await store.upsertTimeTrial({ id: 'tt1', date: trial, distanceM: 5000, timeSec: 1130 });
    expect(await checkpointStoredPlan(store, `${asOf}T20:00:00Z`)).toMatchObject({
      applied: true,
      checkpoint: { action: 'raise', source: 'time_trial', sourceRef: 'tt1' },
    });
  });

  it.each([4, 9])('a raise waits for the return from %i days off, then comes', async (atLeast) => {
    const plan = makePlan();
    const sessions = planSessions(plan);
    // Back on a day with a session: a run on another day could stand in for one that was missed.
    const back = sessions.find((s) => s.date >= addDays(START, 14 + atLeast))?.date as string;
    const off = daysBetween(START, back) - 14;
    const days = off < 7 ? 2 : gapReturnDays(off);
    const at = async (day: number) => {
      const store = new LocalStore(path.join(dir, `${off}-${day}`));
      const asOf = addDays(back, day);
      const since = sessions
        .filter((s) => s.date >= back && s.date <= asOf)
        .map((s) => ({
          date: s.date,
          distanceM: s.session.targetDistanceM ?? 5000,
          sportType: 'run' as const,
        }));
      await seed(store, plan, addDays(START, 14), 40, since);
      await store.upsertTimeTrial({ id: 'tt1', date: back, distanceM: 5000, timeSec: 1130 });
      return { store, now: `${asOf}T20:00:00Z` };
    };
    for (let day = 0; day < days; day++) {
      const { store, now } = await at(day);
      expect(await checkpointStoredPlan(store, now)).toMatchObject({
        applied: false,
        checkpoint: { action: 'none', from: 50 },
      });
      expect(await store.loadPlan()).toEqual(plan);
      const view = await replanStoredPlan(store, now);
      if ('error' in view) throw new Error(view.error);
      expect(view.plan.checkpoints).toBeUndefined();
    }
    const { store, now } = await at(days);
    expect(await checkpointStoredPlan(store, now)).toMatchObject({
      applied: true,
      checkpoint: { action: 'raise', source: 'time_trial', sourceRef: 'tt1' },
    });
  });

  it.each([
    ['a race that moved', 35, 36, 1524, 5, 7, 5, '2026-05-26', '2026-06-02'],
    ['the race as it was', 15, 50, 1149, 6, 6, 0, '2026-05-11', undefined],
  ] as const)('a raise three weeks after a break leaves the runs before %s', async (...scene) => {
    const [, km, vdot, timeSec, runDaysPerWeek, longRunDay, extra, asOf, moved] = scene;
    const off = (d: string) => d >= addDays(asOf, -28) && d < addDays(asOf, -21);
    const metres = (p: TrainingPlan) => {
      const out = new Map<string, number>();
      for (const s of planSessions(p)) {
        if (s.date < asOf || s.session.type === 'race') continue;
        out.set(s.date, (out.get(s.date) ?? 0) + (s.session.targetDistanceM ?? 0));
      }
      return out;
    };
    const race = moved ?? addDays(START, 83 + extra);
    // Further away than a taper is long, the days are planned anew.
    const close = GOALS.filter(
      (g) => daysBetween(asOf, race) < newRaceMinDays(resolveRaceDistanceM(g)),
    );
    expect(close.length).toBeGreaterThan(0);
    for (const goal of close) {
      const profile = AthleteProfile.parse({
        vdot,
        anchorsUpdatedAt: `${addDays(START, -1)}T00:00:00Z`,
      });
      const currentVdot = { vdot, source: 'race' as const };
      const inputs = danielsPlanInputs({
        profile: PROFILE,
        runs: steady(km),
        asOf: addDays(START, -1),
        currentVdot,
      });
      const preferences = { units: 'km' as const, runDaysPerWeek, longRunDay };
      const built = buildAthletePlan(inputs, {
        goal: { ...goal, date: addDays(START, 83 + extra), preferences },
        startDate: START,
        weeks: 12,
        asOf: START,
        planId: 'p1',
      }).result.plan;
      const lived = live(built, km, asOf, 0);
      const runs = lived.runs.filter((r) => !off(r.date));
      const entries = lived.progress.entries.map((e) =>
        off(e.date) ? { ...e, status: 'missed' as const, actualDistanceM: undefined } : e,
      );
      const plan = moved
        ? (editPlan(
            built,
            { ...lived.progress, entries },
            { kind: 'goal', date: moved },
            { asOf, profile: PROFILE, runs, currentVdot },
          ).plan as TrainingPlan)
        : built;
      const store = new LocalStore(path.join(dir, goal.distance));
      await store.savePlan(plan);
      await store.saveProfile(profile);
      await store.saveActivities(runs.map(asActivity));
      const trial = { id: 'tt1', date: addDays(asOf, -1), distanceM: 5000, timeSec };
      await store.upsertTimeTrial(trial);
      const run = await checkpointStoredPlan(store, `${asOf}T08:00:00Z`);
      expect(run, goal.distance).toMatchObject({ applied: true, checkpoint: { action: 'raise' } });
      const was = metres(plan);
      const now = metres((await store.loadPlan()) as TrainingPlan);
      const days = (m: Map<string, number>) => [...m].filter(([, x]) => x > 0).map(([d]) => d);
      expect(days(was).length, goal.distance).toBeGreaterThan(2);
      expect(days(now), goal.distance).toEqual(days(was));
      for (const [d, m] of now) expect(m, d).toBeLessThanOrEqual((was.get(d) ?? 0) + 1);
    }
  });

  it('a raise that can only ease the saved plan is not applied, and still to come', async () => {
    const store = new LocalStore(dir);
    const date = addDays(START, 6 * 7 + 2);
    const old = { runDaysPerWeek: 5, longRunDay: isoWeekday(date), units: 'km' as const };
    const built = buildAthletePlan(
      danielsPlanInputs({
        profile: PROFILE,
        runs: history(6),
        asOf: addDays(START, -1),
        currentVdot: { vdot: 45, source: 'race' },
      }),
      {
        goal: { ...TENK, date, preferences: old },
        startDate: START,
        weeks: 6,
        asOf: START,
        planId: 'p1',
      },
    ).result.plan;
    const plan = { ...built, goal: { ...built.goal, preferences: { ...old, longRunDay: 7 } } };
    const asOf = addDays(START, 20);
    // Two weeks with next to no running, and no break on record: the raise would wait for the return from it.
    const steps = Array.from({ length: 14 }, (_, k) => ({
      date: addDays(asOf, -k - 1),
      distanceM: 100,
      sportType: 'run' as const,
    }));
    await seed(store, plan, addDays(asOf, -14), 6, steps);
    await store.saveProfile(
      AthleteProfile.parse({ vdot: 45, anchorsUpdatedAt: `${addDays(START, -1)}T00:00:00Z` }),
    );
    const tt = { id: 'tt1', date: addDays(asOf, -1), distanceM: 5000, timeSec: 1200 };
    await store.upsertTimeTrial(tt);
    const run = await checkpointStoredPlan(store, `${asOf}T08:00:00Z`);
    expect(run).toMatchObject({
      applied: false,
      eased: true,
      revision: 2,
      checkpoint: { action: 'raise', from: 45 },
    });
    const saved = await store.loadPlan();
    expect(saved?.checkpoints).toBeUndefined();
    expect(saved?.replanReason).toBeUndefined();
    expect(planTrainingVdot(saved as TrainingPlan, asOf)).toBe(45);
    // The raise still waits for a rebuild that fits.
    const next = await checkpointStoredPlan(store, `${addDays(asOf, 1)}T08:00:00Z`);
    expect(next?.checkpoint.action).toBe('raise');
  });

  it('a time trial after a plan made on a local evening counts, also when it was stored in UTC', async () => {
    const originalTz = process.env.TZ;
    process.env.TZ = 'America/Los_Angeles';
    try {
      const store = new LocalStore(dir);
      const made = addDays(START, 2);
      // 22:00 on `made` in Los Angeles, as earlier versions stored it: already the next day in UTC.
      const plan = { ...makePlan(), createdAt: `${addDays(made, 1)}T06:00:00.000Z` };
      const asOf = addDays(START, 17);
      await seed(store, plan, asOf);
      await store.upsertTimeTrial({
        id: 'tt1',
        date: addDays(made, 1),
        distanceM: 5000,
        timeSec: 1140,
      });
      const run = await checkpointStoredPlan(store, `${asOf}T08:00:00Z`);
      expect(run).toMatchObject({ applied: true, checkpoint: { action: 'raise' } });
      expect((await store.loadPrevPlan())?.plan).toEqual(plan);
    } finally {
      if (originalTz === undefined) delete process.env.TZ;
      else process.env.TZ = originalTz;
    }
  });

  it('a faster time trial raises, saves a revision and shows on the VDOT chart', async () => {
    const store = new LocalStore(dir);
    const plan = makePlan();
    const asOf = addDays(START, 17);
    await seed(store, plan, asOf);
    await store.upsertTimeTrial({
      id: 'tt1',
      date: addDays(START, 16),
      distanceM: 5000,
      timeSec: 1140,
    });
    const run = await checkpointStoredPlan(store, `${asOf}T08:00:00Z`);
    expect(run).toMatchObject({
      applied: true,
      revision: 2,
      checkpoint: { action: 'raise', to: 51.5 },
    });
    const saved = await store.loadPlan();
    expect(saved?.checkpoints).toHaveLength(1);
    expect(saved?.checkpoints?.[0]).toMatchObject({
      date: asOf,
      from: 50,
      to: 51.5,
      source: 'time_trial',
    });
    expect((await store.loadPrevPlan())?.plan).toEqual(plan);

    const h = await loadVdotHistoryView(store, `${addDays(asOf, 1)}T08:00:00Z`);
    expect(h.steps.some((s) => s.source === 'checkpoint' && s.date === asOf)).toBe(true);

    // A week later the same evidence is history: --replan keeps the new VDOT.
    const view = await replanStoredPlan(store, `${addDays(asOf, 7)}T08:00:00Z`);
    if ('error' in view) throw new Error(view.error);
    expect(view.replan.checkpoint.action).toBe('none');
    expect(view.replan.vdot).toBe(51.5);
    expect(view.plan.checkpoints).toHaveLength(1);
  });
});
