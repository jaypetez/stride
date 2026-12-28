/**
 * Guardrail test for the illness told in a note (#1279): the CLI and the API keep it by
 * the apps' rules. It never adds training to a day it holds, no milder answer ends it early,
 * no longer long run (#1219) comes within 14 days after it, and nothing says what it was.
 */
import { mkdtemp, readdir, readFile, rm, stat, utimes, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import {
  AthleteProfile,
  RaceGoal,
  type TrainingPlan,
  type WorkoutSuggestion,
} from '@stride/schemas';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import {
  answerCheckIn,
  confirmCleared,
  deleteCheckIn,
  forgetOldCheckIn,
  rememberNote,
} from '../src/check-in';
import {
  buildAthletePlan,
  buildCoachContext,
  type CoachLLM,
  danielsPlanInputs,
  EXTRA_LONG_RUN_WAIT_DAYS,
  generatePlan,
  hasHardWork,
  isExtraLongRunWeek,
  type PlanHistoryRun,
  planDayDate,
  planToIcs,
  suggestNextWorkout,
} from '../src/coach/index';
import { DEMO_PROFILE, demoActivity, demoGoal, demoHistory } from '../src/fixtures';
import {
  CHECK_IN_UNSAVED,
  keptCheckIn,
  keptFlags,
  loadKeptCheckIn,
  planAsHeld,
} from '../src/kept-check-in';
import { loadPacePlanView } from '../src/pace-plan-view';
import { loadPlanToday } from '../src/plan-disruption-view';
import { loadPlanProgressView } from '../src/plan-progress-view';
import {
  checkpointStoredPlan,
  demoReplanPlan,
  loadLongRunsWait,
  replanStoredPlan,
  undoStoredReplan,
} from '../src/plan-replan-view';
import { loadPlanView } from '../src/plan-view-data';
import { addDays, eachDay } from '../src/science/dates';
import { LocalStore } from '../src/store/index';
import { demoCurrentVdot } from '../src/time-trials';

const DAY = '2026-07-09';
const at = (day: string) => `${day}T08:00:00Z`;
const NOW = at(DAY);
const FEVER = 'feverish since last night';
const COLD = 'I have a cold';
const STOP = 'chest pain on the hills';
/** Any word that would say what was reported. */
const NAMES = /fever|\bill\b|illness|sick|\bcold\b|cardiac|systemic|above_neck|chest|symptom/i;

let dir: string;
let store: LocalStore;
beforeEach(async () => {
  dir = await mkdtemp(path.join(os.tmpdir(), 'stride-kept-'));
  store = new LocalStore(dir);
});
afterEach(async () => {
  vi.restoreAllMocks();
  await rm(dir, { recursive: true, force: true });
});

const file = () => path.join(dir, 'check-in.json');
const phaseOn = async (day: string) => (await loadKeptCheckIn(store, at(day))).hold?.phase ?? null;
const daysOf = (plan: TrainingPlan) =>
  plan.weeks.flatMap((w) =>
    w.days.map((d) => ({ date: planDayDate(plan, w, d), sessions: d.sessions })),
  );
const metres = (sessions: readonly WorkoutSuggestion[]) =>
  sessions.reduce((sum, s) => sum + (s.targetDistanceM ?? 0), 0);

describe('what is kept', () => {
  it('is the kind and the days, for the owner only, and never the note', async () => {
    await rememberNote(store, `${FEVER}, my mother is worried`, NOW);
    expect(JSON.parse(await readFile(file(), 'utf8'))).toEqual({
      symptom: 'systemic',
      answeredOn: DAY,
      since: DAY,
    });
    if (process.platform !== 'win32') expect((await stat(file())).mode & 0o777).toBe(0o600);
    expect(await readdir(dir)).toEqual(['check-in.json']);
  });

  it('holds a fever for two days of rest and two easy days, a head cold for that day', async () => {
    await rememberNote(store, FEVER, NOW);
    const phases = await Promise.all([0, 1, 2, 3, 4].map((d) => phaseOn(addDays(DAY, d))));
    expect(phases).toEqual(['rest', 'rest', 'easy', 'easy', null]);
    await deleteCheckIn(store, NOW);
    await rememberNote(store, COLD, NOW);
    expect(await phaseOn(DAY)).toBe('easy');
    expect(await phaseOn(addDays(DAY, 1))).toBeNull();
  });

  it('no note ends a hold early: not a milder one, and not one without an illness', async () => {
    await rememberNote(store, FEVER, NOW);
    for (const note of [COLD, 'feeling great', undefined, '']) {
      await rememberNote(store, note, at(addDays(DAY, 1)));
      expect(await phaseOn(addDays(DAY, 1))).toBe('rest');
    }
    await rememberNote(store, STOP, at(addDays(DAY, 1)));
    for (const note of [FEVER, COLD, 'feeling great']) {
      await rememberNote(store, note, at(addDays(DAY, 40)));
      expect(await phaseOn(addDays(DAY, 40))).toBe('stopped');
    }
  });

  it('only clearance ends a stop, and only a stop', async () => {
    await rememberNote(store, STOP, NOW);
    expect(await deleteCheckIn(store, NOW)).toBe('needs_clearance');
    await answerCheckIn(store, 'none', NOW);
    expect(await phaseOn(addDays(DAY, 400))).toBe('stopped');
    expect(await confirmCleared(store, NOW)).toBe('removed');
    // Only the last day is left, for the longer long runs; a deletion takes it too, as in the app.
    expect(JSON.parse(await readFile(file(), 'utf8'))).toEqual({ lastHeld: DAY });
    expect(await loadKeptCheckIn(store, NOW)).toMatchObject({ hold: null, held: [] });
    expect(await deleteCheckIn(store, NOW)).toBe('removed');
    expect(await readdir(dir)).toEqual([]);

    await rememberNote(store, FEVER, NOW);
    expect(await confirmCleared(store, NOW)).toBe('nothing');
    expect(await phaseOn(DAY)).toBe('rest');
    expect(await deleteCheckIn(store, NOW)).toBe('removed');
    expect(await deleteCheckIn(store, NOW)).toBe('nothing');
  });

  it.each([
    ['cut off', '{"symptom":"systemic"'],
    ['empty', ''],
    ['null', 'null'],
    ['another shape', '{"symptom":"systemic","answeredOn":"2026-07-09"}'],
    [
      'a date that is none',
      '{"symptom":"systemic","answeredOn":"2026-02-30","since":"2026-02-30"}',
    ],
    ['more than an answer', `{"symptom":"systemic","answeredOn":"${DAY}","since":"${DAY}","x":1}`],
  ])('a file that is %s stops training, and only an answer ends that', async (_, raw) => {
    const err = vi.spyOn(process.stderr, 'write').mockImplementation(() => true);
    await writeFile(file(), raw);
    expect(await loadKeptCheckIn(store, NOW)).toMatchObject({ stopped: true, unreadable: true });
    expect(await deleteCheckIn(store, NOW)).toBe('unreadable');
    expect(await confirmCleared(store, NOW)).toBe('unreadable');
    // A note of something milder may not hide what the file said.
    expect((await rememberNote(store, COLD, NOW)).stopped).toBe(true);
    expect(await readFile(file(), 'utf8')).toBe(raw);
    expect((await answerCheckIn(store, 'above_neck', NOW)).hold?.phase).toBe('easy');
    expect(err.mock.calls.join('')).not.toMatch(NAMES);
  });

  it('still holds for this request when it cannot be saved, says so, and logs no kind', async () => {
    const err = vi.spyOn(process.stderr, 'write').mockImplementation(() => true);
    const full = Object.assign(new Error('fever'), { code: 'ENOSPC' });
    vi.spyOn(store, 'updateCheckIn').mockRejectedValue(full);
    const kept = await rememberNote(store, FEVER, NOW);
    expect(kept).toMatchObject({ unsaved: true, hold: { phase: 'rest' } });
    expect(keptFlags(kept, FEVER).join(' ')).toMatch(/could not save/);
    expect(err.mock.calls.join('')).toMatch(/ENOSPC/);
    expect(err.mock.calls.join('')).not.toMatch(NAMES);
  });

  it('says so too when the reason of a re-plan tells of a stop that cannot be saved', async () => {
    vi.spyOn(process.stderr, 'write').mockImplementation(() => true);
    expect(await replanStoredPlan(store, NOW, STOP)).toMatchObject({
      message: expect.not.stringContaining(CHECK_IN_UNSAVED),
    });
    vi.spyOn(store, 'updateCheckIn').mockRejectedValue(new Error('full'));
    expect(await replanStoredPlan(store, NOW, STOP)).toMatchObject({
      error: 'safety-stop',
      message: expect.stringContaining(CHECK_IN_UNSAVED),
    });
  });

  it('two processes at once never lose a stop', async () => {
    // Each store has its own write queue, as the CLI and the API have.
    for (let i = 0; i < 20; i++) {
      const [cli, api] = [new LocalStore(dir), new LocalStore(dir)];
      await Promise.all([
        rememberNote(cli, COLD, NOW),
        rememberNote(api, STOP, NOW),
        answerCheckIn(cli, 'none', NOW),
        rememberNote(api, FEVER, NOW),
        deleteCheckIn(new LocalStore(dir), NOW),
      ]);
      expect(await phaseOn(DAY)).toBe('stopped');
      await confirmCleared(store, NOW);
    }
    expect(await readdir(dir)).toEqual(['check-in.json']);
  });

  it('takes over the lock of a process that died', async () => {
    const lock = path.join(dir, 'check-in.lock');
    await writeFile(lock, '');
    const old = new Date(Date.now() - 60_000);
    await utimes(lock, old, old);
    expect((await rememberNote(store, STOP, NOW)).unsaved).toBeUndefined();
    expect(await readdir(dir)).toEqual(['check-in.json']);
  });

  it('is deleted once it is over and nothing waits for it', async () => {
    await rememberNote(store, FEVER, NOW);
    const last = addDays(DAY, 3 + EXTRA_LONG_RUN_WAIT_DAYS);
    await forgetOldCheckIn(store, at(last));
    expect(await readdir(dir)).toEqual(['check-in.json']);
    await forgetOldCheckIn(store, at(addDays(last, 1)));
    expect(await readdir(dir)).toEqual([]);
    await rememberNote(store, STOP, NOW);
    await forgetOldCheckIn(store, at(addDays(DAY, 400)));
    expect(await phaseOn(addDays(DAY, 400))).toBe('stopped');
  });
});

/** The demo runner with a saved plan, as a live store. */
async function seed(): Promise<TrainingPlan> {
  const plan = demoReplanPlan(NOW);
  await store.saveProfile(DEMO_PROFILE);
  await store.savePlan(plan);
  await store.saveGoal(demoGoal(NOW));
  await store.saveActivities([...demoHistory(), demoActivity()]);
  return plan;
}

const context = (day: string) =>
  buildCoachContext({
    activities: [...demoHistory(), demoActivity()],
    profile: DEMO_PROFILE,
    goal: demoGoal(NOW),
    asOfDate: at(day),
  });

/** A Claude that must not be asked. */
const noLlm: CoachLLM = {
  complete: () => Promise.reject(new Error('asked')),
  parse: () => Promise.reject(new Error('asked')),
} as unknown as CoachLLM;

describe('on the days after the note', () => {
  it('the suggested run rests or is easy, no longer than without it, and asks no model', async () => {
    const complete = vi.spyOn(noLlm, 'complete');
    await rememberNote(store, FEVER, NOW);
    for (const day of eachDay(DAY, addDays(DAY, 3))) {
      const { hold } = await loadKeptCheckIn(store, at(day));
      const params = { context: context(day), profile: DEMO_PROFILE };
      const free = await suggestNextWorkout(params);
      const next = await suggestNextWorkout({ ...params, hold, deps: { llm: noLlm } });
      expect(hold?.phase === 'rest' ? ['rest'] : ['rest', 'easy', 'recovery']).toContain(next.type);
      expect(next.targetDurationSec ?? 0).toBeLessThanOrEqual(
        Math.min(45 * 60, free.targetDurationSec ?? 0),
      );
      expect(next.rationale).not.toMatch(NAMES);
    }
    expect(complete).not.toHaveBeenCalled();
  });

  it('the stricter of the kept answer and the note sets the day, whichever way round', async () => {
    const reach = async (kept: string, note: string) => {
      await deleteCheckIn(store, NOW);
      await rememberNote(store, kept, NOW);
      const { hold } = await loadKeptCheckIn(store, NOW);
      const params = { context: context(DAY), profile: DEMO_PROFILE, note, hold };
      const plan = await loadPlanToday(store, NOW, { note });
      return { next: await suggestNextWorkout(params), plan };
    };
    await seed();
    for (const [kept, note] of [
      [COLD, FEVER],
      [FEVER, COLD],
      [FEVER, FEVER],
    ] as const) {
      const { next, plan } = await reach(kept, note);
      expect(next.type).toBe('rest');
      expect(plan?.today?.every((s) => s.type === 'rest')).toBe(true);
    }
    const cold = await reach(COLD, COLD);
    expect(['easy', 'recovery', 'rest']).toContain(cold.next.type);
    const stop = await reach(COLD, STOP);
    expect(stop.next.rationale).toMatch(/Stop exercising/);
    expect(stop.plan?.halted).toBe(true);

    // On the easy days after a fever, a fever told again in an unsaved note rests again.
    const easy = addDays(DAY, 2);
    await deleteCheckIn(store, NOW);
    await rememberNote(store, FEVER, NOW);
    const { hold } = await loadKeptCheckIn(store, at(easy));
    expect(hold?.phase).toBe('easy');
    const params = { context: context(easy), profile: DEMO_PROFILE, hold };
    expect((await suggestNextWorkout({ ...params, note: FEVER })).type).toBe('rest');
    const plan = await loadPlanToday(store, at(easy), { note: FEVER });
    expect(plan?.today?.every((s) => s.type === 'rest')).toBe(true);
  });

  it('a stop suggests nothing, also with a note that says all is well', async () => {
    await rememberNote(store, STOP, NOW);
    const { hold } = await loadKeptCheckIn(store, at(addDays(DAY, 9)));
    const next = await suggestNextWorkout({
      context: context(addDays(DAY, 9)),
      profile: DEMO_PROFILE,
      note: 'feeling great',
      hold,
      deps: { llm: noLlm },
    });
    expect(next).toMatchObject({ type: 'rest', rationale: 'Training is paused.' });
  });

  it('the plan, its progress and today are eased on the held days, and say no kind', async () => {
    const plan = await seed();
    await rememberNote(store, FEVER, NOW);
    for (const day of eachDay(addDays(DAY, 1), addDays(DAY, 3))) {
      const today = await loadPlanToday(store, at(day));
      const view = await loadPlanView(store, at(day));
      const progress = await loadPlanProgressView(store, at(day));
      const { hold } = await loadKeptCheckIn(store, at(day));
      const allowed = hold?.phase === 'rest' ? ['rest'] : ['rest', 'easy', 'recovery', 'strides'];
      for (const s of today?.today ?? []) expect(allowed).toContain(s.type);
      const shown = daysOf(view?.plan as TrainingPlan);
      for (const d of shown.filter((x) => x.date >= day && x.date <= (hold?.until ?? ''))) {
        const was = daysOf(plan).find((x) => x.date === d.date)?.sessions ?? [];
        expect(d.sessions.some(hasHardWork)).toBe(false);
        expect(metres(d.sessions)).toBeLessThanOrEqual(metres(was));
        for (const s of progress?.sessions.filter((x) => x.date === d.date) ?? []) {
          expect(['rest', 'easy', 'recovery', 'strides']).toContain(s.type);
        }
      }
      expect(today?.illness).toBe('none');
      const said = JSON.stringify([today, view, progress]).replaceAll('"illness":"none"', '');
      expect(said).not.toMatch(NAMES);
      expect(planToIcs(view?.plan as TrainingPlan, { now: at(day) })).not.toMatch(NAMES);
    }
    // Shown only: the saved plan is as it was, and comes back when the hold is over.
    expect(await store.loadPlan()).toEqual(plan);
    expect((await loadPlanView(store, at(addDays(DAY, 4))))?.plan).toEqual(plan);
  });

  it('a stop halts today, every day ahead, a re-plan, and the targets of the race', async () => {
    const plan = await seed();
    await rememberNote(store, STOP, NOW);
    const later = at(addDays(DAY, 5));
    const today = await loadPlanToday(store, later);
    expect(today).toMatchObject({ halted: true, today: null, illness: 'none' });
    expect(today?.reasons.join(' ')).toMatch(/Training is paused.*clinician has cleared you/);
    const view = await loadPlanView(store, later);
    for (const d of daysOf(view?.plan as TrainingPlan).filter((x) => x.date >= later)) {
      for (const s of d.sessions) expect(['rest', 'race']).toContain(s.type);
    }
    expect(await replanStoredPlan(store, later)).toMatchObject({ error: 'safety-stop' });
    expect(await loadPacePlanView(store, later)).toMatchObject({ target: null, pacing: null });
    expect(await store.loadPlan()).toEqual(plan);
  });

  it('a re-plan gives no held day more than it had, or anything hard, and no VDOT raise', async () => {
    const plan = await seed();
    await rememberNote(store, FEVER, NOW);
    const out = await replanStoredPlan(store, NOW);
    if ('error' in out) throw new Error(out.error);
    const saved = daysOf((await store.loadPlan()) as TrainingPlan);
    for (const d of saved.filter((x) => x.date >= DAY && x.date <= addDays(DAY, 3))) {
      const was = daysOf(plan).find((x) => x.date === d.date)?.sessions ?? [];
      expect(d.sessions.some(hasHardWork)).toBe(false);
      expect(metres(d.sessions)).toBeLessThanOrEqual(metres(was));
    }
    expect(out.replan.checkpoint.action).not.toBe('raise');
    expect((await checkpointStoredPlan(store, NOW))?.applied).toBe(false);
  });

  it('a reason that names a stop is kept as one', async () => {
    await seed();
    expect(await replanStoredPlan(store, NOW, STOP)).toMatchObject({ error: 'safety-stop' });
    expect(await phaseOn(addDays(DAY, 30))).toBe('stopped');
  });
});

describe('a new plan', () => {
  const make = (day: string, kept = keptCheckIn(null, NOW), replaces: TrainingPlan | null = null) =>
    generatePlan({
      profile: DEMO_PROFILE,
      goal: demoGoal(NOW),
      weeks: 8,
      startDate: day,
      context: context(day),
      activities: [...demoHistory(), demoActivity()],
      currentVdot: demoCurrentVdot(at(day)),
      kept,
      replaces: async () => replaces,
      deps: { llm: noLlm },
    });

  it('has nothing hard on a held day, no more than the plan it replaces, and stays valid', async () => {
    const before = demoReplanPlan(NOW);
    const kept = await rememberNote(store, FEVER, NOW);
    const { plan, validation, halted } = await make(DAY, kept, before);
    expect(halted).toBeUndefined();
    expect(validation.valid).toBe(true);
    for (const d of daysOf(plan).filter((x) => x.date <= addDays(DAY, 3))) {
      const was = daysOf(before).find((x) => x.date === d.date);
      expect(d.sessions.some(hasHardWork)).toBe(false);
      if (was) expect(metres(d.sessions)).toBeLessThanOrEqual(metres(was.sessions));
    }
    const rest = daysOf(planAsHeld(plan, kept, NOW)).filter((x) => x.date <= addDays(DAY, 1));
    for (const s of rest.flatMap((d) => d.sessions)) expect(s.type).toBe('rest');
  });

  it('is not made while a stop holds, whatever day it is', async () => {
    await rememberNote(store, STOP, NOW);
    const later = addDays(DAY, 20);
    const { plan, halted } = await make(later, await loadKeptCheckIn(store, at(later)));
    expect(halted).toBe(true);
    expect(daysOf(plan).flatMap((d) => d.sessions.map((s) => s.type))).toEqual(
      Array(7).fill('rest'),
    );
    expect(JSON.stringify(plan)).not.toMatch(NAMES);
  });
});

/** #1219: a marathon plan with longer long runs, and an illness that is only told in a note. */
describe('the longer long runs', () => {
  const START = '2026-03-02';
  const runs: PlanHistoryRun[] = Array.from({ length: 42 }, (_, k) => k + 1)
    .filter((k) => k % 7 !== 0 && k % 7 !== 3)
    .map((k) => ({
      date: addDays(START, -k),
      distanceM: (k % 7 === 1 ? 0.3 : 0.175) * 75_000,
      sportType: 'run',
    }));
  const goal = RaceGoal.parse({
    distance: 'marathon',
    name: 'marathon',
    date: addDays(START, 18 * 7 - 1),
    preferences: { runDaysPerWeek: 5, longRunDay: 7, units: 'km', extraLongRuns: true },
  });
  const inputs = danielsPlanInputs({
    profile: AthleteProfile.parse({}),
    runs,
    asOf: addDays(START, -1),
    currentVdot: { vdot: 50, source: 'race' },
  });
  const marathon = buildAthletePlan(inputs, {
    goal,
    startDate: START,
    weeks: 18,
    asOf: START,
    planId: 'p',
  }).result.plan;
  const longer = (plan: TrainingPlan) =>
    plan.weeks
      .filter((w) => isExtraLongRunWeek(plan, w))
      .flatMap((w) => w.days.filter((d) => d.sessions.some((s) => s.type === 'long')))
      .map((d) => d.date ?? d.sessions[0]?.date);

  it.each([
    ['a fever', FEVER, 3],
    ['a head cold', COLD, 0],
  ])(
    '%s takes them out of the saved plan, and none may come for 14 days',
    async (_, note, held) => {
      expect(longer(marathon).length).toBeGreaterThan(0);
      await store.savePlan(marathon);
      const until = addDays(addDays(START, held), EXTRA_LONG_RUN_WAIT_DAYS);
      await rememberNote(store, note, at(START));
      const saved = (await store.loadPlan()) as TrainingPlan;
      expect(longer(saved)).toEqual([]);
      expect(saved.longRunsNotUntil).toBe(until);
      expect(saved.revision).toBe(marathon.revision);
      // For every day: no more than was planned.
      for (const d of daysOf(saved)) {
        const was = daysOf(marathon).find((x) => x.date === d.date)?.sessions ?? [];
        expect(metres(d.sessions)).toBeLessThanOrEqual(metres(was) + 1);
      }
      // Deleting the answer brings nothing back: the plan keeps the day, and not why.
      expect(await deleteCheckIn(store, at(START))).toBe('removed');
      expect(((await store.loadPlan()) as TrainingPlan).longRunsNotUntil).toBe(until);
      expect(await loadLongRunsWait(store, at(START))).toBe(until);
    },
  );

  it('a new plan waits as long when no plan is saved, and longer when the old one is broken', async () => {
    await rememberNote(store, FEVER, at(START));
    const until = addDays(START, 3 + EXTRA_LONG_RUN_WAIT_DAYS);
    expect(await loadLongRunsWait(store, at(addDays(START, 8)))).toBe(until);
    vi.spyOn(process.stderr, 'write').mockImplementation(() => true);
    await writeFile(path.join(dir, 'plan.json'), '{');
    expect(await loadLongRunsWait(store, at(START))).toBe(until);
  });

  it('after a stop they wait 14 days from the clearance, and longer after days without a run', async () => {
    const clearedOn = async (cleared: string) => {
      await store.savePlan(marathon);
      await rememberNote(store, STOP, at(START));
      expect(await confirmCleared(store, at(cleared))).toBe('removed');
      const saved = (await store.loadPlan()) as TrainingPlan;
      expect(longer(saved)).toEqual([]);
      return saved.longRunsNotUntil;
    };
    const next = addDays(START, 1);
    expect(await clearedOn(next)).toBe(addDays(next, EXTRA_LONG_RUN_WAIT_DAYS));
    // Ten days without a run are a break too, and its easy return comes before the 14 days.
    const later = addDays(START, 10);
    const until = await clearedOn(later);
    expect(until && until > addDays(later, EXTRA_LONG_RUN_WAIT_DAYS)).toBe(true);
  });

  it.each([
    ['no plan', null],
    [
      'a plan without the option',
      {
        ...marathon,
        goal: { ...goal, preferences: { ...goal.preferences, extraLongRuns: false } },
      },
    ],
  ] as const)(
    '"I feel fine" and a clearance keep the wait with %s, a deletion does not',
    async (_, plan) => {
      if (plan) await store.savePlan(plan as TrainingPlan);
      const day = addDays(START, 1);
      const until = addDays(day, EXTRA_LONG_RUN_WAIT_DAYS);
      await rememberNote(store, STOP, at(START));
      await confirmCleared(store, at(day));
      expect(await loadLongRunsWait(store, at(addDays(day, 1)))).toBe(until);
      await deleteCheckIn(store, at(day));
      expect(await loadLongRunsWait(store, at(day))).toBeUndefined();

      await rememberNote(store, COLD, at(day));
      await answerCheckIn(store, 'none', at(day));
      expect((await loadKeptCheckIn(store, at(day))).hold).toBeNull();
      expect(await loadLongRunsWait(store, at(day))).toBe(until);
      // A second "I feel fine" later does not move the day.
      await answerCheckIn(store, 'none', at(addDays(day, 1)));
      expect(await loadLongRunsWait(store, at(day))).toBe(until);
    },
  );

  it('an undo brings none back while the answer holds or is just over', async () => {
    const next = { ...marathon, revision: (marathon.revision ?? 1) + 1 };
    await store.savePlanRevision(
      { plan: next, progress: null },
      { plan: marathon, progress: null },
    );
    await rememberNote(store, FEVER, at(START));
    const back = await undoStoredReplan(store, at(addDays(START, 1)));
    expect(back && longer(back.plan)).toEqual([]);
    expect(longer((await store.loadPlan()) as TrainingPlan)).toEqual([]);
  });
});
