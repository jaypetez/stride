/**
 * PLAN-031: `replan` keeps history byte for byte and rebuilds the rest of the
 * season from the athlete's real state. Scenario tests; the property grid is
 * `replan.guardrail.test.ts`.
 */
import { readFileSync } from 'node:fs';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  Activity,
  AthleteProfile,
  type PlanProgress,
  type PlanProgressEntry,
  type RaceGoal,
  TrainingPlan,
} from '@stride/schemas';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import {
  buildAthletePlan,
  danielsPlanInputs,
  type PlanHistoryRun,
  planDayDate,
  planSessions,
  ReplanError,
  replan,
  replanEntryOptions,
  replanProgress,
  replanWeekStart,
  validatePlan,
} from '../src/coach/index';
import { DEMO_NOW_ISO } from '../src/fixtures';
import {
  demoReplanPlan,
  demoReplanView,
  replanStoredPlan,
  undoStoredReplan,
} from '../src/plan-replan-view';
import { addDays } from '../src/science/index';
import { LocalStore } from '../src/store/index';

const START = '2026-03-02';
const PROFILE = AthleteProfile.parse({});
const VDOT = { vdot: 48, source: 'race' as const };

/** Six weeks of runs before the plan at about `weeklyKm`. */
function history(weeklyKm: number): PlanHistoryRun[] {
  const out: PlanHistoryRun[] = [];
  for (let k = 1; k <= 42; k++) {
    const dow = k % 7;
    if (dow === 0 || dow === 3) continue;
    const km = dow === 1 ? weeklyKm * 0.3 : (weeklyKm * 0.7) / 4;
    out.push({ date: addDays(START, -k), distanceM: km * 1000, sportType: 'run' });
  }
  return out;
}

function makePlan(goal: RaceGoal, weeks: number, weeklyKm = 40): TrainingPlan {
  const inputs = danielsPlanInputs({
    profile: PROFILE,
    runs: history(weeklyKm),
    asOf: addDays(START, -1),
    currentVdot: VDOT,
  });
  return buildAthletePlan(inputs, {
    goal: { ...goal, date: goal.date ?? addDays(START, weeks * 7 - 1) },
    startDate: START,
    weeks,
    asOf: `${START}T07:00:00Z`,
    planId: 'p1',
  }).result.plan;
}

/** Progress and runs for a plan as of `asOf`: `ran(date)` says how much of each session was run. */
function lived(
  plan: TrainingPlan,
  asOf: string,
  ran: (date: string) => number,
  weeklyKm = 40,
): { progress: PlanProgress; runs: PlanHistoryRun[] } {
  const entries: PlanProgressEntry[] = [];
  const runs = history(weeklyKm);
  for (const s of planSessions(plan)) {
    if (s.date >= asOf) continue;
    const f = ran(s.date);
    const planned = s.session.targetDistanceM ?? 0;
    const base = { key: s.key, date: s.date, index: s.index };
    if (f <= 0 || planned <= 0) {
      entries.push({ ...base, status: 'missed', source: 'matcher' });
      continue;
    }
    runs.push({ date: s.date, distanceM: planned * f, sportType: 'run' });
    entries.push({
      ...base,
      status: f >= 0.8 ? 'completed' : 'partial',
      activityId: `a-${s.key}`,
      actualDistanceM: Math.round(planned * f),
      source: 'matcher',
    });
  }
  return { progress: { planId: plan.id, updatedAt: asOf, entries, overrides: [] }, runs };
}

const TENK: RaceGoal = { distance: '10k', name: '10k' };

describe('replan: history is immutable', () => {
  it('keeps every day before asOf and the completed days of the current week byte for byte', () => {
    const plan = makePlan(TENK, 10);
    const asOf = addDays(START, 4 * 7 + 3); // week 5, day 4
    const { progress, runs } = lived(plan, asOf, () => 1);
    // Today's run is already done: today's day is history too.
    const today = planSessions(plan).find((s) => s.date === asOf);
    if (today) {
      progress.entries.push({
        key: today.key,
        date: today.date,
        index: today.index,
        status: 'completed',
        activityId: 'today',
        actualDistanceM: today.session.targetDistanceM ?? 0,
        source: 'matcher',
      });
    }
    const r = replan(plan, progress, { asOf, profile: PROFILE, runs, currentVdot: VDOT });

    const days = (p: TrainingPlan) =>
      new Map(p.weeks.flatMap((w) => w.days.map((d) => [planDayDate(p, w, d), d] as const)));
    const before = days(plan);
    const after = days(r.plan);
    for (const [date, d] of before) {
      if (date < asOf || (today && date === asOf)) {
        expect(JSON.stringify(after.get(date))).toBe(JSON.stringify(d));
      }
    }
    for (const w of plan.weeks.slice(0, 4)) {
      expect(JSON.stringify(r.plan.weeks[w.weekNumber - 1])).toBe(JSON.stringify(w));
    }
    if (today) expect(r.keptDays).toContain(asOf);
    expect(r.regeneratedDays.every((d) => d >= asOf)).toBe(true);
    // Progress of kept days is unchanged; nothing points at a regenerated day.
    const keptEntries = progress.entries.filter((e) => !r.regeneratedDays.includes(e.date));
    expect(JSON.stringify(r.progress?.entries)).toBe(JSON.stringify(keptEntries));
  });

  it('keeps the race date, the plan length and the taper; the last day is the race', () => {
    const plan = makePlan(TENK, 12);
    const asOf = addDays(START, 6 * 7 + 1);
    const { progress, runs } = lived(plan, asOf, () => 1);
    const r = replan(plan, progress, { asOf, profile: PROFILE, runs, currentVdot: VDOT });
    expect(r.plan.weeks).toHaveLength(12);
    expect(r.plan.startDate).toBe(plan.startDate);
    expect(r.plan.endDate).toBe(plan.endDate);
    expect(r.plan.goal).toEqual(plan.goal);
    const last = r.plan.weeks.at(-1)?.days.at(-1);
    expect(last?.date).toBe(plan.goal.date);
    expect(last?.sessions.some((s) => s.type === 'race')).toBe(true);
    expect(r.validation.valid).toBe(true);
    expect(
      r.validation.violations.filter(
        (v) => v.rule.startsWith('daniels.taper') && v.severity === 'error',
      ),
    ).toEqual([]);
  });

  it('stamps the revision fields (additive) and keeps the plan id so progress carries over', () => {
    const plan = makePlan(TENK, 8);
    const asOf = addDays(START, 15);
    const { progress, runs } = lived(plan, asOf, () => 1);
    const r1 = replan(plan, progress, {
      asOf,
      reason: '  new 5k result  ',
      profile: PROFILE,
      runs,
      currentVdot: VDOT,
    });
    expect(r1.plan.id).toBe(plan.id);
    expect(r1.plan.revision).toBe(2);
    expect(r1.plan.replannedFrom).toBe(asOf);
    expect(r1.plan.replanReason).toBe('new 5k result');
    expect(TrainingPlan.parse(r1.plan)).toEqual(r1.plan);
    const r2 = replan(r1.plan, r1.progress, { asOf, profile: PROFILE, runs, currentVdot: VDOT });
    expect(r2.plan.revision).toBe(3);
    expect(r2.plan.replanReason).toBeUndefined();
  });

  it('is deterministic', () => {
    const plan = makePlan({ distance: 'half', name: 'half' }, 14);
    const asOf = addDays(START, 40);
    const { progress, runs } = lived(plan, asOf, (d) => (d.endsWith('5') ? 0 : 1));
    const a = replan(plan, progress, { asOf, profile: PROFILE, runs, currentVdot: VDOT });
    const b = replan(plan, progress, { asOf, profile: PROFILE, runs, currentVdot: VDOT });
    expect(JSON.stringify(a)).toBe(JSON.stringify(b));
  });
});

describe('replan: start state from reality', () => {
  it('builds from the new VDOT', () => {
    const plan = makePlan(TENK, 10);
    const asOf = addDays(START, 28);
    const { progress, runs } = lived(plan, asOf, () => 1);
    const r = replan(plan, progress, {
      asOf,
      profile: PROFILE,
      runs,
      currentVdot: { vdot: 52, source: 'time_trial' },
    });
    expect(r.inputs.vdot).toBe(52);
    const future = r.plan.weeks.slice(4).flatMap((w) => w.days.flatMap((d) => d.sessions));
    expect(future.filter((s) => s.type !== 'rest').every((s) => s.vdot === 52)).toBe(true);
  });

  it('never moves missed load into later weeks: two missed weeks lower the rebuilt weeks', () => {
    const plan = makePlan(TENK, 12, 50);
    const asOf = addDays(START, 6 * 7);
    const done = lived(plan, asOf, () => 1, 50);
    const missed = lived(plan, asOf, (d) => (d >= addDays(asOf, -14) ? 0 : 1), 50);
    const a = replan(plan, done.progress, {
      asOf,
      profile: PROFILE,
      runs: done.runs,
      currentVdot: VDOT,
    });
    const b = replan(plan, missed.progress, {
      asOf,
      profile: PROFILE,
      runs: missed.runs,
      currentVdot: VDOT,
    });
    expect(b.inputs.measuredWeeklyKm).toBeLessThan(a.inputs.measuredWeeklyKm);
    for (let w = 6; w < 12; w++) {
      expect(b.plan.weeks[w]?.targetDistanceKm ?? 0).toBeLessThanOrEqual(
        (a.plan.weeks[w]?.targetDistanceKm ?? 0) + 0.05,
      );
      expect(b.plan.weeks[w]?.targetDistanceKm ?? 0).toBeLessThanOrEqual(
        (plan.weeks[w]?.targetDistanceKm ?? 0) + 0.05,
      );
    }
    const real = missed.runs
      .filter((x) => x.date < asOf)
      .map((x) => ({ date: x.date, distanceM: Math.round(x.distanceM) }));
    expect(validatePlan(b.plan, { recentRuns: real }).valid).toBe(true);
  });

  it('does not repeat phase I once phase II was reached', () => {
    const week = (danielsPhase: 'I' | 'II' | 'III' | 'IV') => ({
      weekNumber: 1,
      phase: 'base' as const,
      danielsPhase,
      focus: '',
      days: [],
    });
    expect(replanEntryOptions([week('I')])).toEqual({});
    expect(replanEntryOptions([week('I'), week('II')])).toEqual({ skipPhaseI: true });
    expect(replanEntryOptions([week('II'), week('III')])).toEqual({ startAtIII: true });
    const plan = makePlan(TENK, 16);
    const asOf = addDays(START, 8 * 7);
    const { progress, runs } = lived(plan, asOf, () => 1);
    const r = replan(plan, progress, { asOf, profile: PROFILE, runs, currentVdot: VDOT });
    expect(r.plan.weeks.slice(8).some((w) => w.danielsPhase === 'I')).toBe(false);
  });
});

describe('replan: edges', () => {
  it('before the plan starts it rebuilds every week', () => {
    const plan = makePlan(TENK, 8);
    const r = replan(plan, null, {
      asOf: addDays(START, -3),
      profile: PROFILE,
      runs: history(40),
      currentVdot: VDOT,
    });
    expect(r.keptDays).toEqual([]);
    expect(r.fromWeek).toBe(1);
    expect(r.plan.replannedFrom).toBe(START);
    expect(r.progress).toBeNull();
  });

  it('refuses a finished plan and a plan that does not end on its race date', () => {
    const plan = makePlan(TENK, 4);
    const opts = { profile: PROFILE, runs: history(40), currentVdot: VDOT };
    expect(() => replan(plan, null, { ...opts, asOf: addDays(START, 28) })).toThrow(ReplanError);
    try {
      replan(plan, null, { ...opts, asOf: addDays(START, 40) });
    } catch (e) {
      expect((e as ReplanError).code).toBe('plan-finished');
    }
    const moved = { ...plan, goal: { ...plan.goal, date: addDays(plan.goal.date ?? START, 3) } };
    try {
      replan(moved, null, { ...opts, asOf: addDays(START, 8) });
      expect.unreachable();
    } catch (e) {
      expect((e as ReplanError).code).toBe('misaligned');
    }
  });

  it('re-plans in race week', () => {
    const plan = makePlan(TENK, 6);
    const asOf = addDays(START, 5 * 7 + 2);
    const { progress, runs } = lived(plan, asOf, () => 1);
    const r = replan(plan, progress, { asOf, profile: PROFILE, runs, currentVdot: VDOT });
    expect(r.validation.valid).toBe(true);
    expect(
      r.plan.weeks
        .at(-1)
        ?.days.at(-1)
        ?.sessions.some((s) => s.type === 'race'),
    ).toBe(true);
  });

  it('re-plans a build block, also with fewer than 4 weeks left', () => {
    const inputs = danielsPlanInputs({
      profile: PROFILE,
      runs: history(40),
      asOf: addDays(START, -1),
      currentVdot: VDOT,
    });
    const plan = buildAthletePlan(inputs, {
      goal: TENK,
      startDate: START,
      weeks: 6,
      asOf: START,
      planId: 'b1',
      kind: 'build',
    }).result.plan;
    for (const day of [10, 30]) {
      const asOf = addDays(START, day);
      const { progress, runs } = lived(plan, asOf, () => 1);
      const r = replan(plan, progress, { asOf, profile: PROFILE, runs, currentVdot: VDOT });
      expect(r.plan.kind).toBe('build');
      expect(r.plan.weeks).toHaveLength(6);
      expect(
        r.plan.weeks
          .flatMap((w) => w.days.flatMap((d) => d.sessions))
          .some((s) => s.type === 'race'),
      ).toBe(false);
    }
  });

  it('a plan.json written by main (legacy, no methodology) re-plans: its past is kept', () => {
    const here = path.dirname(fileURLToPath(import.meta.url));
    const raw = JSON.parse(readFileSync(path.join(here, 'fixtures', 'plan-main.json'), 'utf8'));
    const legacy = TrainingPlan.parse(raw);
    const asOf = addDays(legacy.startDate, 9);
    const r = replan(legacy, null, {
      asOf,
      profile: PROFILE,
      runs: history(40),
      currentVdot: VDOT,
    });
    expect(JSON.stringify(r.plan.weeks[0])).toBe(JSON.stringify(legacy.weeks[0]));
    expect(r.plan.methodology).toBe('daniels');
    expect(r.plan.weeks).toHaveLength(legacy.weeks.length);
    expect(replanWeekStart(legacy, asOf)).toBe(addDays(legacy.startDate, 7));
  });

  it('replanProgress drops only entries and overrides of regenerated days', () => {
    const progress: PlanProgress = {
      planId: 'p',
      updatedAt: 'x',
      entries: [
        {
          key: '2026-03-02.0',
          date: '2026-03-02',
          index: 0,
          status: 'completed',
          source: 'matcher',
        },
        { key: '2026-03-05.0', date: '2026-03-05', index: 0, status: 'missed', source: 'matcher' },
      ],
      overrides: [{ key: '2026-03-06.0', action: 'skipped', setAt: 'x' }],
    };
    const plan = { id: 'p' } as TrainingPlan;
    const out = replanProgress(plan, progress, new Set(['2026-03-05', '2026-03-06']));
    expect(out?.entries.map((e) => e.key)).toEqual(['2026-03-02.0']);
    expect(out?.overrides).toEqual([]);
    expect(replanProgress({ id: 'other' } as TrainingPlan, progress, new Set())).toBe(progress);
  });
});

describe('replan surfaces (core)', () => {
  let dir: string;
  beforeEach(async () => {
    dir = await mkdtemp(path.join(tmpdir(), 'stride-replan-'));
  });
  afterEach(async () => {
    await rm(dir, { recursive: true, force: true });
  });

  it('the demo re-plan is valid, read-only and byte-identical across runs', () => {
    const a = demoReplanView(DEMO_NOW_ISO, 'demo');
    const b = demoReplanView(DEMO_NOW_ISO, 'demo');
    expect(JSON.stringify(a)).toBe(JSON.stringify(b));
    if ('error' in a) throw new Error(a.error);
    expect(a.validation.valid).toBe(true);
    expect(a.plan.revision).toBe(2);
    expect(a.replan.reason).toBe('demo');
    const original = demoReplanPlan(DEMO_NOW_ISO);
    expect(a.plan.weeks.slice(0, 3)).toEqual(original.weeks.slice(0, 3));
  });

  it('saves the re-plan with one level of undo', async () => {
    const store = new LocalStore(dir);
    const plan = makePlan(TENK, 8);
    await store.savePlan(plan);
    const asOf = `${addDays(START, 17)}T08:00:00Z`;
    const acts = history(40).map((r, i) =>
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
      }),
    );
    await store.saveActivities(acts);
    expect(await undoStoredReplan(store, asOf)).toBeNull();

    const view = await replanStoredPlan(store, asOf, 'missed a week');
    if ('error' in view) throw new Error(view.error);
    const saved = await store.loadPlan();
    expect(saved?.revision).toBe(2);
    expect(saved?.replanReason).toBe('missed a week');
    expect((await store.loadPrevPlan())?.plan).toEqual(plan);

    const restored = await undoStoredReplan(store, asOf);
    expect(restored).toEqual({ plan, reasons: [] });
    expect(await store.loadPlan()).toEqual(plan);
    expect(await store.loadPrevPlan()).toBeNull();
    expect(await undoStoredReplan(store, asOf)).toBeNull();
  });

  it('refuses without a saved plan, and undo refuses after a new plan replaced the re-plan', async () => {
    const store = new LocalStore(dir);
    expect(await replanStoredPlan(store, `${START}T00:00:00Z`)).toEqual({ error: 'no_plan' });
    const plan = makePlan(TENK, 8);
    await store.savePlan(plan);
    const view = await replanStoredPlan(store, `${addDays(START, 10)}T00:00:00Z`);
    if ('error' in view) throw new Error(view.error);
    await store.savePlan({ ...plan, id: 'fresh' });
    expect(await undoStoredReplan(store, `${addDays(START, 10)}T00:00:00Z`)).toBeNull();
  });
});
