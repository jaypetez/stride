/**
 * Guardrail test for the longer marathon long runs (#1219) in a plan under way
 * (AGENTS.md rule 2): a break, an illness, pain and missed long runs take them
 * away; a re-plan gives them back only within +10% of what was really run.
 */
import {
  AthleteProfile,
  type PlanDay,
  type PlanProgress,
  type PlanProgressEntry,
  type PlanWeek,
  type TrainingPlan,
  type WorkoutSuggestion,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  adaptForGap,
  adaptForIllness,
  adaptForInjury,
  adaptForMissedLongRuns,
  buildAthletePlan,
  CAP_RULES,
  CAP_TOLERANCE_M,
  danielsPlanInputs,
  EXTRA_LONG_RUN_APART_DAYS,
  EXTRA_LONG_RUN_FRACTION,
  EXTRA_LONG_RUN_MAX_SEC,
  EXTRA_LONG_RUN_MIN_DAYS_OUT,
  EXTRA_LONG_RUN_MIN_M,
  EXTRA_LONG_RUN_NEAR_RACE,
  EXTRA_LONG_RUN_NEXT_WEEK_FRACTION,
  EXTRA_LONG_RUN_NEXT_WEEK_TOLERANCE,
  EXTRA_LONG_RUNS_PAUSED,
  editPlan,
  extraLongRunsReplaced,
  gapBand,
  isExtraLongRunDay,
  isExtraLongRunWeek,
  longRunLimits,
  neverAddsLoad,
  type PlanHistoryRun,
  painCheckIn,
  planDayDate,
  planSessions,
  recoveryWeekMaxM,
  recoveryWeekOver,
  replan,
  restoreLongRuns,
  singleRunLimitM,
  validateDanielsCaps,
} from '../src/coach/index';
import { addDays, daysBetween, isoWeekday } from '../src/science/index';

const START = '2026-03-02';
const WEEKS = 18;
const vdot = { vdot: 50, source: 'race' as const };
const profile = AthleteProfile.parse({});

/** Six weeks of 75 km before the plan, a third of it on Sundays. */
const before: PlanHistoryRun[] = Array.from({ length: 42 }, (_, k) => k + 1)
  .filter((k) => k % 7 !== 0 && k % 7 !== 3)
  .map((k) => ({
    date: addDays(START, -k),
    distanceM: (k % 7 === 1 ? 0.3 : 0.175) * 75_000,
    sportType: 'run',
  }));

function build(on: boolean, start = START, longRunDay = 7): TrainingPlan {
  const shift = daysBetween(START, start);
  const inputs = danielsPlanInputs({
    profile,
    runs: before.map((r) => ({ ...r, date: addDays(r.date, shift) })),
    asOf: addDays(start, -1),
    currentVdot: vdot,
  });
  return buildAthletePlan(inputs, {
    goal: {
      distance: 'marathon',
      name: 'marathon',
      date: addDays(start, WEEKS * 7 - 1),
      preferences: {
        runDaysPerWeek: 5,
        longRunDay,
        units: 'km',
        ...(on ? { extraLongRuns: true } : {}),
      },
    },
    startDate: start,
    weeks: WEEKS,
    asOf: start,
    planId: 'p',
  }).result.plan;
}
const PLAN = build(true);

type Past = 'done' | 'sundays-missed' | 'partial';

/** `plan` run up to `asOf` as `past` says. */
function live(plan: TrainingPlan, asOf: string, past: Past) {
  const runs = [...before];
  const entries: PlanProgressEntry[] = [];
  for (const s of planSessions(plan)) {
    const planned = s.session.targetDistanceM ?? 0;
    if (s.date >= asOf || planned <= 0) continue;
    const f = past === 'partial' ? 0.7 : past === 'done' || isoWeekday(s.date) !== 7 ? 1 : 0;
    const base = { key: s.key, date: s.date, index: s.index, source: 'matcher' as const };
    if (f === 0) {
      entries.push({ ...base, status: 'missed' });
      continue;
    }
    runs.push({ date: s.date, distanceM: planned * f, sportType: 'run' });
    entries.push({
      ...base,
      status: f < 0.8 ? 'partial' : 'completed',
      activityId: s.key,
      actualDistanceM: Math.round(planned * f),
    });
  }
  const progress: PlanProgress = { planId: 'p', updatedAt: asOf, entries, overrides: [] };
  return { runs, progress };
}

/** The longer long runs of `plan` from `asOf` on. */
const ahead = (plan: TrainingPlan, asOf: string) =>
  plan.weeks
    .filter((w) => isExtraLongRunWeek(plan, w))
    .flatMap((w) =>
      w.days.flatMap((d) =>
        d.sessions
          .filter((s) => s.type === 'long')
          .map((s) => ({
            date: planDayDate(plan, w, d),
            m: s.targetDistanceM ?? 0,
            sec: s.targetDurationSec ?? 0,
            weekM: w.days.reduce(
              (t, x) => t + x.sessions.reduce((a, y) => a + (y.targetDistanceM ?? 0), 0),
              0,
            ),
          })),
      ),
    )
    .filter((r) => r.date >= asOf);

const weekM = (w: PlanWeek) =>
  w.days.reduce((t, d) => t + d.sessions.reduce((a, s) => a + (s.targetDistanceM ?? 0), 0), 0);

/**
 * Every week after a longer long run is an easier one, or a taper week. With `asOf`, only the
 * weeks not over yet: a race on another weekday draws the past weeks from another day, so runs
 * already done end up in a neighbouring week.
 */
function expectEasierWeeks(plan: TrainingPlan, asOf?: string): void {
  const slack = EXTRA_LONG_RUN_NEXT_WEEK_TOLERANCE / EXTRA_LONG_RUN_NEXT_WEEK_FRACTION;
  plan.weeks.forEach((w, i) => {
    const next = plan.weeks[i + 1];
    const maxM = recoveryWeekMaxM(plan, w);
    if (!next || maxM === undefined || next.phase === 'taper') return;
    if (asOf && planDayDate(plan, next, next.days[next.days.length - 1] as PlanDay) < asOf) return;
    expect(weekM(next), `week ${next.weekNumber}`).toBeLessThanOrEqual(maxM * (1 + slack));
  });
}

const days = [16, 30, 44, 52, 58, 63, 72, 84, 98];

describe('longer long runs in a plan under way (#1219)', () => {
  it('has three of them when it starts', () => {
    expect(ahead(PLAN, START).filter((r) => r.m >= EXTRA_LONG_RUN_MIN_M)).toHaveLength(3);
  });

  const cases = days.flatMap((day) =>
    (['done', 'sundays-missed', 'partial'] as const).map((past) => ({ day, past })),
  );
  it.each(cases)('re-plan on day $day, $past: only within +10% of real running', (c) => {
    const asOf = addDays(START, c.day);
    const { runs, progress } = live(PLAN, asOf, c.past);
    const r = replan(PLAN, progress, { asOf, profile, runs, currentVdot: vdot });
    expect(r.validation.valid).toBe(true);
    const all = [
      ...runs.map((x) => ({ date: x.date, m: x.distanceM })),
      ...planSessions(r.plan)
        .filter((s) => s.date >= asOf)
        .map((s) => ({ date: s.date, m: s.session.targetDistanceM ?? 0 })),
    ];
    for (const run of ahead(r.plan, asOf)) {
      const last = all.filter((x) => x.date < run.date && daysBetween(x.date, run.date) <= 30);
      expect(run.m).toBeLessThanOrEqual(singleRunLimitM(Math.max(...last.map((x) => x.m))) + 1);
      expect(run.m).toBeLessThanOrEqual(run.weekM * EXTRA_LONG_RUN_FRACTION + 1);
      expect(run.sec).toBeLessThanOrEqual(EXTRA_LONG_RUN_MAX_SEC);
    }
    expectEasierWeeks(r.plan);
    if (r.extraLongRuns?.on === false) expect(ahead(r.plan, asOf)).toEqual([]);
    // The wish stays, so a later re-plan can give the runs back.
    expect(r.plan.goal.preferences?.extraLongRuns).toBe(true);
  });

  describe.each(days)('on day %i', (day) => {
    const asOf = addDays(START, day);
    const { runs, progress } = live(PLAN, asOf, 'done');
    const opts = { asOf, runs };

    it('a break, an illness, an injury and pain take them away, and add nothing', () => {
      const gap = {
        days: 4,
        band: gapBand(4),
        firstDay: addDays(asOf, -4),
        lastDay: addDays(asOf, -1),
        ongoing: false,
        missedKeys: ['one', 'two'],
      };
      const pain = { area: 'knee', severity: 'moderate', changesStride: false } as const;
      const after = [
        adaptForGap(PLAN, progress, gap, { ...opts, profile, currentVdot: vdot }).plan,
        adaptForIllness(PLAN, progress, { ...opts, note: 'fever' }).plan,
        painCheckIn(PLAN, progress, pain, { ...opts, profile }).plan,
      ];
      for (const plan of after) {
        expect(ahead(plan as TrainingPlan, asOf)).toEqual([]);
        expect(neverAddsLoad(PLAN, plan as TrainingPlan, progress, asOf)).toBe(true);
      }
      const injury = adaptForInjury(PLAN, progress, { ...opts, note: 'pulled my calf' });
      if (injury.changed) expect(ahead(injury.plan as TrainingPlan, asOf)).toEqual([]);
    });

    it.each([
      { gap: { days: 8, vdotFactor: 0.99 } },
      { held: [{ from: asOf, to: addDays(asOf, 3), stop: false }] },
      { held: [{ from: asOf, to: addDays(asOf, 3), stop: true }] },
    ])('a re-plan on the return has none: %o', (more) => {
      const r = replan(PLAN, progress, { ...opts, profile, currentVdot: vdot, ...more });
      expect(ahead(r.plan, asOf)).toEqual([]);
    });
  });

  it('missed long runs take them away without a break; all done changes nothing', () => {
    const asOf = addDays(START, 58);
    const done = live(PLAN, asOf, 'done');
    const kept = adaptForMissedLongRuns(PLAN, done.progress, { asOf, runs: done.runs });
    expect(kept.changed).toBe(false);
    expect(kept.plan).toBe(PLAN);
    const missed = live(PLAN, asOf, 'sundays-missed');
    const r = adaptForMissedLongRuns(PLAN, missed.progress, { asOf, runs: missed.runs });
    expect(r.validation?.valid).toBe(true);
    expect(ahead(r.plan as TrainingPlan, asOf)).toEqual([]);
    expect(neverAddsLoad(PLAN, r.plan as TrainingPlan, missed.progress, asOf)).toBe(true);
  });

  it('a day or date change re-plans them, and time off of 3 days takes them away', () => {
    const asOf = addDays(START, 44);
    const { runs, progress } = live(PLAN, asOf, 'done');
    const opts = { asOf, runs, profile, currentVdot: vdot };
    const days = editPlan(PLAN, progress, { kind: 'days', longRunDay: 6 }, opts);
    expect(days.status).toBe('ready');
    expect(days.plan?.goal.preferences?.extraLongRuns).toBe(true);
    const from = addDays(asOf, 5);
    const off = editPlan(PLAN, progress, { kind: 'time_off', from, to: addDays(from, 3) }, opts);
    expect(off.plan).not.toBeNull();
    expect(ahead(off.plan as TrainingPlan, from)).toEqual([]);
    expect(off.changes.map((c) => c.reason)).toContain(EXTRA_LONG_RUNS_PAUSED);
  });

  it.each(days)('a skipped or shorter easy run on day %i keeps the week after easier', (day) => {
    const asOf = addDays(START, day);
    const { runs, progress } = live(PLAN, asOf, 'done');
    const opts = { asOf, runs, profile, currentVdot: vdot };
    const easy = PLAN.weeks
      .filter((w) => isExtraLongRunWeek(PLAN, w))
      .flatMap((w) => w.days.map((d) => ({ d, date: planDayDate(PLAN, w, d) })))
      .filter(({ d, date }) => date > asOf && d.sessions.some((s) => s.type === 'easy'));
    for (const { date } of easy) {
      for (const request of [
        { kind: 'skip', date } as const,
        { kind: 'shorten', date, minutes: 20 } as const,
      ]) {
        const r = editPlan(PLAN, progress, request, opts);
        if (r.plan) expectEasierWeeks(r.plan);
      }
    }
    const raised = replan(PLAN, progress, { ...opts, currentVdot: { ...vdot, vdot: 51 } });
    expectEasierWeeks(raised.plan);
  });

  it('missed both build-up runs, no real run of 25.5 km in 30 days: no 28 km run next', () => {
    const buildUps = PLAN.weeks
      .filter((w) => [16, 13].includes(WEEKS - w.weekNumber + 1))
      .flatMap((w) => w.days.map((d) => planDayDate(PLAN, w, d)));
    // Week 10 before the race holds the first run of 28 km.
    const first = ahead(PLAN, START).find((r) => r.m >= EXTRA_LONG_RUN_MIN_M)?.date as string;
    for (const before of [13, 10, 6, 3]) {
      const asOf = addDays(first, -before);
      const all = live(PLAN, asOf, 'done');
      const missed = (date: string) => buildUps.includes(date) && isoWeekday(date) === 7;
      const runs = all.runs.filter((r) => !missed(r.date));
      const progress: PlanProgress = {
        ...all.progress,
        entries: all.progress.entries.map((e) =>
          missed(e.date)
            ? { key: e.key, date: e.date, index: e.index, source: 'matcher', status: 'missed' }
            : e,
        ),
      };
      const recent = runs.filter((r) => r.date >= addDays(asOf, -30)).map((r) => r.distanceM);
      expect(Math.max(...recent)).toBeLessThan(25_500);
      const opts = { asOf, runs, profile, currentVdot: vdot };
      const easy = planSessions(PLAN).find((s) => s.date > asOf && s.session.type === 'easy');
      const plans = [
        replan(PLAN, progress, opts).plan,
        adaptForMissedLongRuns(PLAN, progress, { asOf, runs }).plan,
        editPlan(PLAN, progress, { kind: 'skip', date: easy?.date ?? '' }, opts).plan,
      ];
      for (const plan of plans) {
        expect(plan).not.toBeNull();
        const next = planSessions(plan as TrainingPlan)
          .filter((s) => s.date >= asOf && s.date <= first)
          .map((s) => s.session.targetDistanceM ?? 0);
        expect(Math.max(...next)).toBeLessThan(EXTRA_LONG_RUN_MIN_M);
      }
    }
  });

  it('a day edit after missed long runs also takes them away', () => {
    const asOf = addDays(START, 58);
    const { runs, progress } = live(PLAN, asOf, 'sundays-missed');
    const easy = planSessions(PLAN).find((s) => s.date > asOf && s.session.type === 'easy');
    const opts = { asOf, runs, profile, currentVdot: vdot };
    const r = editPlan(PLAN, progress, { kind: 'skip', date: easy?.date ?? '' }, opts);
    expect(r.plan).not.toBeNull();
    expect(ahead(r.plan as TrainingPlan, asOf)).toEqual([]);
  });

  // A re-plan close to the race keeps days of the saved plan and gives lost runs back (#1214): never one of these. The
  // race becomes a shorter one: a marathon cannot be moved to the next two weeks.
  describe.each([40, 44, 52, 58, 72, 93])('a nearer race is chosen on day %i', (day) => {
    const asOf = addDays(START, day);
    const { runs, progress } = live(PLAN, asOf, 'done');
    const held = [{ from: asOf, to: addDays(asOf, 3), stop: false }];
    const savedM = new Map<string, number>();
    for (const s of planSessions(PLAN)) {
      savedM.set(s.date, (savedM.get(s.date) ?? 0) + (s.session.targetDistanceM ?? 0));
    }

    /** No run ahead is over the normal long run limits, no week has the mark, and a week after a longer run is easier. */
    function expectNormal(plan: TrainingPlan | null): void {
      if (!plan) return;
      // A run already done keeps its mark; a normal long run may share its week when the race is on another weekday.
      const done = (w: PlanWeek) =>
        w.days.some(
          (d) => planDayDate(plan, w, d) < asOf && d.sessions.some((s) => s.type === 'long'),
        );
      const shared = ahead({ ...plan, weeks: plan.weeks.filter(done) }, asOf).map((r) => r.date);
      expect(ahead(plan, asOf).filter((r) => !shared.includes(r.date))).toEqual([]);
      expectEasierWeeks(plan, asOf);
      // The 7 days after a longer run hold no more than the saved plan had, whatever week they are in now.
      for (const long of ahead(PLAN, addDays(asOf, -7)).filter((r) => r.date < asOf)) {
        const after = [1, 2, 3, 4, 5, 6, 7].map((n) => addDays(long.date, n));
        const nowM = planSessions(plan)
          .filter((s) => after.includes(s.date) && s.session.type !== 'race')
          .reduce((t, s) => t + (s.session.targetDistanceM ?? 0), 0);
        const mostM = after.reduce((t, date) => t + (savedM.get(date) ?? 0), 0);
        expect(nowM, `the 7 days after ${long.date}`).toBeLessThanOrEqual(mostM + 1000);
      }
      for (const w of plan.weeks) {
        const { maxM, maxSec } = longRunLimits(weekM(w));
        for (const d of w.days) {
          const date = planDayDate(plan, w, d);
          if (date < asOf) continue;
          for (const s of d.sessions) {
            const m = s.targetDistanceM ?? 0;
            // Below 18 km the distance limit is about a short week, not about these runs.
            if (s.type === 'race' || s.type === 'rest' || m <= 18_000) continue;
            // Today's own run of the saved plan may stay as it is.
            if (date === asOf && m <= (savedM.get(date) ?? 0) + 1) continue;
            expect(m, `${date} ${s.title}`).toBeLessThanOrEqual(maxM + 50);
            expect(s.targetDurationSec ?? 0, `${date} ${s.title}`).toBeLessThanOrEqual(maxSec + 1);
          }
        }
      }
    }

    it.each([
      ['5k', 7],
      ['5k', 11],
      ['10k', 10],
      ['10k', 13],
      ['half', 14],
      ['half', 17],
      ['marathon', 17],
    ] as const)('a %s in %i days: none comes back, then or later', (distance, left) => {
      const date = addDays(asOf, left);
      for (const more of [{}, { held }]) {
        const opts = { asOf, runs, profile, currentVdot: vdot, ...more };
        const near = editPlan(PLAN, progress, { kind: 'goal', distance, date }, opts);
        expect(near.plan).not.toBeNull();
        const saved = near.plan as TrainingPlan;
        expectNormal(saved);
        for (const request of [
          { kind: 'days', longRunDay: 6 } as const,
          { kind: 'days', runDaysPerWeek: 6 } as const,
          { kind: 'goal', date: addDays(date, 1) } as const,
        ]) {
          expectNormal(editPlan(saved, progress, request, opts).plan);
        }
        if (!('held' in more)) continue;
        // On a held day nothing gets longer than the saved plan had it.
        for (const s of planSessions(saved)) {
          if (s.date < asOf || s.date > held[0].to || s.session.type === 'race') continue;
          expect(s.session.targetDistanceM ?? 0, s.date).toBeLessThanOrEqual(
            (savedM.get(s.date) ?? 0) + 1,
          );
        }
      }
    });
  });

  // The race on each other weekday, from the last day of a week, just after a longer run and between.
  describe.each([44, 48, 50, 54, 63, 76, 96])('the race on another weekday, on day %i', (day) => {
    const asOf = addDays(START, day);
    const { runs, progress } = live(PLAN, asOf, 'done');
    const opts = { asOf, runs, profile, currentVdot: vdot };
    const lastDay = (plan: TrainingPlan, w: PlanWeek) =>
      planDayDate(plan, w, w.days[w.days.length - 1] as PlanDay);
    /** The longer long runs of `plan` that are done and still have their mark. */
    const doneLonger = (plan: TrainingPlan) =>
      plan.weeks
        .filter((w) => w.extraLongRun)
        .flatMap((w) =>
          w.days
            .filter((d) => d.sessions.some((s) => s.type === 'long'))
            .map((d) => planDayDate(plan, w, d)),
        )
        .filter((date) => date < asOf);
    /** Findings about the week after a longer long run that still count. */
    const tooHard = (plan: TrainingPlan) =>
      validateDanielsCaps(plan).filter((v) => {
        const week = plan.weeks.find((w) => w.weekNumber === v.weekNumber) as PlanWeek;
        const before = plan.weeks.find((w) => w.weekNumber === week.weekNumber - 1) as PlanWeek;
        const doneM = weekM({
          ...week,
          days: week.days.filter((d) => planDayDate(plan, week, d) < asOf),
        });
        return (
          v.rule === CAP_RULES.longRecovery &&
          lastDay(plan, week) >= asOf &&
          doneM <= (recoveryWeekMaxM(plan, before) as number) - 5
        );
      });
    /** Marks on longer runs whose week after is over too, in the old weeks and the new ones, taken off. */
    const forgotten: TrainingPlan = {
      ...PLAN,
      weeks: PLAN.weeks.map((w, i) => {
        const next = PLAN.weeks[i + 1];
        if (!next || lastDay(PLAN, next) >= addDays(asOf, -6)) return w;
        const { extraLongRun: _mark, ...rest } = w;
        return rest;
      }),
    };

    it.each([-6, -5, -4, -3, -2, -1, 1, 2, 3, 4, 5, 6])('moved by %i days: accepted', (by) => {
      const date = addDays(PLAN.goal.date as string, by);
      const r = editPlan(PLAN, progress, { kind: 'goal', date }, opts);
      expect(r.reason).toBeNull();
      const plan = r.plan as TrainingPlan;
      const again = editPlan(plan, progress, { kind: 'goal', date: addDays(date, 1) }, opts);
      expect(again.reason).toBeNull();
      const now = replan(plan, progress, opts);
      expect(now.validation.valid).toBe(true);
      expect(now.validation.violations.filter((v) => v.severity === 'error')).toEqual([]);
      const known = doneLonger(PLAN);
      for (const p of [plan, again.plan as TrainingPlan, now.plan]) {
        expect(tooHard(p)).toEqual([]);
        // The mark stays with the run, so the week after it is held too.
        expect(doneLonger(p)).toEqual(known);
      }
      // No run ahead is shorter because of a week that is over.
      const other = editPlan(forgotten, progress, { kind: 'goal', date }, opts)
        .plan as TrainingPlan;
      const metres = new Map<string, number>();
      for (const s of planSessions(plan)) {
        metres.set(s.date, (metres.get(s.date) ?? 0) + (s.session.targetDistanceM ?? 0));
      }
      const long = (p: TrainingPlan) => ahead(p, asOf).reduce((t, x) => t + x.m, 0);
      expect(long(plan)).toBeGreaterThanOrEqual(long(other) - 1);
      const total = planSessions(other)
        .filter((s) => s.date >= asOf)
        .reduce((t, s) => t + (s.session.targetDistanceM ?? 0), 0);
      const mine = [...metres].filter(([d]) => d >= asOf).reduce((t, [, m]) => t + m, 0);
      expect(mine).toBeGreaterThanOrEqual(total * 0.999);
    });
  });

  it.each([44, 48, 51, 54, 58, 65, 72])(
    'day %i: a moved race puts no longer run next to one that is done',
    (day) => {
      const asOf = addDays(START, day);
      const { runs, progress } = live(PLAN, asOf, 'done');
      const opts = { asOf, runs, profile, currentVdot: vdot };
      const longer = (plan: TrainingPlan) =>
        plan.weeks
          .filter((w) => isExtraLongRunWeek(plan, w))
          .flatMap((w) =>
            w.days
              .filter((d) =>
                d.sessions.some(
                  (s) =>
                    s.type === 'long' &&
                    ((s.targetDistanceM ?? 0) > longRunLimits(weekM(w)).maxM + CAP_TOLERANCE_M ||
                      (s.targetDurationSec ?? 0) > longRunLimits(weekM(w)).maxSec),
                ),
              )
              .map((d) => planDayDate(plan, w, d)),
          )
          .sort();
      const close: string[] = [];
      for (const by of [-14, -7, -6, -5, -4, -3, -2, -1, 1, 2, 3, 4, 5, 6, 7, 8, 14]) {
        for (const longRunDay of [undefined, 1, 3, 6]) {
          const request = { kind: 'goal', date: addDays(PLAN.goal.date as string, by) } as const;
          const moved = editPlan(PLAN, progress, request, opts).plan;
          const plan =
            moved && longRunDay
              ? editPlan(moved, progress, { kind: 'days', longRunDay }, opts).plan
              : moved;
          if (!plan) continue;
          const dates = longer(plan);
          dates.forEach((d, i) => {
            const last = dates[i - 1];
            if (d < asOf || !last || daysBetween(last, d) > 7) return;
            close.push(`race ${by}, long run ${longRunDay ?? 'as it was'}: ${last} and ${d}`);
          });
        }
      }
      expect(close).toEqual([]);
    },
  );

  // The first one is no big share of its new week, or it is still ahead in a week that stays.
  it.each([
    { km: 105, weeks: 16, shift: 6, days: 6, long: 3, vdot: 58, day: 69, by: 7, first: 66 },
    { km: 75, weeks: 18, shift: 0, days: 6, long: 7, vdot: 52, day: 103, by: 7, first: 104 },
  ])('at $km km the race moved on day $day: no longer run beside the one on day $first', (c) => {
    const start = addDays(START, c.shift);
    const history = before.map((r) => ({
      ...r,
      date: addDays(r.date, c.shift),
      distanceM: (r.distanceM * c.km) / 75,
    }));
    const currentVdot = { vdot: c.vdot, source: 'race' as const };
    const plan = buildAthletePlan(
      danielsPlanInputs({ profile, runs: history, asOf: addDays(start, -1), currentVdot }),
      {
        goal: {
          distance: 'marathon',
          name: 'marathon',
          date: addDays(start, c.weeks * 7 - 1),
          preferences: {
            runDaysPerWeek: c.days,
            longRunDay: c.long,
            units: 'km',
            extraLongRuns: true,
          },
        },
        startDate: start,
        weeks: c.weeks,
        asOf: start,
        planId: 'p',
      },
    ).result.plan;
    const asOf = addDays(start, c.day);
    const first = addDays(start, c.first);
    expect(ahead(plan, start).map((r) => r.date)).toContain(first);
    // Long runs a little short, as they are run.
    const done = planSessions(plan).filter(
      (s) => s.date < asOf && (s.session.targetDistanceM ?? 0),
    );
    const metres = (s: (typeof done)[number]) =>
      (s.session.targetDistanceM ?? 0) * (s.session.type === 'long' ? 0.97 : 0.95);
    const runs = [
      ...history,
      ...done.map((s) => ({ date: s.date, distanceM: metres(s), sportType: 'run' })),
    ];
    const entries = done.map((s) => ({
      key: s.key,
      date: s.date,
      index: s.index,
      source: 'matcher' as const,
      status: 'completed' as const,
      activityId: s.key,
      actualDistanceM: Math.round(metres(s)),
    }));
    const progress: PlanProgress = { planId: 'p', updatedAt: asOf, entries, overrides: [] };
    const date = addDays(plan.goal.date as string, c.by);
    const opts = { asOf, runs, profile, currentVdot };
    const moved = editPlan(plan, progress, { kind: 'goal', date }, opts).plan as TrainingPlan;
    const beside = moved.weeks.flatMap((w) =>
      w.days.flatMap((d) => {
        const on = planDayDate(moved, w, d);
        if (on <= first || daysBetween(first, on) > 8) return [];
        const limits = longRunLimits(weekM(w));
        return d.sessions
          .filter(
            (s) =>
              s.type === 'long' &&
              ((s.targetDistanceM ?? 0) > limits.maxM + CAP_TOLERANCE_M ||
                (s.targetDurationSec ?? 0) > limits.maxSec),
          )
          .map((s) => `${on}: ${s.targetDistanceM} m`);
      }),
    );
    expect(beside).toEqual([]);
    expect(
      ahead(moved, asOf).filter((r) => r.date > first && daysBetween(first, r.date) <= 8),
    ).toEqual([]);
  });

  // What the saved rest day after the last long run takes (#1314): the run that landed on it, and what the long run
  // of that week loses to its share. No other metre may go, so the floor below stays as it was.
  const rested = {
    date: '2026-05-09',
    runM: 15_018,
    long: '2026-05-10',
    longM: 18_188,
    lessM: 1_346,
  };

  // Every limit is repaired on the whole plan. A finished week made shorter there took the ramp of the weeks ahead down.
  it.each([
    [34, 2, 844_000, undefined],
    [36, -5, 774_500, undefined],
    [40, -5, 825_500, undefined],
    [66, -5, 609_500, rested],
    [66, 2, 694_800, rested],
  ])(
    'day %i, the race moved by %i days: a week that is over takes nothing from the runs ahead',
    (day, by, atLeastM, rest) => {
      const asOf = addDays(START, day);
      const { runs, progress } = live(PLAN, asOf, 'done');
      const date = addDays(PLAN.goal.date as string, by);
      const opts = { asOf, runs, profile, currentVdot: vdot };
      const plan = editPlan(PLAN, progress, { kind: 'goal', date }, opts).plan as TrainingPlan;
      const m = planSessions(plan)
        .filter((s) => s.date >= asOf)
        .reduce((t, s) => t + (s.session.targetDistanceM ?? 0), 0);
      expect(m + (rest ? rest.runM + rest.lessM : 0)).toBeGreaterThanOrEqual(atLeastM);
      if (!rest) return;
      const on = (date: string) => planSessions(plan).filter((s) => s.date === date);
      expect(on(rest.date)).toEqual([]);
      expect(on(rest.long).map((s) => Math.round(s.session.targetDistanceM ?? 0))).toEqual([
        rest.longM,
      ]);
    },
  );

  // Two weeks of the new grouping can end up with runs already done that are over the limit alone. No run ahead mends
  // that, so it refuses nothing, but the days left in such a week get no more than the saved plan had on them.
  it('puts nothing more on the days left in a week that holds too much already', () => {
    const work = (ss: readonly WorkoutSuggestion[]) => [
      ss.reduce((t, s) => t + (s.targetDistanceM ?? 0), 0),
      ss.reduce((t, s) => t + (s.targetDurationSec ?? 0), 0),
      ss.filter((s) => ['threshold', 'interval', 'tempo', 'repetition'].includes(s.type)).length,
    ];
    const seen = new Map<number, number>();
    const check = (plan: TrainingPlan, asOf: string, label: string) => {
      const saved = new Map<string, WorkoutSuggestion[]>();
      for (const w of PLAN.weeks) {
        for (const d of w.days) saved.set(planDayDate(PLAN, w, d), d.sessions);
      }
      for (const week of plan.weeks) {
        const over = (d: PlanDay) => planDayDate(plan, week, d) < asOf;
        if (week.days.every(over) || !recoveryWeekOver(plan, week, over)) continue;
        for (const day of week.days.filter((d) => !over(d))) {
          const date = planDayDate(plan, week, day);
          if (day.sessions.some((s) => s.type === 'race')) continue;
          const most = work(saved.get(date) ?? []);
          for (const [i, x] of work(day.sessions).entries()) {
            expect(x, `${label}: ${date}`).toBeLessThanOrEqual((most[i] as number) + 1);
          }
          expect(work(day.sessions)[2], `${label}: ${date}`).toBeLessThanOrEqual(most[2] as number);
          // No run given back by a re-plan close to the race.
          for (const s of day.sessions) expect(s.rationale).not.toMatch(/day you already had/);
          const at = daysBetween(START, asOf);
          seen.set(at, (seen.get(at) ?? 0) + 1);
        }
      }
    };
    for (const at of [51, 52, 53, 54, 93, 94, 95, 96]) {
      const asOf = addDays(START, at);
      const { runs, progress } = live(PLAN, asOf, 'done');
      const opts = { asOf, runs, profile, currentVdot: vdot };
      const requests = [
        ...[-6, -5, -4, -3, -2, -1, 1, 2, 3, 4, 5, 6].map((by) => ({
          kind: 'goal' as const,
          date: addDays(PLAN.goal.date as string, by),
        })),
        // Close to the race a re-plan gives lost runs back.
        ...(['half', '10k'] as const).flatMap((distance) =>
          [7, 8, 9, 10, 11, 12, 13].map((left) => ({
            kind: 'goal' as const,
            distance,
            date: addDays(asOf, left),
          })),
        ),
      ];
      for (const request of requests) {
        const label = `day ${at}, ${JSON.stringify(request)}`;
        const { plan } = editPlan(PLAN, progress, request, opts);
        if (!plan) continue;
        check(plan, asOf, label);
        check(replan(plan, progress, opts).plan, asOf, `${label}, re-planned`);
      }
    }
    expect(seen.get(54)).toBeGreaterThan(0);
    expect(seen.get(96)).toBeGreaterThan(0);
  }, 120_000);

  it('without the wish a re-plan never adds them', () => {
    const plan = build(false);
    const asOf = addDays(START, 44);
    const { runs, progress } = live(plan, asOf, 'done');
    const r = replan(plan, progress, { asOf, profile, runs, currentVdot: vdot });
    expect(r.extraLongRuns).toBeUndefined();
    expect(JSON.stringify(r.plan)).not.toContain('extraLongRun');
  });
});

describe('the last longer long run and race day (#1219)', () => {
  /** The days from each longer long run ahead to the race. */
  const daysOut = (plan: TrainingPlan, asOf: string) =>
    ahead(plan, asOf).map((r) => daysBetween(r.date, plan.goal.date as string));
  const raceOn = (day: number): TrainingPlan => ({
    ...PLAN,
    goal: { ...PLAN.goal, date: addDays(START, day) },
  });
  /** The long runs ahead over the normal limits and less than 20 days before the race. */
  const tooClose = (plan: TrainingPlan, asOf: string, slackM = CAP_TOLERANCE_M) =>
    plan.weeks.flatMap((w) =>
      w.days
        .filter((d) => {
          const date = planDayDate(plan, w, d);
          const near = daysBetween(date, plan.goal.date as string) < EXTRA_LONG_RUN_MIN_DAYS_OUT;
          return date >= asOf && near;
        })
        .flatMap((d) => d.sessions.filter((s) => s.type === 'long'))
        .map((s) => s.targetDistanceM ?? 0)
        .filter((m) => m > longRunLimits(weekM(w)).maxM + slackM),
    );

  it.each([0, 1, 2, 3, 4, 5, 6])('a new plan with the race on weekday %i + 1', (k) => {
    for (const longRunDay of [1, 2, 3, 4, 5, 6, 7]) {
      const start = addDays(START, k);
      const plan = build(true, start, longRunDay);
      const out = daysOut(plan, start);
      expect(out.length).toBeGreaterThan(0);
      expect(Math.min(...out)).toBeGreaterThanOrEqual(EXTRA_LONG_RUN_MIN_DAYS_OUT);
      expect(tooClose(plan, start)).toEqual([]);
    }
  });

  it('keeps its limits 20 days before the race and loses them at 19', () => {
    // The last one is on day 104, a Sunday; the race is on day 125.
    const capped = (plan: TrainingPlan) =>
      validateDanielsCaps(plan).filter((v) => v.rule === CAP_RULES.longCap && v.weekNumber === 15);
    expect(capped(raceOn(124))).toEqual([]);
    expect(capped(raceOn(123))).toHaveLength(1);

    const asOf = addDays(START, 98);
    const { runs, progress } = live(PLAN, asOf, 'done');
    const opts = { asOf, runs, profile, currentVdot: vdot };
    const kept = adaptForMissedLongRuns(raceOn(124), progress, { asOf, runs });
    expect(kept.changed).toBe(false);
    const saturday = restoreLongRuns(raceOn(124), PLAN, progress, { asOf, runs, held: [] });
    expect(daysOut(saturday.plan, asOf)).toEqual([20]);

    const friday = raceOn(123);
    const easy = planSessions(PLAN).find((s) => s.date > asOf && s.session.type === 'easy');
    const skip = { kind: 'skip', date: easy?.date ?? '' } as const;
    const synced = adaptForMissedLongRuns(friday, progress, { asOf, runs });
    expect(synced.reasons).toContain(EXTRA_LONG_RUN_NEAR_RACE);
    const undone = restoreLongRuns(friday, PLAN, progress, { asOf, runs, held: [] });
    expect(undone.reasons).toEqual([EXTRA_LONG_RUN_NEAR_RACE]);
    const plans = [
      synced.plan,
      undone.plan,
      editPlan(friday, progress, skip, opts).plan,
      editPlan(friday, progress, skip, { ...opts, runs: [] }).plan,
    ];
    for (const plan of plans) {
      expect(plan).not.toBeNull();
      expect(ahead(plan as TrainingPlan, asOf)).toEqual([]);
      // The lighter week also turns its threshold day into an easy run. A long run that only
      // became a bigger share that way stays (`shareOfLess`): here 265 m over 25% of the week.
      expect(tooClose(plan as TrainingPlan, asOf, 300)).toEqual([]);
      expect(neverAddsLoad(friday, plan as TrainingPlan, progress, asOf)).toBe(true);
    }
  });

  // On day 40, a Saturday, the next longer long run is tomorrow.
  const moved = Array.from({ length: 14 }, (_, k) => 54 + k);
  it.each(moved)('the race moved to day %i: none is too close', (day) => {
    const asOf = addDays(START, 40);
    const { runs, progress } = live(PLAN, asOf, 'done');
    expect(ahead(PLAN, asOf)[0]?.date).toBe(addDays(START, 41));
    const opts = { asOf, runs, profile, currentVdot: vdot };
    const date = addDays(START, day);
    const r = editPlan(PLAN, progress, { kind: 'goal', date }, opts);
    expect(r.plan?.goal.date).toBe(date);
    const plan = r.plan as TrainingPlan;
    for (const n of daysOut(plan, asOf)) expect(n).toBeGreaterThanOrEqual(20);
    expect(tooClose(plan, asOf)).toEqual([]);
    const again = replan(plan, progress, opts).plan;
    const back = restoreLongRuns(plan, again, progress, { asOf, runs, held: [] }).plan;
    for (const p of [again, back]) {
      for (const n of daysOut(p, asOf)) expect(n).toBeGreaterThanOrEqual(20);
      expect(tooClose(p, asOf)).toEqual([]);
    }
  });

  it('the saved run of this week does not stay when the race moves to 16 days after it', () => {
    const asOf = addDays(START, 40);
    const { runs, progress } = live(PLAN, asOf, 'done');
    const sunday = addDays(START, 41);
    const longOn = (plan: TrainingPlan) =>
      planSessions(plan).find((s) => s.date === sunday)?.session.targetDistanceM ?? 0;
    // The saved run has the longer limits, and the check of a plan refuses it with this race.
    const week = PLAN.weeks[5] as PlanWeek;
    expect(week.extraLongRun).toBe(true);
    expect(longOn(PLAN)).toBeGreaterThan(longRunLimits(weekM(week)).maxM + CAP_TOLERANCE_M);
    const found = (plan: TrainingPlan) =>
      validateDanielsCaps(plan).filter((v) => v.rule === CAP_RULES.longCap && v.weekNumber === 6);
    expect(found(PLAN)).toEqual([]);
    expect(found(raceOn(57))).toHaveLength(1);

    const opts = { asOf, runs, profile, currentVdot: vdot };
    const request = { kind: 'goal', date: addDays(START, 57) } as const;
    const plan = editPlan(PLAN, progress, request, opts).plan as TrainingPlan;
    const kept = plan.weeks.find((w) =>
      w.days.some((d) => planDayDate(plan, w, d) === sunday),
    ) as PlanWeek;
    expect(kept.extraLongRun).toBeUndefined();
    expect(longOn(plan)).toBeLessThanOrEqual(longRunLimits(weekM(kept)).maxM + CAP_TOLERANCE_M);
  });

  it('a longer long run already done stays, with an easier week after it', () => {
    const asOf = addDays(START, 84);
    const { runs, progress } = live(PLAN, asOf, 'done');
    const plan = raceOn(97);
    const done = plan.weeks[11] as PlanWeek;
    const long = done.days.find((d) => d.sessions.some((s) => s.type === 'long')) as PlanDay;
    expect(planDayDate(plan, done, long)).toBe(addDays(START, 83));
    expect(isExtraLongRunDay(plan, done, long)).toBe(false);
    const r = adaptForMissedLongRuns(plan, progress, { asOf, runs }).plan ?? plan;
    expect(r.weeks[11]).toEqual(done);
    expect(recoveryWeekMaxM(r, done)).toBeDefined();
    expectEasierWeeks(r);
  });
});

describe('no longer long run beside one just done (#1219)', () => {
  const DONE = ahead(PLAN, START).filter((r) => r.date < addDays(START, 98));
  /** The past of PLAN with its longer long run of `date` run `shift` days from its day. */
  const livedWith = (date: string, asOf: string, shift: number) => {
    const past = addDays(date, 1);
    const { runs, progress } = live(PLAN, past > asOf ? past : asOf, 'done');
    const moved = runs.map((r) => (r.date === date ? { ...r, date: addDays(date, shift) } : r));
    return { progress, runs: moved.filter((r) => r.date < asOf) };
  };
  /** The first longer long run ahead over the normal limits, in days after `date`; not the one of `done`. */
  const nextAfter = (plan: TrainingPlan, date: string, asOf: string, done?: string) =>
    Math.min(
      ...ahead(plan, asOf)
        .filter((r) => r.date !== done)
        .filter((r) => r.m > longRunLimits(r.weekM).maxM + CAP_TOLERANCE_M)
        .map((r) => daysBetween(date, r.date)),
    );

  it('has three of them to test with', () => {
    expect(DONE.length).toBeGreaterThanOrEqual(3);
  });

  it.each([
    ['a day early', -1],
    ['on its day', 0],
    ['a day late', 1],
  ])('done %s, the race moves: at least the easier week between', (_, shift) => {
    let made = 0;
    for (const { date, weekM: weekOfM } of DONE.slice(-3)) {
      const ran = addDays(date, shift);
      for (const k of [1, 2, 4, 6]) {
        const asOf = addDays(ran, k);
        const opts = { asOf, profile, currentVdot: vdot, runs: livedWith(date, asOf, shift).runs };
        const { progress } = livedWith(date, asOf, shift);
        for (const weeks of [-3, -2, -1, 1, 2]) {
          const to = addDays(PLAN.goal.date as string, weeks * 7);
          const plan = editPlan(PLAN, progress, { kind: 'goal', date: to }, opts).plan;
          if (!plan) continue;
          made++;
          const how = `${date} ${shift}, on ${asOf}, race ${to}`;
          expect(nextAfter(plan, ran, asOf, date), how).toBeGreaterThan(EXTRA_LONG_RUN_APART_DAYS);
          const i = plan.weeks.findIndex((w) =>
            w.days.some((d) => planDayDate(plan, w, d) === addDays(date, 7)),
          );
          const next = plan.weeks[i] as PlanWeek;
          if (planDayDate(plan, next, next.days[0] as PlanDay) >= asOf && next.phase !== 'taper') {
            expect(weekM(next), how).toBeLessThanOrEqual(weekOfM * 0.905);
          }
        }
      }
    }
    expect(made).toBeGreaterThan(20);
  });

  it.each([1, 2, 3, 4, 5, 6, 7])('a new plan made %i days after one keeps the easier week', (k) => {
    let beside = 0;
    for (const { date, weekM: weekOfM } of DONE.slice(-3)) {
      for (const shift of [-1, 0, 1]) {
        const ran = addDays(date, shift);
        const asOf = addDays(ran, k);
        const { runs } = livedWith(date, asOf, shift);
        const inputs = danielsPlanInputs({ profile, runs, asOf, currentVdot: vdot });
        const done = extraLongRunsReplaced(PLAN, runs, asOf);
        expect(done?.replaced?.findLast((r) => r.done)?.date).toBe(ran);
        for (const weeks of [4, 7, 10, 11, 13]) {
          const make = (known: boolean) =>
            buildAthletePlan(inputs, {
              goal: { ...PLAN.goal, date: addDays(asOf, weeks * 7 - 1) },
              startDate: asOf,
              weeks,
              asOf,
              planId: 'q',
              ...(known && done ? { extraLongRunsDone: done } : {}),
            }).result.plan;
          const how = `${ran}, on ${asOf}, ${weeks} weeks`;
          if (nextAfter(make(false), ran, asOf) <= EXTRA_LONG_RUN_APART_DAYS) beside++;
          const plan = make(true);
          expect(nextAfter(plan, ran, asOf), how).toBeGreaterThan(EXTRA_LONG_RUN_APART_DAYS);
          expect(weekM(plan.weeks[0] as PlanWeek), how).toBeLessThanOrEqual(weekOfM * 0.905);
          expect(plan.longRunsNotUntil, how).toBe(addDays(ran, EXTRA_LONG_RUN_APART_DAYS));
          // The new plan keeps the day itself, so a race moved on the next day brings none nearer.
          const next = addDays(asOf, 1);
          const moved = editPlan(
            plan,
            null,
            { kind: 'goal', date: addDays(plan.goal.date as string, 21) },
            { asOf: next, runs, profile, currentVdot: vdot },
          ).plan;
          if (moved) {
            expect(nextAfter(moved, ran, next), how).toBeGreaterThan(EXTRA_LONG_RUN_APART_DAYS);
          }
        }
      }
    }
    // Without the old plan there was one: the rule does the work.
    expect(beside).toBeGreaterThan(0);
  });

  it('one still ahead counts when it comes before the new plan starts', () => {
    const { date } = DONE.at(-1) as { date: string };
    const asOf = addDays(date, -1);
    const { runs } = live(PLAN, asOf, 'done');
    const inputs = danielsPlanInputs({ profile, runs, asOf, currentVdot: vdot });
    const make = (startDate: string) =>
      buildAthletePlan(inputs, {
        goal: { ...PLAN.goal, date: addDays(startDate, 10 * 7 - 1) },
        startDate,
        weeks: 10,
        asOf,
        planId: 'q',
        extraLongRunsDone: extraLongRunsReplaced(PLAN, runs, asOf),
      }).result.plan;
    const after = addDays(date, 1);
    expect(make(after).longRunsNotUntil).toBe(addDays(date, EXTRA_LONG_RUN_APART_DAYS));
    expect(nextAfter(make(after), date, asOf)).toBeGreaterThan(EXTRA_LONG_RUN_APART_DAYS);
    // The new plan takes its place when it starts before that day.
    expect(make(asOf).longRunsNotUntil).toBeUndefined();
  });

  it('a long quality run earlier in the week is not the one still ahead', () => {
    const { date } = DONE.at(-1) as { date: string };
    const asOf = addDays(date, -1);
    const { runs } = live(PLAN, asOf, 'done');
    const midweek = { date: addDays(date, -3), distanceM: 27_000, sportType: 'run' };
    const last = extraLongRunsReplaced(PLAN, [...runs, midweek], asOf)?.replaced?.find(
      (r) => r.date >= addDays(date, -6) && r.date <= date,
    );
    expect(last).toMatchObject({ date, done: false });
  });

  it('a missed one leaves no easier week', () => {
    const { date } = DONE.at(-1) as { date: string };
    const asOf = addDays(date, 2);
    const { runs } = live(PLAN, asOf, 'done');
    const missed = runs.filter((r) => r.date !== date);
    const done = extraLongRunsReplaced(PLAN, missed, asOf);
    expect(done?.replaced?.some((r) => r.date === date)).toBe(false);
  });
});
