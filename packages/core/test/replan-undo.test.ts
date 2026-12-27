import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import type { PlanProgressAction, TrainingPlan } from '@stride/schemas';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { planSessions } from '../src/coach/matching';
import { DEMO_PROFILE, demoActivity, demoHistory } from '../src/fixtures';
import { markPlanSession, refreshPlanProgress } from '../src/plan-progress-view';
import {
  demoReplanPlan,
  loadLongRunsWait,
  replanStoredPlan,
  undoStoredReplan,
} from '../src/plan-replan-view';
import { LocalStore } from '../src/store/index';

/** #1028: undoing a re-plan keeps what was done and marked since the re-plan. */

const NOW = '2026-07-09T00:00:00Z';
const LATER = '2026-07-15T00:00:00Z';
let dir: string;
let store: LocalStore;
let original: TrainingPlan;

beforeEach(async () => {
  dir = await mkdtemp(path.join(os.tmpdir(), 'stride-undo-'));
  store = new LocalStore(dir);
  original = demoReplanPlan(NOW);
  await store.saveProfile(DEMO_PROFILE);
  await store.savePlan(original);
  await store.saveActivities([...demoHistory(), demoActivity()]);
  await refreshPlanProgress(store, { nowIso: NOW });
  const replanned = await replanStoredPlan(store, NOW);
  if ('error' in replanned) throw new Error(replanned.error);
});

afterEach(() => rm(dir, { recursive: true, force: true }));

const keyOn = (plan: TrainingPlan, date: string) => {
  const key = planSessions(plan).find((s) => s.date === date)?.key;
  if (!key) throw new Error(`no session on ${date}`);
  return key;
};

async function mark(date: string, action: PlanProgressAction) {
  const plan = (await store.loadPlan()) as TrainingPlan;
  expect(await markPlanSession(store, keyOn(plan, date), action, LATER)).toHaveProperty('view');
}

const entryOn = async (date: string) =>
  (await store.loadPlanProgress())?.entries.find((e) => e.date === date);

describe('undoStoredReplan', () => {
  it('keeps sessions marked done or skipped since the re-plan', async () => {
    await mark('2026-07-12', 'skipped');
    await mark('2026-07-14', 'done');
    expect((await undoStoredReplan(store, LATER))?.plan).toEqual(original);

    await refreshPlanProgress(store, { nowIso: LATER });
    expect(await entryOn('2026-07-12')).toMatchObject({ status: 'skipped', source: 'user' });
    expect(await entryOn('2026-07-14')).toMatchObject({ status: 'completed', source: 'user' });
  });

  it('keeps the match of a run that has left the 7-day cache', async () => {
    const plan = (await store.loadPlan()) as TrainingPlan;
    const session = planSessions(plan).find((s) => s.date === '2026-07-10')?.session;
    await store.saveActivities([
      {
        ...demoActivity(),
        id: 'since',
        startDate: '2026-07-10T07:00:00Z',
        startDateLocal: '2026-07-10T07:00:00',
        distance: session?.targetDistanceM ?? 0,
        movingTime: session?.targetDurationSec ?? 0,
      },
    ]);
    await refreshPlanProgress(store, { nowIso: LATER });
    const matched = await entryOn('2026-07-10');
    expect(matched?.activityId).toBe('since');
    const before = (await store.loadPlanProgress())?.entries.filter((e) => e.date < '2026-07-09');

    await store.saveActivities([]); // expired
    await undoStoredReplan(store, LATER);
    await refreshPlanProgress(store, { nowIso: LATER });
    expect(await entryOn('2026-07-10')).toEqual(matched);
    // The history from before the re-plan is kept too.
    const after = (await store.loadPlanProgress())?.entries.filter((e) => e.date < '2026-07-09');
    expect(after).toEqual(before);
    expect(after?.some((e) => e.activityId)).toBe(true);
  });

  it('restores marks the re-plan itself dropped, unless they were changed since', async () => {
    // Undo first, mark future days on the original plan, then re-plan over them.
    await undoStoredReplan(store, LATER);
    await mark('2026-07-12', 'skipped');
    await mark('2026-07-14', 'skipped');
    const again = await replanStoredPlan(store, NOW);
    expect(again).not.toHaveProperty('error');
    expect((await store.loadPlanProgress())?.overrides).toEqual([]);
    await mark('2026-07-14', 'done');

    await undoStoredReplan(store, LATER);
    const overrides = (await store.loadPlanProgress())?.overrides ?? [];
    expect(overrides.map((o) => [o.key.slice(0, 10), o.action])).toEqual([
      ['2026-07-12', 'skipped'],
      ['2026-07-14', 'done'],
    ]);
  });
});

/** #1219: the wait of the plan an undo replaces stays, and the runner's own plan is not touched otherwise. */
describe('undoStoredReplan with longer long runs asked for', () => {
  it('keeps the day until which none may come', async () => {
    const current = (await store.loadPlan()) as TrainingPlan;
    const prev = (await store.loadPrevPlan())?.plan as TrainingPlan;
    const until = '2026-08-20';
    const asks = (p: TrainingPlan): TrainingPlan => ({
      ...p,
      goal: {
        ...p.goal,
        preferences: { ...p.goal.preferences, extraLongRuns: true } as typeof p.goal.preferences,
      },
    });
    const next = { ...asks(current), longRunsNotUntil: until };
    await store.savePlanRevision(
      { plan: next, progress: null },
      { plan: asks(prev), progress: null },
    );
    // A new plan in its place waits as long.
    expect(await loadLongRunsWait(store, LATER)).toBe(until);
    const back = await undoStoredReplan(store, LATER);
    expect(back?.plan.longRunsNotUntil).toBe(until);
    expect(await store.loadPlan()).toEqual(back?.plan);
  });

  it.each([
    ['plan', 'cut off', '{"summary":"sore shin'],
    ['plan', 'not a plan', '{"summary":"sore shin"}'],
    ['plan-progress', 'cut off', '{"entries":"sore shin'],
    ['plan-progress', 'no progress', '{"entries":"sore shin"}'],
  ])(
    'a new plan waits 14 days when the saved %s is %s, and the log quotes nothing',
    async (name, _, raw) => {
      const err = vi.spyOn(process.stderr, 'write').mockImplementation(() => true);
      try {
        await writeFile(path.join(dir, `${name}.json`), raw);
        expect(await loadLongRunsWait(store, LATER)).toBe('2026-07-29');
        const logged = err.mock.calls.map((c) => String(c[0])).join('');
        expect(logged).toContain('The saved plan cannot be read');
        // The new plan can be saved, and its progress starts empty.
        await store.saveNewPlan(original);
        expect(await store.loadPlan()).toEqual(original);
        expect(await store.loadPlanProgress()).toBeNull();
        expect(err.mock.calls.join('')).not.toContain('shin');
      } finally {
        err.mockRestore();
      }
    },
  );
});
