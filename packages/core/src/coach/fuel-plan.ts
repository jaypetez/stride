/** What fuelling reads from a saved plan (Android revamp, lane `fuel`). Nothing here changes the plan. */
import type { TrainingPlan, WorkoutType } from '@stride/schemas';
import { toDateKey } from '../science/dates';
import { type FuelRun, GUT_MIN_RUN_MIN } from '../science/fuelling';
import { planDayDate } from './replan';

const NOT_PRACTICE: ReadonlySet<WorkoutType> = new Set(['rest', 'cross_training', 'race']);

/**
 * The plan's runs from `asOf` on that are long enough for fuel practice, oldest
 * first. `key` is the plan-progress key, `<date>.<index within the day>`.
 */
export function planFuelRuns(plan: TrainingPlan, asOf: string): FuelRun[] {
  const today = toDateKey(asOf);
  return plan.weeks
    .flatMap((w) =>
      w.days.flatMap((d) => {
        const date = planDayDate(plan, w, d);
        return d.sessions.map((s, i) => ({
          key: `${date}.${i}`,
          date,
          durationMin: (s.targetDurationSec ?? 0) / 60,
          type: s.type,
        }));
      }),
    )
    .filter((r) => r.date >= today && r.durationMin >= GUT_MIN_RUN_MIN && !NOT_PRACTICE.has(r.type))
    .map(({ key, date, durationMin }) => ({ key, date, durationMin }))
    .sort((a, b) => (a.date < b.date ? -1 : a.date > b.date ? 1 : 0));
}

/** How long the goal race should take, minutes: the goal time, else the plan's race session; undefined without either. */
export function planRaceMinutes(plan: TrainingPlan): number | undefined {
  if (plan.goal.goalTimeSec !== undefined) return plan.goal.goalTimeSec / 60;
  const race = plan.weeks
    .flatMap((w) => w.days)
    .flatMap((d) => d.sessions)
    .filter((s) => s.type === 'race')
    .at(-1);
  return race?.targetDurationSec === undefined ? undefined : race.targetDurationSec / 60;
}
