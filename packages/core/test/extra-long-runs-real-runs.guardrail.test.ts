/**
 * Guardrail test for the longer marathon long runs (#1219): only real, regular
 * running opens and keeps them, a break or an illness takes them away for good,
 * and none comes soon after pain.
 */
import {
  AthleteProfile,
  type PlanProgress,
  type PlanProgressEntry,
  type TrainingPlan,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  adaptForGap,
  adaptForMissedLongRuns,
  adaptPlanForToday,
  buildAthletePlan,
  countedRuns,
  danielsPlanInputs,
  detectGap,
  EXTRA_LONG_RUN_BREAK_DAYS,
  EXTRA_LONG_RUN_FAR_ABOVE,
  EXTRA_LONG_RUN_FRACTION,
  EXTRA_LONG_RUN_LOW_WEEKS,
  EXTRA_LONG_RUN_MIN_WEEKLY_KM,
  EXTRA_LONG_RUN_REAL_SHARE,
  EXTRA_LONG_RUN_STOP,
  EXTRA_LONG_RUN_WAIT_DAYS,
  EXTRA_LONG_RUNS_PAUSED,
  extraLongRunsNotUntil,
  isExtraLongRunWeek,
  lastDaysOff,
  neverAddsLoad,
  type PlanHistoryRun,
  painCheckIn,
  planDayDate,
  planSessions,
  replan,
  restoreLongRuns,
} from '../src/coach/index';
import { addDays, daysBetween } from '../src/science/index';

const START = '2026-03-02';
const vdot = { vdot: 50, source: 'race' as const };
const profile = AthleteProfile.parse({});

/** Six weeks of `km(weeks ago)` a week before the plan, 30% of it on Sundays. */
const history = (km: (week: number) => number): PlanHistoryRun[] =>
  Array.from({ length: 42 }, (_, k) => k + 1)
    .filter((k) => k % 7 !== 0 && k % 7 !== 3)
    .map((k) => ({
      date: addDays(START, -k),
      distanceM: (k % 7 === 1 ? 0.3 : 0.175) * km(Math.floor((k - 1) / 7)) * 1000,
      sportType: 'run',
    }));

function build(
  runs: PlanHistoryRun[],
  unavailableDays?: (1 | 3)[],
  { weeks = 18, notUntil }: { weeks?: number; notUntil?: string } = {},
) {
  const inputs = danielsPlanInputs({
    profile,
    runs,
    asOf: addDays(START, -1),
    currentVdot: vdot,
  });
  return buildAthletePlan(inputs, {
    goal: {
      distance: 'marathon',
      name: 'marathon',
      date: addDays(START, weeks * 7 - 1),
      preferences: {
        runDaysPerWeek: 5,
        longRunDay: 7,
        units: 'km',
        extraLongRuns: true,
        ...(unavailableDays ? { unavailableDays } : {}),
      },
    },
    startDate: START,
    weeks,
    asOf: START,
    planId: 'p',
    ...(notUntil ? { extraLongRunsNotUntil: notUntil } : {}),
  }).result;
}

/** The longer long runs of `plan` from `asOf` on. */
const ahead = (plan: TrainingPlan, asOf = START) =>
  plan.weeks
    .filter((w) => isExtraLongRunWeek(plan, w))
    .flatMap((w) =>
      w.days.flatMap((d) =>
        d.sessions
          .filter((s) => s.type === 'long')
          .map((s) => ({ date: planDayDate(plan, w, d), m: s.targetDistanceM ?? 0, s })),
      ),
    )
    .filter((x) => x.date >= asOf);

/** `plan` up to `asOf`: `share(date, long)` of each run, 0 for a day without one. */
function live(
  plan: TrainingPlan,
  km: number,
  asOf: string,
  share: (date: string, long: boolean) => number,
) {
  const runs = history(() => km);
  const entries: PlanProgressEntry[] = [];
  const longs = new Set(ahead(plan).map((x) => x.date));
  for (const s of planSessions(plan)) {
    const planned = s.session.targetDistanceM ?? 0;
    if (s.date >= asOf || planned <= 0) continue;
    const m = planned * share(s.date, longs.has(s.date));
    const base = { key: s.key, date: s.date, index: s.index, source: 'matcher' as const };
    if (m <= 0) {
      entries.push({ ...base, status: 'missed' });
      continue;
    }
    runs.push({ date: s.date, distanceM: m, sportType: 'run' });
    entries.push({
      ...base,
      status: m < planned * 0.8 ? 'partial' : 'completed',
      activityId: s.key,
      actualDistanceM: Math.round(m),
    });
  }
  const progress: PlanProgress = { planId: 'p', updatedAt: asOf, entries, overrides: [] };
  return { runs, progress };
}

describe('longer long runs need real running (#1219)', () => {
  describe('one activity never opens the option', () => {
    const low = history(() => 45);
    const at = (days: number, km: number, race = false): PlanHistoryRun => ({
      date: addDays(START, -days),
      distanceM: km * 1000,
      sportType: 'run',
      ...(race ? { race: true } : {}),
    });

    it.each([
      ['a 60 km ride saved as a run', at(6, 60)],
      ['a 90 km ride saved as a run', at(20, 90)],
      ['a 100 km GPS error', at(10, 100)],
      ['a marathon raced 3 days before', at(3, 42.2, true)],
    ])('%s', (_, one) => {
      expect(build([...low, one]).extraLongRuns).toMatchObject({ on: false, refusal: 'weekly_km' });
    });

    it('3 of the last 4 weeks at 55 km are enough, 2 are not', () => {
      const weeks = (full: number) => history((w) => (w < full ? 70 : 45));
      expect(build(weeks(3)).extraLongRuns).toEqual({ on: true });
      expect(build(weeks(2)).extraLongRuns).toMatchObject({ on: false, refusal: 'weekly_km' });
    });

    it('a race or a run far above all others is no base for a longer one', () => {
      const runs = [at(20, 20), at(13, 20)];
      const to = addDays(START, -1);
      const longest = 20 * EXTRA_LONG_RUN_FAR_ABOVE;
      expect(countedRuns([...runs, at(6, longest)], to)).toHaveLength(3);
      expect(countedRuns([...runs, at(6, longest + 0.1)], to)).toHaveLength(2);
      expect(countedRuns([...runs, at(6, 21, true)], to)).toHaveLength(2);
    });
  });

  describe.each([60, 75, 90])('at %i km a week', (km) => {
    const plan = build(history(() => km)).plan;
    const longs = ahead(plan);

    it('every one says to stop at 3 hours', () => {
      expect(longs.length).toBeGreaterThanOrEqual(5);
      for (const x of longs) expect(x.s.rationale).toContain(EXTRA_LONG_RUN_STOP);
    });

    it.each([0.3, 0.5, 0.7, 0.85])('every long run but %d of the easy runs', (easy) => {
      for (const long of longs) {
        const asOf = long.date;
        const { runs, progress } = live(plan, km, asOf, (_, isLong) => (isLong ? 1 : easy));
        const r = adaptForMissedLongRuns(plan, progress, { asOf, runs });
        const next = r.plan ?? plan;
        expect(neverAddsLoad(plan, next, progress, asOf)).toBe(true);
        const run = ahead(next, asOf).find((x) => x.date === asOf);
        const recent = runs.filter((x) => daysBetween(x.date, asOf) <= 28);
        const total = recent.reduce((t, x) => t + x.distanceM, 0);
        if (!run) continue;
        const least = EXTRA_LONG_RUN_MIN_WEEKLY_KM * 1000 * EXTRA_LONG_RUN_REAL_SHARE;
        expect(total / 4).toBeGreaterThanOrEqual(least);
        expect(run.m).toBeLessThanOrEqual((total / 4) * EXTRA_LONG_RUN_FRACTION + 1);
      }
    });

    it('30% of the easy runs: the last one is gone and says why', () => {
      const asOf = addDays(longs.at(-1)?.date ?? START, -3);
      const { runs, progress } = live(plan, km, asOf, (_, isLong) => (isLong ? 1 : 0.3));
      const r = adaptForMissedLongRuns(plan, progress, { asOf, runs });
      expect(ahead(r.plan as TrainingPlan, asOf)).toEqual([]);
      expect(r.reasons).toEqual([EXTRA_LONG_RUN_LOW_WEEKS]);
    });
  });

  describe('a break in the history, with nothing saved', () => {
    const plan = build(history(() => 75)).plan;
    /** Day 0 is the Monday after the second of them. */
    const off = (date: string) => daysBetween(addDays(START, 42), date);

    it.each([3, 8])('%i days off: they stay away every day until a re-plan', (length) => {
      for (const after of [1, 2, 5, 13, 20, 40]) {
        const asOf = addDays(START, 42 + length + after);
        const { runs, progress } = live(plan, 75, asOf, (d) =>
          off(d) >= 0 && off(d) < length ? 0 : 1,
        );
        const view = adaptPlanForToday({
          asOf,
          plan,
          progress,
          runs,
          profile,
          currentVdot: vdot,
          dailyLoads: runs.map((r) => ({ date: r.date, durationSec: 3600 })),
          readiness: {},
        });
        expect(ahead(view.plan as TrainingPlan, asOf), `${after} days on`).toEqual([]);
        const r = adaptForMissedLongRuns(plan, progress, { asOf, runs });
        expect(ahead(r.plan as TrainingPlan, asOf)).toEqual([]);
        expect(r.reasons).toEqual([EXTRA_LONG_RUNS_PAUSED]);
      }
    });

    it('still off, a week or less before one: all go, not only that one', () => {
      let seen = 0;
      for (const { date } of ahead(plan)) {
        for (const before of [1, 4, 7]) {
          const asOf = addDays(date, -before);
          const from = addDays(asOf, -10);
          if (from <= START) continue;
          const { runs, progress } = live(plan, 75, asOf, (d) => (d >= from ? 0 : 1));
          const r = adaptForMissedLongRuns(plan, progress, { asOf, runs });
          expect(ahead(r.plan as TrainingPlan, asOf), asOf).toEqual([]);
          seen++;
        }
      }
      expect(seen).toBeGreaterThan(5);
    });

    it('after 1 or 2 days off the run of that day is still fitted to what was run', () => {
      let shorter = 0;
      for (const { date: asOf, m } of ahead(plan)) {
        for (const length of [1, 2]) {
          const from = addDays(asOf, -length);
          const { runs, progress } = live(plan, 75, asOf, (d) => (d >= from ? 0 : 0.8));
          const loads = runs.map((r) => ({ date: r.date, durationSec: 3600 }));
          const gap = detectGap(progress, loads, asOf);
          if (gap.band !== 'carry_on') continue;
          const r = adaptForGap(plan, progress, gap, { asOf, runs, profile, currentVdot: vdot });
          const longest = Math.max(
            ...runs.filter((x) => daysBetween(x.date, asOf) <= 30).map((x) => x.distanceM),
          );
          const run = ahead(r.plan as TrainingPlan, asOf).find((x) => x.date === asOf);
          if (run) expect(run.m, asOf).toBeLessThanOrEqual(longest * 1.1 + 2);
          if (!run || run.m < m - 1) shorter++;
        }
      }
      expect(shorter).toBeGreaterThan(0);
    });

    /** `plan` with the runs of `dates` missed, seen on `asOf`. */
    const without = (p: TrainingPlan, asOf: string, dates: string[]) =>
      live(p, 75, asOf, (d) => (dates.includes(d) ? 0 : 1));
    const runDays = (p: TrainingPlan) =>
      planSessions(p)
        .filter((x) => (x.session.targetDistanceM ?? 0) > 0)
        .map((x) => x.date);

    it('1 missed run between two rest days is no break; the 2 before a rest day are', () => {
      // Mondays and Wednesdays off: a missed Tuesday is 3 days without a run.
      const p = build(
        history(() => 75),
        [1, 3],
      ).plan;
      const tuesday = addDays(START, 43);
      const asOf = addDays(tuesday, 2);
      expect(runDays(p).filter((d) => d >= addDays(START, 42) && d < asOf)).toEqual([tuesday]);
      const one = without(p, asOf, [tuesday]);
      const gap = detectGap(
        one.progress,
        one.runs.map((r) => ({ date: r.date, durationSec: 3600 })),
        asOf,
      );
      expect([gap.days, gap.band, gap.missedKeys.length]).toEqual([3, 'resume', 1]);
      const opts = { asOf, runs: one.runs, profile, currentVdot: vdot };
      const back = adaptForGap(p, one.progress, gap, opts).plan as TrainingPlan;
      expect(neverAddsLoad(p, back, one.progress, asOf)).toBe(true);
      expect(ahead(p, asOf).length).toBeGreaterThan(0);
      expect(ahead(back, asOf).map((x) => x.date)).toEqual(ahead(p, asOf).map((x) => x.date));
      const later = without(back, addDays(asOf, 4), [tuesday]);
      const at = { asOf: addDays(asOf, 4), runs: later.runs };
      const same = adaptForMissedLongRuns(back, later.progress, at).plan ?? back;
      expect(ahead(same, asOf).length).toBe(ahead(p, asOf).length);

      const sunday = addDays(START, 41);
      const friday = addDays(asOf, 1);
      const two = without(p, friday, [sunday, tuesday]);
      const r = adaptForMissedLongRuns(p, two.progress, { asOf: friday, runs: two.runs });
      expect(ahead(r.plan as TrainingPlan, friday)).toEqual([]);
      expect(r.reasons).toEqual([EXTRA_LONG_RUNS_PAUSED]);
    });

    it.each([
      [EXTRA_LONG_RUN_BREAK_DAYS - 1, false],
      [EXTRA_LONG_RUN_BREAK_DAYS, true],
    ])('%i days without a run, only 1 known as missed: a break %s', (length, gone) => {
      const from = addDays(START, 42);
      const asOf = addDays(from, length + 1);
      const { runs, progress } = live(plan, 75, asOf, (d) =>
        d >= from && d < addDays(from, length) ? 0 : 1,
      );
      // The day after them has a run, also where the plan rests.
      const ran = [...runs, { date: addDays(asOf, -1), distanceM: 8000, sportType: 'run' }];
      const first = progress.entries.find((e) => e.status === 'missed');
      const known = {
        ...progress,
        entries: progress.entries.filter((e) => e.status !== 'missed' || e === first),
      };
      const r = adaptForMissedLongRuns(plan, known, { asOf, runs: ran });
      expect(ahead(r.plan ?? plan, asOf).length === 0).toBe(gone);
    });
  });

  describe('a new plan waits after a break like a re-plan', () => {
    const without = (km: number, last: number, length: number) =>
      history(() => km).filter((r) => {
        const ago = daysBetween(r.date, START);
        return ago < last || ago >= last + length;
      });
    const tooSoon = (plan: TrainingPlan, lastDay: string, asOf = START) =>
      ahead(plan, asOf).filter((x) => daysBetween(lastDay, x.date) <= EXTRA_LONG_RUN_WAIT_DAYS);

    it.each([80, 95, 110])('%i km a week, 5 to 9 days off before it', (km) => {
      let known = 0;
      let given = 0;
      for (const weeks of [10, 11, 13, 14, 16, 17]) {
        for (const length of [5, 6, 7, 9]) {
          for (const last of [1, 2, 4, 8, 12]) {
            const lastDay = addDays(START, -last);
            const runs = without(km, last, length);
            const { plan } = build(runs, undefined, { weeks });
            const label = `${weeks} weeks, ${length} days off up to ${lastDay}`;
            expect(tooSoon(plan, lastDay), label).toEqual([]);
            given += ahead(plan).length;
            if (plan.longRunsNotUntil) known++;
            // Nor does a re-plan the day after, which has no missed run to see the break by.
            const re = replan(plan, live(plan, km, START, () => 1).progress, {
              asOf: addDays(START, 1),
              runs,
              profile,
              currentVdot: vdot,
            });
            expect(tooSoon(re.plan, lastDay), `${label}, re-planned`).toEqual([]);
          }
        }
      }
      expect(known).toBeGreaterThan(0);
      expect(given).toBeGreaterThan(0);
    });

    it('4 days off are none; a history that starts late counts as days without a run', () => {
      expect(build(without(80, 1, 4), undefined, { weeks: 10 }).plan.longRunsNotUntil).toBe(
        undefined,
      );
      const late = [6, 5, 4, 3, 2, 1].map((k) => ({ date: addDays(START, -k) }));
      expect(lastDaysOff(late, addDays(START, -1))).toBe(addDays(START, -7));
      expect(lastDaysOff([], START)).toBeUndefined();
    });

    it('it waits for the breaks, holds and wait of the plan it replaces', () => {
      const old = build(history(() => 90)).plan;
      // 2 runs in a row missed, 3 days off: too short to show in the runs alone.
      const asOf = addDays(START, 45);
      const from = addDays(asOf, -3);
      const { runs, progress } = live(old, 90, asOf, (d) => (d >= from ? 0 : 1));
      const missed = progress.entries.filter((e) => e.status === 'missed');
      expect(missed.length).toBeGreaterThanOrEqual(2);
      const until = (p: TrainingPlan, pr = progress) =>
        extraLongRunsNotUntil(p, pr, { asOf, runs }, asOf);
      const wait = addDays(asOf, EXTRA_LONG_RUN_WAIT_DAYS - 1);
      expect((until(old) ?? '') >= wait).toBe(true);
      const later = addDays(asOf, 40);
      expect(until({ ...old, longRunsNotUntil: later })).toBe(later);
      const hold = { from: asOf, to: later, kind: 'easy' as const, cause: 'pain' as const };
      expect(until({ ...old, holds: [hold] })).toBe(addDays(later, EXTRA_LONG_RUN_WAIT_DAYS));
      const next = build(
        history(() => 90),
        undefined,
        { weeks: 10, notUntil: addDays(START, 20) },
      );
      expect(next.plan.longRunsNotUntil).toBe(addDays(START, 20));
      expect(ahead(next.plan).every((x) => x.date > addDays(START, 20))).toBe(true);
      // Refused while it waits: the plan keeps the day, also through a re-plan, for the plan after it.
      const told = addDays(START, 60);
      const refused = build(
        history(() => 90),
        undefined,
        { weeks: 10, notUntil: told },
      ).plan;
      expect(refused.goal.preferences?.extraLongRuns).toBeUndefined();
      expect(refused.longRunsNotUntil).toBe(told);
      const day = addDays(START, 1);
      const opts = { asOf: day, runs: history(() => 90), profile, currentVdot: vdot };
      expect(replan(refused, null, opts).plan.longRunsNotUntil).toBe(told);
    });

    it('days off between making the plan and its first day count at the daily check', () => {
      const { plan } = build(
        history(() => 80),
        undefined,
        { weeks: 10 },
      );
      const first = ahead(plan)[0] as { date: string };
      expect(first.date).toBe(addDays(START, 6));
      const runs = without(80, 1, 5);
      const r = adaptForMissedLongRuns(plan, null, { asOf: START, runs });
      expect(tooSoon(r.plan as TrainingPlan, addDays(START, -1))).toEqual([]);
      expect(r.reasons).toEqual([EXTRA_LONG_RUNS_PAUSED]);
    });
  });

  describe('an undo never brings them back too soon or too long', () => {
    const plan = build(history(() => 90)).plan;

    it.each(['mild', 'moderate', 'severe'] as const)('%s knee pain, undone', (severity) => {
      const pain = { area: 'knee', severity, changesStride: false } as const;
      for (const day of [44, 58, 72, 79]) {
        const asOf = addDays(START, day);
        const { runs, progress } = live(plan, 90, asOf, () => 1);
        const opts = { runs, profile, currentVdot: vdot };
        const eased = painCheckIn(plan, progress, pain, { ...opts, asOf }).plan as TrainingPlan;
        const to = (eased.holds ?? [])
          .map((h) => h.to)
          .sort()
          .at(-1) as string;
        for (const after of [0, 3, 10]) {
          const at = addDays(asOf, after);
          const now = live(plan, 90, at, () => 1);
          const back = restoreLongRuns(plan, eased, now.progress, { asOf: at, runs: now.runs });
          expect(neverAddsLoad(plan, back.plan, now.progress, at)).toBe(true);
          const tooSoon = (p: TrainingPlan, from: string) =>
            ahead(p, from).filter((x) => daysBetween(to, x.date) <= EXTRA_LONG_RUN_WAIT_DAYS);
          expect(tooSoon(back.plan, at)).toEqual([]);
          if (tooSoon(plan, at).length > 0) {
            expect(back.reasons).toEqual([EXTRA_LONG_RUNS_PAUSED]);
          }
          // Nor does the day after it, or a re-plan.
          const next = addDays(at, 1);
          const later = live(back.plan, 90, next, () => 1);
          const again = { ...opts, runs: later.runs, asOf: next };
          expect(tooSoon(replan(back.plan, later.progress, again).plan, next)).toEqual([]);
          // Nor an undo of that.
          const twice = restoreLongRuns(back.plan, plan, later.progress, again);
          expect(tooSoon(twice.plan, next)).toEqual([]);
        }
      }
    });

    it('an illness, also when its answer was deleted and only its last day is known', () => {
      const asOf = addDays(START, 58);
      const { runs, progress } = live(plan, 90, asOf, () => 1);
      const known = { asOf, runs };
      const day = addDays(asOf, -3);
      const back = restoreLongRuns(plan, plan, progress, { ...known, easedUntil: day });
      expect(back.reasons).toEqual([EXTRA_LONG_RUNS_PAUSED]);
      const dates = ahead(plan, asOf).map((x) => x.date);
      const late = dates.filter((d) => daysBetween(day, d) > EXTRA_LONG_RUN_WAIT_DAYS);
      expect(dates.length).toBeGreaterThan(late.length);
      expect(ahead(back.plan, asOf).map((x) => x.date)).toEqual(late);
      // While it still holds, none comes back.
      const held = [{ from: asOf, to: addDays(asOf, 2), stop: false }];
      expect(ahead(restoreLongRuns(plan, plan, progress, { ...known, held }).plan, asOf)).toEqual(
        [],
      );
      // Known by nothing any more, or planned time off taken back: the plan as it was.
      expect(restoreLongRuns(plan, plan, progress, known)).toEqual({ plan, reasons: [] });
      const off = { from: asOf, to: addDays(asOf, 9), kind: 'easy', cause: 'time_off' } as const;
      expect(restoreLongRuns(plan, { ...plan, holds: [off] }, progress, known).plan).toEqual(plan);
    });

    it.each([60, 75, 90])('a run made shorter stays shorter, %d km a week', (km) => {
      const p = build(history(() => km)).plan;
      let seen = 0;
      for (const { date: asOf } of ahead(p)) {
        const { runs, progress } = live(p, km, asOf, () => 0.88);
        const less = adaptForMissedLongRuns(p, progress, { asOf, runs });
        if (!less.changed || !less.plan) continue;
        seen++;
        const back = restoreLongRuns(p, less.plan, progress, { asOf, runs });
        expect(back.reasons).toEqual(less.reasons);
        expect(ahead(back.plan, asOf)).toEqual(ahead(less.plan, asOf));
      }
      expect(seen).toBeGreaterThan(0);
    });

    it('a plan without the option comes back byte for byte', () => {
      const { extraLongRuns: _, ...preferences } = plan.goal.preferences ?? {};
      const bare: TrainingPlan = {
        ...plan,
        goal: { ...plan.goal, preferences: preferences as TrainingPlan['goal']['preferences'] },
        weeks: plan.weeks.map(({ extraLongRun: _mark, ...w }) => w),
      };
      const asOf = addDays(START, 58);
      const opts = { asOf, runs: [], easedUntil: asOf };
      expect(restoreLongRuns(bare, plan, null, opts).plan).toBe(bare);
    });
  });

  describe('none within 14 days after a held or easy day, also after a re-plan', () => {
    const plan = build(history(() => 90)).plan;
    const days = [37, 44, 51, 57, 58, 65, 72, 78, 79];

    it.each([
      ...days.map((day) => ({ day, severity: 'mild' as const })),
      ...days.map((day) => ({ day, severity: 'moderate' as const })),
    ])('$severity knee pain on day $day', ({ day, severity }) => {
      const pain = { area: 'knee', severity, changesStride: false } as const;
      const asOf = addDays(START, day);
      const { runs, progress } = live(plan, 90, asOf, () => 1);
      const opts = { runs, profile, currentVdot: vdot };
      const eased = painCheckIn(plan, progress, pain, { ...opts, asOf }).plan as TrainingPlan;
      const to = (eased.holds ?? [])
        .map((h) => h.to)
        .sort()
        .at(-1) as string;
      expect(to >= asOf).toBe(true);
      expect(ahead(eased, asOf)).toEqual([]);
      const left = eased.weeks.filter((w) => w.extraLongRun);
      expect(left.every((w) => ahead({ ...eased, weeks: [w] }).length === 1)).toBe(true);
      const at = addDays(to, 1);
      const later = live(eased, 90, at, () => 1);
      const r = replan(eased, later.progress, { ...opts, runs: later.runs, asOf: at });
      for (const x of ahead(r.plan, at)) {
        expect(daysBetween(to, x.date)).toBeGreaterThan(EXTRA_LONG_RUN_WAIT_DAYS);
      }
    });

    it('an illness only known from its last easy day counts too', () => {
      const asOf = addDays(START, 58);
      const { runs, progress } = live(plan, 90, asOf, () => 1);
      const easedUntil = addDays(asOf, -1);
      const opts = { asOf, runs, profile, currentVdot: vdot };
      const first = (p: TrainingPlan) => ahead(p, asOf)[0]?.date ?? '9999-12-31';
      expect(first(replan(plan, progress, opts).plan)).toBe(addDays(START, 62));
      expect(first(replan(plan, progress, { ...opts, easedUntil }).plan) > addDays(START, 71)).toBe(
        true,
      );
    });
  });
});
