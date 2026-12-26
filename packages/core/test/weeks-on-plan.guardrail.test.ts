import type { PlanProgress, PlanSessionStatus, TrainingPlan, WorkoutType } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { planSessions } from '../src/coach/matching';
import {
  mergePlanDays,
  type PlanBreak,
  planDayRecords,
  WEEK_BREAKING_MISSES,
  type WeeksOnPlanInput,
  weeksOnPlan,
} from '../src/coach/weeks-on-plan';
import { addDays, daysBetween, eachDay } from '../src/science/dates';

const START = '2026-06-01'; // a Monday
const TYPES: Record<string, WorkoutType> = {
  R: 'rest',
  E: 'easy',
  Q: 'tempo',
  L: 'long',
  C: 'cross_training',
  X: 'race',
};

/** One letter a day, Monday first; runs on Tuesday, Wednesday, Friday and Sunday by default. */
function plan(weeks = 6, over: Partial<TrainingPlan> = {}, pattern = 'REQRERL'): TrainingPlan {
  const start = over.startDate ?? START;
  return {
    id: 'plan',
    createdAt: `${start}T06:00:00Z`,
    kind: 'build',
    goal: { distance: 'half' },
    startDate: start,
    weeks: Array.from({ length: weeks }, (_, w) => ({
      weekNumber: w + 1,
      phase: 'base' as const,
      focus: '',
      days: [...pattern].map((c, d) => ({
        day: d + 1,
        date: addDays(start, w * 7 + d),
        sessions: [{ type: TYPES[c] as WorkoutType, title: c, description: '', rationale: '' }],
      })),
    })),
    ...over,
  };
}

/** Everything before `asOf` completed, but for `except`; null leaves a day without a verdict. */
function progress(
  p: TrainingPlan,
  asOf: string,
  except: Record<string, PlanSessionStatus | null> = {},
): PlanProgress {
  return {
    planId: p.id,
    updatedAt: asOf,
    overrides: [],
    entries: planSessions(p)
      .filter((s) => s.date < asOf && except[s.date] !== null)
      .map((s) => ({
        key: s.key,
        date: s.date,
        index: s.index,
        status: except[s.date] ?? 'completed',
        source: 'matcher' as const,
      })),
  };
}

function weeks(
  asOf: string,
  except: Record<string, PlanSessionStatus | null> = {},
  over: Partial<WeeksOnPlanInput> = {},
) {
  const p = over.plan ?? plan();
  return weeksOnPlan({
    plan: p,
    progress: progress(p, asOf, except),
    asOf,
    syncedOn: asOf,
    ...over,
  });
}

/** The second week, Tuesday to Sunday: two sessions left out, which ends the run of weeks. */
const TWO_MISSED = { '2026-06-09': 'missed', '2026-06-10': 'missed' } as const;
const MONDAY_4 = '2026-06-22';

describe('weeksOnPlan', () => {
  it('counts weeks in a row, rest days included', () => {
    expect(weeks(MONDAY_4)).toMatchObject({
      current: 3,
      total: 3,
      inProgress: true,
      waiting: false,
    });
  });

  it('keeps a week of nothing but rest', () => {
    const p = plan(3, {}, 'RRRRRRR');
    expect(weeks('2026-06-15', {}, { plan: p })?.current).toBe(2);
  });

  it('keeps a week with one session left out, by the matcher or by the runner', () => {
    expect(weeks(MONDAY_4, { '2026-06-09': 'missed' })?.current).toBe(3);
    expect(weeks(MONDAY_4, { '2026-06-09': 'skipped' })?.current).toBe(3);
  });

  it('ends the run of weeks at two sessions left out, and says how many were kept in all', () => {
    expect(WEEK_BREAKING_MISSES).toBe(2);
    expect(weeks(MONDAY_4, TWO_MISSED)).toMatchObject({ current: 1, total: 2 });
    expect(weeks(MONDAY_4, { '2026-06-09': 'skipped', '2026-06-14': 'missed' })?.current).toBe(1);
  });

  it('counts a session done in part as done', () => {
    const partial = Object.fromEntries(eachDay(START, '2026-06-21').map((d) => [d, 'partial']));
    expect(weeks(MONDAY_4, partial as Record<string, PlanSessionStatus>)?.current).toBe(3);
  });

  it('does not judge cross-training, which progress knows nothing about', () => {
    const p = plan(3, {}, 'CECRCRL');
    const cross = Object.fromEntries(
      planSessions(p)
        .filter((s) => s.session.type === 'cross_training')
        .map((s) => [s.date, 'missed' as const]),
    );
    expect(weeks('2026-06-15', cross, { plan: p })?.current).toBe(2);
  });
});

describe('what never breaks a week', () => {
  it('a day held for illness or pain, a stopped day or a session turned into rest', () => {
    const excusedDates = eachDay('2026-06-09', '2026-06-14');
    const out = Object.fromEntries(excusedDates.map((d) => [d, 'missed' as const]));
    expect(weeks(MONDAY_4, out)?.current).toBe(1);
    expect(weeks(MONDAY_4, out, { excusedDates })?.current).toBe(3);
  });

  it('an eased day, run or not, skipped or not', () => {
    const excusedDates = ['2026-06-09', '2026-06-10'];
    const skipped = { '2026-06-09': 'skipped', '2026-06-10': 'skipped' } as const;
    expect(weeks(MONDAY_4, skipped)?.current).toBe(1);
    expect(weeks(MONDAY_4, skipped, { excusedDates })?.current).toBe(3);
    expect(weeks(MONDAY_4, TWO_MISSED, { excusedDates, runDates: excusedDates })?.current).toBe(3);
  });

  it('an easy day of a comeback, once the runner is back that week', () => {
    // Away from Friday to Monday; the easy days run through the 15th.
    const breaks = [{ firstDay: '2026-06-05', lastDay: '2026-06-08' }];
    const away = { '2026-06-05': 'missed', '2026-06-07': 'missed' } as const;
    const out = { ...away, '2026-06-10': 'missed', '2026-06-12': 'missed' } as const;
    expect(weeks(MONDAY_4, out)).toMatchObject({ current: 1, total: 1 });
    expect(weeks(MONDAY_4, out, { breaks })).toMatchObject({ current: 2, total: 2 });
    // Nothing done all week is being away again, and a day after the comeback asks as any other.
    const none = { ...out, '2026-06-09': 'missed', '2026-06-14': 'missed' } as const;
    expect(weeks(MONDAY_4, none, { breaks })).toMatchObject({ current: 1, total: 1 });
    const later = { ...away, '2026-06-17': 'missed', '2026-06-19': 'missed' } as const;
    expect(weeks(MONDAY_4, later, { breaks })).toMatchObject({ current: 0, total: 1 });
  });

  it('days from before anyone noted what was eased: they are unknown, and good weeks still count', () => {
    const w = weeks(MONDAY_4, TWO_MISSED, { easingKnownFrom: '2026-06-15' });
    expect(w).toMatchObject({ current: 2, total: 2, waiting: false });
    expect(w?.weeks[1]?.state).toBe('not_counted');
    expect(weeks(MONDAY_4, TWO_MISSED, { easingKnownFrom: '2026-06-09' })?.current).toBe(1);
  });

  it('time off and pain stages saved in the plan', () => {
    for (const cause of ['time_off', 'pain'] as const) {
      const holds = [{ from: '2026-06-09', to: '2026-06-10', kind: 'easy' as const, cause }];
      expect(weeks(MONDAY_4, TWO_MISSED, { plan: plan(6, { holds }) })?.current).toBe(3);
    }
  });

  it('race week, the race included', () => {
    const race = plan(3, { kind: 'race', goal: { distance: 'half', date: '2026-06-21' } });
    const out = { '2026-06-16': 'missed', '2026-06-17': 'missed', '2026-06-21': 'missed' } as const;
    expect(weeks(MONDAY_4, out, { plan: race })).toMatchObject({ current: 3, inProgress: false });
    expect(weeks(MONDAY_4, out, { plan: plan(3) })?.current).toBe(0);
  });
});

describe('doing more than the plan', () => {
  it('never extends or repairs a run of weeks: runs on other days change nothing', () => {
    const plain = weeks(MONDAY_4, TWO_MISSED);
    const runDates = eachDay(START, '2026-06-21');
    expect(weeks(MONDAY_4, TWO_MISSED, { runDates })).toEqual(plain);
    expect(weeks(MONDAY_4, {}, { runDates })).toEqual(weeks(MONDAY_4));
  });

  it('is not rewarded on a held day: resting and running give the same answer', () => {
    const excusedDates = ['2026-06-09', '2026-06-10'];
    const rested = weeks(MONDAY_4, TWO_MISSED, { excusedDates });
    expect(weeks(MONDAY_4, {}, { excusedDates, runDates: excusedDates })).toEqual(rested);
  });
});

describe('a runner who comes back again and again', () => {
  /** The first session on or after every `every`th day is done and the rest left out; every gap is a break. */
  const seldom = (every: number, emptied: boolean) => {
    const count = 14;
    const full = plan(count);
    const end = addDays(START, count * 7);
    const dates = planSessions(full).map((s) => s.date);
    const ran: string[] = [];
    for (let d = '2026-06-02'; d < end; d = addDays(d, every)) {
      const next = dates.find((x) => x >= d);
      if (next && !ran.includes(next)) ran.push(next);
    }
    const breaks: PlanBreak[] = ran
      .slice(1)
      .map((d, i) => ({ firstDay: addDays(ran[i] as string, 1), lastDay: addDays(d, -1) }));
    const rested = new Set(
      emptied ? breaks.flatMap((b) => eachDay(addDays(b.lastDay, 2), addDays(b.lastDay, 7))) : [],
    );
    const p = {
      ...full,
      weeks: full.weeks.map((w) => ({
        ...w,
        days: w.days.map((d) =>
          rested.has(d.date as string) && !ran.includes(d.date as string)
            ? { ...d, sessions: d.sessions.map((s) => ({ ...s, type: 'rest' as const })) }
            : d,
        ),
      })),
    };
    const except = Object.fromEntries(
      dates.filter((d) => !ran.includes(d)).map((d) => [d, 'missed' as const]),
    );
    return { p, except, breaks, end };
  };

  it.each([
    [7, false],
    [7, true],
    [10, false],
    [10, true],
    [14, false],
    [14, true],
  ])('one run every %i days never makes the count climb (sessions taken out: %s)', (n, emptied) => {
    const { p, except, breaks, end } = seldom(n, emptied);
    for (let asOf = addDays(START, 7); asOf <= end; asOf = addDays(asOf, 7)) {
      const over = breaks.filter((b) => b.lastDay < asOf);
      const now = weeks(asOf, except, { plan: p, breaks: over });
      expect(now?.total ?? 0, asOf).toBeLessThanOrEqual(1);
    }
  });

  it('a week the comeback left without a session, and without a run, neither counts nor breaks', () => {
    const breaks = [{ firstDay: '2026-06-05', lastDay: '2026-06-08' }];
    const full = plan(4);
    const rest = full.weeks.map((w) =>
      w.weekNumber === 2 ? { ...w, days: w.days.map((d) => ({ ...d, sessions: [] })) } : w,
    );
    const p = { ...full, weeks: rest };
    const now = weeks(MONDAY_4, {}, { plan: p, breaks });
    expect(now?.weeks.map((w) => w.state)).toEqual(['kept', 'not_counted', 'kept']);
    expect(now?.current).toBe(2);
    // The same rest without a break, or for an illness, is the plan's own.
    expect(weeks(MONDAY_4, {}, { plan: p })?.current).toBe(3);
    expect(weeks(MONDAY_4, {}, { plan: p, breaks, excusedDates: ['2026-06-09'] })?.current).toBe(3);
  });

  it('a second break on the easy days of the first leaves those of the first as they were', () => {
    const breaks = [
      { firstDay: '2026-06-05', lastDay: '2026-06-08' },
      { firstDay: '2026-06-10', lastDay: '2026-06-13' },
    ];
    const out = {
      '2026-06-05': 'missed',
      '2026-06-10': 'missed',
      '2026-06-12': 'missed',
    } as const;
    expect(weeks('2026-06-15', out, { breaks })).toMatchObject({ current: 2 });
    // The week eased after the second one counts when it was run, and with one session done it adds and ends nothing.
    expect(weeks(MONDAY_4, out, { breaks })).toMatchObject({ current: 3, total: 3 });
    const full = plan(4);
    const one = {
      ...full,
      weeks: full.weeks.map((w) =>
        w.weekNumber === 3
          ? { ...w, days: w.days.map((d) => (d.day === 7 ? d : { ...d, sessions: [] })) }
          : w,
      ),
    };
    expect(weeks(MONDAY_4, out, { plan: one, breaks })).toMatchObject({ current: 2, total: 2 });
  });

  /** The gaps of three days or more that leaving out `out` makes. */
  const gaps = (p: TrainingPlan, out: Record<string, PlanSessionStatus>): PlanBreak[] => {
    const ran = planSessions(p)
      .map((s) => s.date)
      .filter((d) => !(d in out));
    return ran
      .slice(1)
      .map((d, i) => ({ firstDay: addDays(ran[i] as string, 1), lastDay: addDays(d, -1) }))
      .filter((b) => addDays(b.firstDay, 2) <= b.lastDay);
  };

  it.each([
    ['Tuesday, Wednesday, Friday and Sunday, without Friday', 'REQRERL', 4],
    ['Tuesday, Thursday and Sunday, without Thursday', 'RERQRRL', 3],
  ])('one session left out midweek never stops the count: %s', (_name, pattern, day) => {
    const p = plan(12, {}, pattern);
    const out = Object.fromEntries(
      Array.from({ length: 12 }, (_, w) => [addDays(START, w * 7 + day), 'missed' as const]),
    );
    const breaks = gaps(p, out);
    expect(breaks).toHaveLength(12);
    const now = weeks(addDays(START, 84), out, { plan: p, breaks });
    expect(now).toMatchObject({ current: 12, total: 12 });
  });

  it('a week run in full after two single misses counts', () => {
    const out = { '2026-06-05': 'missed', '2026-06-12': 'missed' } as const;
    const breaks = gaps(plan(), out);
    expect(breaks).toHaveLength(2);
    expect(weeks(MONDAY_4, out, { breaks })).toMatchObject({ current: 3, total: 3 });
  });

  it('two runs every second week do not make the count climb', () => {
    const p = plan(12);
    const out = Object.fromEntries(
      planSessions(p)
        .map((s) => s.date)
        .filter((d) => ![1, 2].includes(daysBetween(START, d) % 14))
        .map((d) => [d, 'missed' as const]),
    );
    const now = weeks(addDays(START, 84), out, { plan: p, breaks: gaps(p, out) });
    expect(now?.total).toBeLessThanOrEqual(1);
  });
});

describe('weeks that are not judged', () => {
  it('this week is in progress, whatever was left out in it', () => {
    const out = { '2026-06-16': 'missed', '2026-06-17': 'missed', '2026-06-19': 'missed' } as const;
    expect(weeks('2026-06-20', out)).toMatchObject({ current: 2, inProgress: true });
    expect(weeks('2026-06-21', out)?.weeks).toHaveLength(2);
    expect(weeks(MONDAY_4, out)?.current).toBe(0);
  });

  it('says nothing without a plan, and shows the first week as under way', () => {
    expect(weeksOnPlan({ plan: null, asOf: MONDAY_4 })).toBeNull();
    const earlier = eachDay(START, '2026-06-07').map((date) => ({ date, missed: 0, open: 0 }));
    expect(weeksOnPlan({ plan: null, asOf: MONDAY_4, earlier })).toBeNull();
    expect(weeks(START)).toMatchObject({ current: 0, total: 0, inProgress: true });
    expect(weeks('2026-05-28')).toBeNull();
  });

  it('a week without a sync waits, and breaks nothing', () => {
    const none = { '2026-06-16': null, '2026-06-17': null, '2026-06-19': null, '2026-06-21': null };
    expect(weeks(MONDAY_4, none)).toMatchObject({ current: 2, waiting: true });
    // "Missed" worked out again after the last sync says nothing about the days since.
    const out = { '2026-06-16': 'missed', '2026-06-17': 'missed' } as const;
    expect(weeks(MONDAY_4, out, { syncedOn: '2026-06-16' })).toMatchObject({
      current: 2,
      waiting: true,
    });
    expect(weeks(MONDAY_4, out, { syncedOn: null })?.waiting).toBe(true);
    expect(weeks(MONDAY_4, out)?.waiting).toBe(false);
  });

  it('a week the plan covered for three days or fewer neither counts nor breaks', () => {
    // Made on the Friday of the first week.
    const late = plan(3, { createdAt: '2026-06-05T09:00:00Z' });
    const out = { '2026-06-05': 'missed', '2026-06-07': 'missed' } as const;
    const w = weeks('2026-06-15', out, { plan: late });
    expect(w).toMatchObject({ current: 1, total: 1 });
    expect(w?.weeks[0]).toEqual({ weekStart: START, state: 'not_counted' });
  });
});

describe('a plan that was changed, replaced or deleted', () => {
  const records = (p: TrainingPlan, asOf: string, except = {}) =>
    planDayRecords({ plan: p, progress: progress(p, asOf, except), asOf, syncedOn: asOf });

  it('keeps the weeks of the plan before, with weeks without a plan in between', () => {
    const next = plan(6, { id: 'next', startDate: '2026-07-06' });
    const now = { plan: next, earlier: records(plan(3), MONDAY_4) };
    expect(weeks('2026-07-13', {}, now)).toMatchObject({ current: 4, total: 4 });
  });

  it('keeps a broken week broken when a new plan starts', () => {
    const next = plan(6, { id: 'next', startDate: MONDAY_4 });
    const now = { plan: next, earlier: records(plan(3), MONDAY_4, TWO_MISSED) };
    expect(weeks('2026-06-29', {}, now)).toMatchObject({ current: 2, total: 3 });
  });

  it('joins a week two plans share', () => {
    const next = plan(3, { id: 'next', startDate: START, createdAt: '2026-06-11T08:00:00Z' });
    const earlier = records(plan(3), '2026-06-11', { '2026-06-09': 'missed' });
    expect(weeks('2026-06-15', { '2026-06-14': 'missed' }, { plan: next, earlier })?.weeks).toEqual(
      [
        { weekStart: START, state: 'kept' },
        { weekStart: '2026-06-08', state: 'not_kept' },
      ],
    );
  });

  it('never turns a kept day into a missed one, and lets a late run count', () => {
    const kept = [{ date: START, missed: 0, open: 0 }];
    const missed = [{ date: START, missed: 1, open: 0 }];
    const open = [{ date: START, missed: 0, open: 1 }];
    expect(mergePlanDays(kept, missed)).toEqual(kept);
    expect(mergePlanDays(missed, kept)).toEqual(kept);
    expect(mergePlanDays(open, missed)).toEqual(missed);
    expect(mergePlanDays(missed, open)).toEqual(missed);
  });

  it('settles a day the earlier plan left open by the runs that came in later, and never by a guess', () => {
    const next = plan(6, { id: 'next', startDate: MONDAY_4 });
    const unsynced = { '2026-06-16': null, '2026-06-17': null };
    const now = { plan: next, earlier: records(plan(3), MONDAY_4, unsynced) };
    const later = { ...now, syncedOn: '2026-06-24' };
    const runDates = ['2026-06-16', '2026-06-17'];
    expect(weeks('2026-06-24', {}, later)).toMatchObject({ current: 2, waiting: false });
    expect(weeks('2026-06-24', {}, { ...later, runDates })?.current).toBe(3);
    expect(weeks('2026-06-24', {}, { ...now, syncedOn: '2026-06-15' })?.waiting).toBe(true);
  });

  it('leaves a week that was judged before as it was, once its days are gone', () => {
    const settled = [{ weekStart: '2026-06-08', state: 'kept' as const }];
    expect(weeks(MONDAY_4, TWO_MISSED)?.current).toBe(1);
    expect(weeks(MONDAY_4, TWO_MISSED, { settled })).toMatchObject({ current: 3, total: 3 });
    const old = { plan: plan(6, { id: 'next', startDate: MONDAY_4 }), settled };
    expect(weeks('2026-06-29', {}, old)?.weeks.map((w) => w.weekStart)).toEqual([
      '2026-06-08',
      MONDAY_4,
    ]);
  });

  it('ignores a week judged before it was over: the clock was wrong then', () => {
    const settled = [
      { weekStart: '2026-06-15', state: 'kept' as const },
      { weekStart: MONDAY_4, state: 'kept' as const },
      { weekStart: '2027-03-01', state: 'kept' as const },
    ];
    expect(weeks(MONDAY_4, {}, { settled })).toEqual(weeks(MONDAY_4));
    expect(weeks('2026-06-20', {}, { settled })).toEqual(weeks('2026-06-20'));
  });

  it('ignores progress of another plan', () => {
    const p = plan();
    const other = { ...progress(p, MONDAY_4, TWO_MISSED), planId: 'other' };
    expect(weeks(MONDAY_4, {}, { plan: p, progress: other })).toMatchObject({
      total: 0,
      waiting: true,
    });
  });
});
