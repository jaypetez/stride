/** #1223: today's session has one name before and after the rules when no rule changed it. */
import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import type { TrainingPlan, WorkoutSuggestion } from '@stride/schemas';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { TodayAdaptation, TodayAdaptationInput } from '../src/coach/disruptions';
import { loadPlanToday } from '../src/plan-disruption-view';
import { LocalStore } from '../src/store/index';
import { SHORT_LONG_PLAN } from './run-fixtures';

/** What the rules make of the plan. */
let rules: (plan: TrainingPlan) => TrainingPlan;
vi.mock('../src/coach/disruptions', async (original) => {
  const real = await original<typeof import('../src/coach/disruptions')>();
  const on = (p: TrainingPlan) => p.weeks[0]?.days.find((d) => d.date === FRIDAY)?.sessions ?? null;
  return {
    ...real,
    adaptPlanForToday: (input: TodayAdaptationInput): TodayAdaptation => {
      const plan = rules(input.plan);
      const result = real.adaptPlanForToday(input);
      return { ...result, halted: false, plan, planned: on(input.plan), today: on(plan) };
    },
  };
});

const FRIDAY = '2026-07-03';
const SATURDAY = '2026-07-04';
const SUNDAY = '2026-07-05';

/** `plan` with the seconds of the runs of the first week as `of` gives them. */
const timed = (plan: TrainingPlan, of: (date: string, s: WorkoutSuggestion) => number) => ({
  ...plan,
  weeks: plan.weeks.map((w, i) => ({
    ...w,
    days: w.days.map((d) => ({
      ...d,
      sessions:
        i > 0
          ? d.sessions
          : d.sessions.map((s) =>
              s.targetDurationSec === undefined
                ? s
                : { ...s, targetDurationSec: of(d.date as string, s) },
            ),
    })),
  })),
});

/** The 20-minute long run on Friday; only Saturday's easy run is longer. */
const long = SHORT_LONG_PLAN.weeks[0]?.days.find((d) => d.date === SUNDAY)?.sessions ?? [];
const rest = SHORT_LONG_PLAN.weeks[0]?.days.find((d) => d.date === FRIDAY)?.sessions ?? [];
const PLAN = timed(
  {
    ...SHORT_LONG_PLAN,
    weeks: SHORT_LONG_PLAN.weeks.map((w) => ({
      ...w,
      days: w.days.map((d) => {
        if (d.date === FRIDAY) return { ...d, sessions: long.map((s) => ({ ...s, date: FRIDAY })) };
        if (d.date === SUNDAY) return { ...d, sessions: rest.map((s) => ({ ...s, date: SUNDAY })) };
        return d;
      }),
    })),
  },
  (date, s) => (s.type !== 'easy' ? (s.targetDurationSec ?? 0) : date === SATURDAY ? 2400 : 900),
);

let dir: string;
let store: LocalStore;
beforeEach(async () => {
  dir = await mkdtemp(path.join(os.tmpdir(), 'stride-today-shown-'));
  store = new LocalStore(dir);
  await store.savePlan(PLAN);
});
afterEach(() => rm(dir, { recursive: true, force: true }));

async function names() {
  const v = await loadPlanToday(store, `${FRIDAY}T08:00:00Z`);
  return [v?.planned?.[0]?.title, v?.today?.[0]?.title];
}

it('is named by the plan that is left when only a later run got shorter', async () => {
  rules = (p) => p;
  expect(await names()).toEqual(['Easy run (20 min)', 'Easy run (20 min)']);
  rules = (p) => timed(p, (date, s) => (date === SATURDAY ? 1000 : (s.targetDurationSec ?? 0)));
  expect(await names()).toEqual(['Long run (20 min)', 'Long run (20 min)']);
});

it('keeps both names when a rule did change it', async () => {
  rules = (p) => timed(p, (date, s) => (date === FRIDAY ? 1100 : (s.targetDurationSec ?? 0)));
  const v = await loadPlanToday(store, `${FRIDAY}T08:00:00Z`);
  expect(v?.planned?.[0]?.targetDurationSec).toBe(1200);
  expect(v?.today?.[0]?.targetDurationSec).toBe(1100);
});
