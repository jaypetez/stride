/**
 * Held days stay held (#1142). An illness check-in rests or eases days, and so
 * do a return from a break and the holds a plan carries (pain, time off); no
 * later rule may put work back on them. A sweep over fevers and head colds, breaks of every length, low
 * readiness on every earlier day of the week, pain holds, re-plans and heat:
 *
 * - a held day has no hard session, and a rest day no run;
 * - a hard session never lands next to another one it was not next to before;
 * - no week gets heavier than the plan it came from;
 * - an injury note turns today into rest and adds nothing anywhere.
 *
 * Twin of HeldDaysTest.kt.
 */
import {
  PlanPreferences,
  type Readiness,
  type TrainingPlan,
  type WorkoutSuggestion,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { checkInHold, planInHold, suggestionInHold } from '../src/coach/check-in-hold';
import {
  acceptedFindings,
  easeHeldDays,
  type HeldDays,
  heldAfterGap,
  ILLNESS_SYSTEMIC_EASY_MAX_MIN,
} from '../src/coach/disruptions';
import {
  adaptForGap,
  adaptPlanForToday,
  applyHeatToWorkout,
  applyReadinessToPlan,
  danielsWeekTotals,
  detectGap,
  editPlan,
  gapReturnDays,
  holdOn,
  isQualitySession,
  makeSession,
  neverAddsLoad,
  painCheckIn,
  planDayDate,
  plannedWeekLoads,
  replan,
  validatePlan,
} from '../src/coach/index';
import { isoWeekday } from '../src/science/dates';
import { addDays, heatAdjustmentPct } from '../src/science/index';
import {
  buildPlan,
  GOALS,
  HAND_THRESHOLD,
  handPlan,
  live,
  PROFILE,
  prng,
  START,
} from './disruptions.fixtures';

const REST_SESSION = {
  type: 'rest',
  targetDistanceM: 0,
  targetDurationSec: 0,
  targetTss: 0,
} as const;
const LOW: Readiness = { score: 40, level: 'low', reasons: [], insufficientData: false };
const HOT = [heatAdjustmentPct(28, 18), heatAdjustmentPct(40, 30)];

const byDate = (p: TrainingPlan) =>
  new Map(p.weeks.flatMap((w) => w.days.map((d) => [planDayDate(p, w, d), d.sessions] as const)));
const hard = (ss: WorkoutSuggestion[] | undefined) => (ss ?? []).some(isQualitySession);
const isRun = (s: WorkoutSuggestion) =>
  s.type !== 'rest' && s.type !== 'race' && s.type !== 'cross_training';

/** Wednesday of the second week: the hard session of the day before is still free to be moved. */
const PAIN_FROM = addDays(START, 9);

const WEEKS = ['RQEEERL', 'REQEEEL', 'RQEEQEL', 'REEQEEL', 'EQEEERL'];

type Variant = 'plain' | 'pain, mild' | 'pain, moderate' | 'pain, severe' | 're-planned';

/** The plan as saved on `asOf`: untouched, with a pain check-in's holds from `day` on, or rebuilt. */
function saved(plan: TrainingPlan, variant: Variant, day: string): TrainingPlan | null {
  if (variant === 'plain') return plan;
  const lived = live(plan, 40, day, 0);
  const base = { asOf: day, runs: lived.runs, profile: PROFILE };
  if (variant === 're-planned') {
    const r = replan(plan, lived.progress, {
      ...base,
      currentVdot: { vdot: 50, source: 'race' },
    } as never);
    return 'plan' in r ? (r.plan as TrainingPlan) : null;
  }
  const severity = variant.slice('pain, '.length) as 'mild' | 'moderate' | 'severe';
  return painCheckIn(plan, lived.progress, { area: 'knee', severity } as never, base as never).plan;
}

const INJURED = 'sharp knee pain, injured';

/** With an injury in the note, `asOf` has no run and no other day, held or not, gets another session or a longer one. */
function checkInjury(
  without: TrainingPlan,
  injured: TrainingPlan,
  asOf: string,
  ran: boolean,
  label: string,
) {
  const other = byDate(without);
  for (const [date, sessions] of byDate(injured)) {
    if (date !== asOf || ran) {
      const was = other.get(date) ?? [];
      expect(sessions.length, `${date} injured ${label}`).toBe(was.length);
      // The week is lighter by today's run, so the weekly guardrails can shorten or drop another easy one.
      sessions.forEach((s, i) => {
        const most = was[i]?.targetDurationSec ?? 0;
        expect(['rest', was[i]?.type], `${date} injured ${label}`).toContain(s.type);
        expect(s.targetDurationSec ?? 0, `${date} injured ${label}`).toBeLessThanOrEqual(most);
      });
    } else {
      expect(sessions.some(isRun), `${date} rests injured ${label}`).toBe(false);
      const kept = (ss?: WorkoutSuggestion[]) => (ss ?? []).filter((s) => s.type === 'race');
      expect(kept(sessions), `${date} race ${label}`).toEqual(kept(other.get(date)));
    }
  }
}

/** Whether the live season has a run done on `asOf`: nothing changes a day that is already run. */
const ranOn = (lived: ReturnType<typeof live>, asOf: string) =>
  (lived.progress?.entries ?? []).some(
    (e) => e.date === asOf && (e.status === 'completed' || e.status === 'partial'),
  );

interface Totals {
  cases: number;
  heldDays: number;
  moved: number;
}

/** Runs one day of one spell with `low` readiness days and checks every rule above. */
function check(
  plan: TrainingPlan,
  c: { note?: string; answeredOn: string; since: string; asOf: string; missed: number },
  low: string[],
  totals: Totals,
) {
  const label = JSON.stringify({ ...c, low, holds: plan.holds?.map((h) => `${h.kind} ${h.from}`) });
  const lived = live(plan, 40, c.asOf, c.missed);
  const adapt = (note?: string) =>
    adaptPlanForToday({
      asOf: c.asOf,
      plan,
      progress: lived.progress,
      dailyLoads: lived.dailyLoads,
      runs: lived.runs,
      profile: PROFILE,
      currentVdot: { vdot: 50, source: 'race' },
      ...(note ? { note } : {}),
      ...(c.note ? { sickSince: c.since, symptomFreeSince: c.answeredOn } : {}),
      readiness: Object.fromEntries(low.map((d) => [d, LOW])),
    });
  const out = adapt(c.note);
  // A share of the cases: each one runs every rule again.
  if (totals.cases % 4 === 0) {
    const injured = adapt([c.note, INJURED].filter(Boolean).join(', '));
    const today = ranOn(lived, c.asOf);
    checkInjury(out.plan as TrainingPlan, injured.plan as TrainingPlan, c.asOf, today, label);
  }
  const days = byDate(out.plan as TrainingPlan);
  const before = byDate(plan);
  const symptom = c.note === 'fever' ? 'systemic' : 'above_neck';
  const hold = c.note
    ? checkInHold({ symptom, answeredOn: c.answeredOn, since: c.since }, c.asOf)
    : null;
  totals.cases++;
  for (const [date, sessions] of days) {
    if (date < c.asOf) continue;
    const ill = hold?.until && date <= hold.until;
    const own = (plan.holds ?? []).find((h) => date >= h.from && date <= h.to);
    if (ill || own) {
      totals.heldDays++;
      expect(hard(sessions) && !(own && !ill && hard(before.get(date))), `${date} ${label}`).toBe(
        false,
      );
      for (const s of sessions) {
        if ((ill && hold.restUntil && date <= hold.restUntil) || own?.kind === 'rest') {
          expect(isRun(s), `${date} rests ${label}`).toBe(false);
        } else if (ill && isRun(s)) {
          // A head cold and the easy days after a fever have the same limit.
          expect(s.targetDurationSec ?? 0, `${date} ${label}`).toBeLessThanOrEqual(45 * 60);
        }
        for (const heat of HOT) {
          const hot = applyHeatToWorkout(s, heat);
          expect(isQualitySession(hot) && !isQualitySession(s), `${date} heat ${label}`).toBe(
            false,
          );
          if (!isRun(s)) expect(hot.type, `${date} heat ${label}`).toBe(s.type);
        }
      }
    }
    const next = addDays(date, 1);
    if (hard(sessions) && !hard(before.get(date))) totals.moved++;
    if (hard(sessions) && hard(days.get(next))) {
      expect(hard(before.get(date)) && hard(before.get(next)), `${date} stacked ${label}`).toBe(
        true,
      );
    }
  }
  expect(neverAddsLoad(plan, out.plan as TrainingPlan, lived.progress, c.asOf), label).toBe(true);
}

/** Of the 672 days a sweep of one plan could check, the seeded share that runs. */
const SHARE = 0.3;

/** Every kind of day of every spell, for `plan`: with a random set of low days, and with all of them low. */
function sweep(plan: TrainingPlan, seed: number, totals: Totals) {
  const rnd = prng(seed);
  for (const note of ['fever', 'head cold', undefined]) {
    for (let a = 7; a < 14; a++) {
      const answeredOn = addDays(START, a);
      for (const sick of note === 'fever' ? [0, 2] : [0]) {
        const since = addDays(answeredOn, -sick);
        const last = note === 'fever' ? 5 : 1;
        for (let k = 0; k <= last; k++) {
          const asOf = addDays(answeredOn, k);
          const dow = (a + k) % 7;
          const earlier = Array.from({ length: dow + 1 }, (_, i) => addDays(asOf, -i));
          for (const missed of [0, 2, 8]) {
            for (const all of [false, true]) {
              const low = earlier.filter(() => all || rnd() < 0.5);
              if (rnd() >= SHARE) continue;
              check(plan, { note, answeredOn, since, asOf, missed }, low, totals);
            }
          }
        }
      }
    }
  }
}

/** The three ways a break meets the readiness rule. */
type Break =
  | 'new'
  /** On a plan that a pain check-in holds too. */
  | 'with a saved hold'
  /** The break is in the saved plan already, so only the readiness rule runs (`settledGaps` in the Kotlin engine). */
  | 'settled';

/** Every day of week 2 after a break of 3 to 14 days, with some and with all earlier days of the week low. */
function sweepBreaks(kind: Break): { heldDays: number; landed: string[] } {
  const landed: string[] = [];
  let heldDays = 0;
  for (const w of WEEKS) {
    const hand = handPlan([w, w, w, w, w, 'REEEERX']);
    const plan = kind === 'with a saved hold' ? saved(hand, 'pain, mild', PAIN_FROM) : hand;
    if (!plan) throw new Error(`${w}: no plan`);
    for (let a = 7; a < 14; a++) {
      const asOf = addDays(START, a);
      for (let missed = 3; missed <= 14; missed++) {
        const lived = live(plan, 40, asOf, missed);
        const opts = {
          asOf,
          profile: PROFILE,
          runs: lived.runs,
          currentVdot: { vdot: 50, source: 'race' as const },
        };
        const gap = detectGap(lived.progress, lived.dailyLoads, asOf);
        const held = heldAfterGap(gap);
        const eased = adaptForGap(plan, lived.progress, gap, opts).plan as TrainingPlan;
        const afterBreak = byDate(eased);
        for (const back of [[1], [0, 1], [1, 2], [0, 1, 2, 3, 4, 5, 6]]) {
          const low = back.filter((i) => i <= a % 7).map((i) => addDays(asOf, -i));
          const readiness = Object.fromEntries(low.map((d) => [d, LOW]));
          const out =
            kind === 'settled'
              ? applyReadinessToPlan(eased, lived.progress, {
                  ...opts,
                  readiness,
                  held: held ? [held] : [],
                })
              : adaptPlanForToday({
                  ...opts,
                  plan,
                  progress: lived.progress,
                  dailyLoads: lived.dailyLoads,
                  readiness,
                });
          const label = JSON.stringify({ kind, w, asOf, missed, low });
          expect(held, label).not.toBeNull();
          const adapted = out.plan as TrainingPlan;
          expect(neverAddsLoad(plan, adapted, lived.progress, asOf), label).toBe(true);
          if (kind !== 'settled' && back.length === 1) {
            const injured = adaptPlanForToday({
              ...opts,
              plan,
              progress: lived.progress,
              dailyLoads: lived.dailyLoads,
              readiness,
              note: INJURED,
            }).plan as TrainingPlan;
            checkInjury(adapted, injured, asOf, ranOn(lived, asOf), label);
          }
          for (const [date, sessions] of byDate(adapted)) {
            if (!held || date < asOf || date < held.from || date > held.to) continue;
            heldDays++;
            if (hard(sessions) && !hard(afterBreak.get(date))) landed.push(`${date} ${label}`);
          }
        }
      }
    }
  }
  return { heldDays, landed };
}

describe('held days stay held', () => {
  const variants: Variant[] = [
    'plain',
    'pain, mild',
    'pain, moderate',
    'pain, severe',
    're-planned',
  ];
  it.each(variants)('%s: no rule puts work back on a held day', { timeout: 120_000 }, (variant) => {
    const totals: Totals = { cases: 0, heldDays: 0, moved: 0 };
    WEEKS.forEach((w, i) => {
      const plan = saved(handPlan([w, w, w, 'REEEERX']), variant, PAIN_FROM);
      expect(plan, `${w} ${variant}`).toBeTruthy();
      sweep(plan as TrainingPlan, 100 + i, totals);
    });
    const built = buildPlan(GOALS[1] as never, 12, 50, 50);
    const plan = built && saved(built, variant, PAIN_FROM);
    expect(plan, 'the built plan').toBeTruthy();
    sweep(plan as TrainingPlan, 7, totals);
    expect(totals.cases).toBeGreaterThan(800);
    expect(totals.heldDays).toBeGreaterThan(1000);
    // The rules still move sessions on days that are free.
    if (variant === 'plain') expect(totals.moved).toBeGreaterThan(0);
  });

  it.each(['new', 'with a saved hold', 'settled'] as const)(
    'no hard session lands on the easy days of a return from a break: %s',
    { timeout: 120_000 },
    (kind) => {
      const { heldDays, landed } = sweepBreaks(kind);
      expect(landed).toEqual([]);
      expect(heldDays).toBeGreaterThan(500);
    },
  );

  it('holds the easy days of each kind of break', () => {
    const gap = (days: number, band: 'none' | 'carry_on' | 'resume' | 'return_short') => ({
      days,
      band,
      firstDay: '2026-03-01',
      lastDay: '2026-03-10',
      ongoing: true,
      missedKeys: [],
    });
    expect(heldAfterGap(gap(0, 'none'))).toBeNull();
    expect(heldAfterGap(gap(2, 'carry_on'))).toBeNull();
    expect(heldAfterGap(gap(4, 'resume'))).toEqual({
      from: '2026-03-11',
      to: '2026-03-12',
      stop: false,
    });
    expect(heldAfterGap(gap(9, 'return_short'))).toEqual({
      from: '2026-03-11',
      to: addDays('2026-03-10', gapReturnDays(9)),
      stop: false,
    });
  });

  it('the day the sweep first found: low readiness on both rest days of a fever', () => {
    const plan = handPlan(['RQEEERL', 'RQEEERL', 'RQEEERL', 'REEEERX']);
    const lived = live(plan, 40, '2026-03-11', 2);
    const out = adaptPlanForToday({
      asOf: '2026-03-11',
      plan,
      progress: lived.progress,
      dailyLoads: lived.dailyLoads,
      profile: PROFILE,
      note: 'fever',
      sickSince: '2026-03-10',
      symptomFreeSince: '2026-03-10',
      readiness: { '2026-03-10': LOW, '2026-03-11': LOW },
    });
    const day = byDate(out.plan as TrainingPlan).get('2026-03-12');
    expect(day?.map((s) => s.type)).toEqual(['easy']);
  });

  it.each([
    ['readiness', 0, [LOW, LOW]],
    ['a break', 2, []],
  ] as const)('%s never moves a missed session onto the easy days after pain', (_, missed, low) => {
    const plan = saved(handPlan(['RQEEEEL', 'RQEEEEL', 'REEEERX']), 'pain, mild', PAIN_FROM);
    const asOf = PAIN_FROM;
    const lived = live(plan as TrainingPlan, 40, asOf, missed || 1);
    const out = adaptPlanForToday({
      asOf,
      plan: plan as TrainingPlan,
      progress: lived.progress,
      dailyLoads: lived.dailyLoads,
      profile: PROFILE,
      readiness: Object.fromEntries(low.map((r, i) => [addDays(asOf, -i), r])),
    });
    const until = plan?.holds?.at(-1)?.to as string;
    const held = [...byDate(out.plan as TrainingPlan)].filter(([d]) => d >= asOf && d <= until);
    expect(held.length).toBeGreaterThan(1);
    expect(held.filter(([, ss]) => hard(ss)).map(([d]) => d)).toEqual([]);
  });

  it('a deferred session goes past the hold when it fits, else it is dropped', () => {
    const plan = handPlan(['RQEEEEL', 'RQEEEEL', 'REEEERX']);
    const on = (held: HeldDays[]) => {
      const r = applyReadinessToPlan(plan, live(plan, 40, '2026-03-10', 0).progress, {
        asOf: '2026-03-10',
        readiness: { '2026-03-10': LOW },
        held,
      });
      const days = byDate(r.plan as TrainingPlan);
      return [...days].filter(([d, s]) => d.startsWith('2026-03-1') && hard(s)).map(([d]) => d);
    };
    expect(on([])).toEqual(['2026-03-11']);
    expect(on([{ from: '2026-03-11', to: '2026-03-11', stop: false }])).toEqual(['2026-03-12']);
    expect(on([{ from: '2026-03-11', to: '2026-03-12', stop: false }])).toEqual([]);
  });

  it('a long run after a fever is a short easy run on the easy days, whatever the weekday', () => {
    const max = ILLNESS_SYSTEMIC_EASY_MAX_MIN * 60;
    const minutes = (ss: WorkoutSuggestion[] | undefined) =>
      (ss ?? []).filter(isRun).reduce((sum, s) => sum + (s.targetDurationSec ?? 0), 0) / 60;
    for (let i = 0; i < 7; i++) {
      const week = `${'E'.repeat(i)}L${'E'.repeat(6 - i)}`;
      const plan = handPlan([week, week, week, 'REEEERX']);
      const before = byDate(plan);
      const long = addDays(START, 7 + i);
      const next = before.get(long)?.[0] as WorkoutSuggestion;
      expect(minutes([next]), week).toBeGreaterThan(ILLNESS_SYSTEMIC_EASY_MAX_MIN);
      // The long run is the first easy day, the last easy day, and the day after the hold.
      for (const [offset, held] of [
        [2, true],
        [3, true],
        [4, false],
      ] as const) {
        const answeredOn = addDays(long, -offset);
        const kept = { symptom: 'systemic', answeredOn, since: answeredOn } as const;
        for (let asOf = answeredOn; asOf <= long; asOf = addDays(asOf, 1)) {
          const label = `${week} +${offset} seen on ${asOf}`;
          const lived = live(plan, 40, asOf, 0);
          const hold = checkInHold(kept, asOf);
          const out = adaptPlanForToday({
            asOf,
            plan,
            progress: lived.progress,
            dailyLoads: lived.dailyLoads,
            runs: lived.runs,
            profile: PROFILE,
            note: 'fever',
            sickSince: answeredOn,
            symptomFreeSince: answeredOn,
            readiness: {},
          });
          for (const shown of [out.plan as TrainingPlan, planInHold(plan, hold, asOf)]) {
            const days = byDate(shown);
            const run = days.get(long)?.[0] as WorkoutSuggestion;
            if (held) {
              expect(run.type, label).toBe('easy');
              expect(run.targetDurationSec, label).toBeLessThanOrEqual(max);
              expect(run.targetDurationSec, label).toBeGreaterThan(max - 60);
            }
            // Nothing gets longer: the minutes taken off are not made up on another day.
            for (const [date, sessions] of days) {
              expect(minutes(sessions), `${date} ${label}`).toBeLessThanOrEqual(
                minutes(before.get(date)) + 1e-9,
              );
            }
            expect(neverAddsLoad(plan, shown, lived.progress, asOf), label).toBe(true);
          }
          if (asOf !== long) continue;
          const suggested = suggestionInHold(next, hold);
          if (held) expect(suggested?.targetDurationSec, label).toBeLessThanOrEqual(max);
          else {
            expect(suggested, label).toBe(next);
            expect(byDate(out.plan as TrainingPlan).get(long), label).toEqual(before.get(long));
          }
        }
      }
    }
  });

  /** `spec` with easy runs of `min` minutes: shorter than the limit on an illness day. */
  const shortEasy = (spec: string[], min: number): TrainingPlan => {
    const plan = handPlan(spec);
    const weeks = plan.weeks.map((w) => {
      const days = w.days.map((d) => ({
        ...d,
        sessions: d.sessions.map((s) =>
          s.type === 'easy' ? makeSession('easy', min, HAND_THRESHOLD, { date: s.date }) : s,
        ),
      }));
      return danielsWeekTotals({ ...w, days });
    });
    return { ...plan, weeks };
  };
  const runMinutes = (ss: WorkoutSuggestion[] | undefined) =>
    (ss ?? []).filter(isRun).reduce((sum, s) => sum + (s.targetDurationSec ?? 0), 0) / 60;

  const runMetres = (ss: WorkoutSuggestion[] | undefined) =>
    (ss ?? []).filter(isRun).reduce((sum, s) => sum + (s.targetDistanceM ?? 0), 0);

  it('a missed hard session never moves onto an illness day', () => {
    const plan = shortEasy(['QEEEREL', 'QEEEREL', 'QEEEREL', 'REEEERX'], 30);
    const lived = live(plan, 40, '2026-03-11', 2);
    const out = adaptPlanForToday({
      asOf: '2026-03-11',
      plan,
      progress: lived.progress,
      dailyLoads: lived.dailyLoads,
      runs: lived.runs,
      profile: PROFILE,
      note: 'fever',
      sickSince: '2026-03-09',
      symptomFreeSince: '2026-03-09',
      readiness: {},
    });
    expect(out.gap.band).toBe('carry_on');
    expect(out.today?.map((s) => [s.type, s.targetDurationSec])).toEqual([['easy', 1800]]);
    expect(runMinutes(byDate(out.plan as TrainingPlan).get('2026-03-12'))).toBe(30);
  });

  it('a re-plan after a longer break keeps rest days and short runs of the hold', () => {
    const week = 'QEEEREL';
    for (const [asOf, answeredOn, min, date, planned] of [
      ['2026-03-12', '2026-03-10', 30, '2026-03-13', 0],
      ['2026-03-09', '2026-03-09', 20, '2026-03-12', 20],
    ] as const) {
      const plan = shortEasy([week, week, week, 'REEEERX'], min);
      const lived = live(plan, 40, asOf, 8);
      const gap = detectGap(lived.progress, lived.dailyLoads, asOf);
      expect(gap.band).toBe('return_short');
      const on = (held: HeldDays[]) => {
        const r = adaptForGap(plan, lived.progress, gap, {
          asOf,
          runs: lived.runs,
          profile: PROFILE,
          currentVdot: { vdot: 45, source: 'race' },
          held,
        });
        expect(r.validation?.valid).toBe(true);
        return runMinutes(byDate(r.plan as TrainingPlan).get(date));
      };
      expect(runMinutes(byDate(plan).get(date))).toBe(planned);
      expect(on([])).toBeGreaterThan(planned);
      expect(
        on([{ from: answeredOn, to: addDays(answeredOn, 3), stop: false }]),
      ).toBeLessThanOrEqual(planned);
    }
  });

  it('no held day is ever longer than in the saved plan', { timeout: 240_000 }, () => {
    const plans: [string, TrainingPlan, number, number[]][] = [];
    const off = [0, 1, 2, 4, 8, 16];
    for (const week of ['QEEEREL', 'EQEEREL', 'REQEEEL', 'EEQEEEL', 'QEEQEEL', ...WEEKS]) {
      for (const min of [20, 40]) {
        plans.push([`${week} ${min} min`, shortEasy([week, week, week, 'REEEERX'], min), 7, off]);
      }
    }
    for (const goal of GOALS) {
      for (const km of [20, 35, 50]) {
        const built = buildPlan(goal, 12, km, 45);
        if (!built) continue;
        plans.push([`${goal.name} ${km} km`, built, 7, off]);
        // Four weeks off fit only later in the plan.
        plans.push([`${goal.name} ${km} km, week 6`, built, 35, [30]]);
      }
    }
    const longer: string[] = [];
    const bands = new Set<string>();
    let heldDays = 0;
    let shortDays = 0;
    let moved = 0;
    for (const [name, plan, first, breaks] of plans) {
      const before = byDate(plan);
      for (const symptom of ['systemic', 'above_neck'] as const) {
        for (let a = first; a < first + 7; a++) {
          const answeredOn = addDays(START, a);
          for (let k = 0; k <= (symptom === 'systemic' ? 4 : 0); k++) {
            const asOf = addDays(answeredOn, k);
            const hold = checkInHold({ symptom, answeredOn, since: answeredOn }, asOf);
            const until = hold?.until;
            for (const missed of breaks) {
              const lived = live(plan, 40, asOf, missed);
              const out = adaptPlanForToday({
                asOf,
                plan,
                progress: lived.progress,
                dailyLoads: lived.dailyLoads,
                runs: lived.runs,
                profile: PROFILE,
                currentVdot: { vdot: 45, source: 'race' },
                // The answer of a hold that is over is no longer passed on.
                ...(hold
                  ? {
                      note: symptom === 'systemic' ? 'fever' : 'head cold',
                      sickSince: answeredOn,
                      symptomFreeSince: answeredOn,
                    }
                  : {}),
                readiness: {},
              });
              bands.add(out.gap.band);
              for (const [date, sessions] of byDate(out.plan as TrainingPlan)) {
                if (date < asOf) continue;
                if (hard(sessions) && !hard(before.get(date))) moved++;
                if (!until || date > until) continue;
                heldDays++;
                const was = runMinutes(before.get(date));
                if (was > 0 && was < ILLNESS_SYSTEMIC_EASY_MAX_MIN) shortDays++;
                if (
                  runMinutes(sessions) > was + 1e-9 ||
                  runMetres(sessions) > runMetres(before.get(date)) + 1e-6
                ) {
                  longer.push(
                    `${name} ${symptom} ${answeredOn} asOf ${asOf} missed ${missed}: ${date} ${was} -> ${runMinutes(sessions)}`,
                  );
                }
              }
            }
          }
        }
      }
    }
    expect(longer).toEqual([]);
    expect([...bands].sort()).toEqual(
      ['carry_on', 'none', 'regenerate', 'resume', 'return_long', 'return_short'].sort(),
    );
    expect(heldDays).toBeGreaterThan(5000);
    expect(shortDays).toBeGreaterThan(1000);
    // Missed sessions still move to the days that are free.
    expect(moved).toBeGreaterThan(0);
  });

  it('no rebuild adds to a held day or puts a hard session on it', { timeout: 120_000 }, () => {
    const plans: [string, TrainingPlan][] = ['QEEEREE', 'EEREEEE'].map((w) => [
      w,
      handPlan([w, w, w, w, w, 'REEEERX']),
    ]);
    for (const goal of GOALS) {
      const built = buildPlan(goal, 12, 35, 45);
      if (built) plans.push([goal.name as string, built]);
    }
    const wrong: string[] = [];
    let withoutHold = 0;
    for (const [name, plan] of plans) {
      const before = byDate(plan);
      for (const day of [8, 10, 16, 20]) {
        const asOf = addDays(START, day);
        const lived = live(plan, 40, asOf, 0);
        for (const [first, last] of [
          [0, 3],
          [0, 13],
          [-2, 6],
        ] as const) {
          const held = { from: addDays(asOf, first), to: addDays(asOf, last), stop: false };
          const worse = (days: HeldDays[]) => {
            const r = replan(plan, lived.progress, {
              asOf,
              runs: lived.runs,
              profile: PROFILE,
              currentVdot: { vdot: 47, source: 'race' },
              held: days,
            });
            expect(r.validation.valid).toBe(true);
            return [...byDate(r.plan)].filter(
              ([d, ss]) =>
                d >= asOf &&
                d <= held.to &&
                (hard(ss) ||
                  runMinutes(ss) > runMinutes(before.get(d)) + 1e-9 ||
                  runMetres(ss) > runMetres(before.get(d)) + 1e-6),
            );
          };
          withoutHold += worse([]).length;
          for (const [d] of worse([held]))
            wrong.push(`${name} asOf ${asOf}, held to ${held.to}: ${d}`);
        }
      }
    }
    expect(wrong).toEqual([]);
    expect(withoutHold).toBeGreaterThan(50);
  });

  it('no held day keeps hard work inside a long easy run (#1197)', { timeout: 120_000 }, () => {
    const HARD = ['tempo', 'threshold', 'interval', 'repetition'];
    // Judged here by type and steps, not by the rule under test.
    const anyHard = (s: WorkoutSuggestion) => {
      if (HARD.includes(s.type)) return true;
      const steps = (s.steps ?? []).flatMap((x) => ('repeat' in x ? x.steps : [x]));
      // Strides are at most 30 s.
      return steps.some(
        (x) =>
          ['M', 'T', 'I', 'R'].includes(x.intensity) &&
          (x.distanceM !== undefined || (x.durationSec ?? 0) > 30),
      );
    };
    const rnd = prng(1197);
    const pick = <T>(a: readonly T[]) => a[Math.floor(rnd() * a.length)] as T;
    const wrong: string[] = [];
    let hidden = 0;
    for (let n = 0; n < 400; n++) {
      const weeks = pick([8, 10, 12, 16]);
      const km = pick([25, 40, 55, 75]);
      const vdot = pick([38, 45, 52]);
      const goal = {
        ...pick(GOALS),
        preferences: PlanPreferences.parse({
          runDaysPerWeek: pick([3, 3, 4, 5]),
          longRunDay: pick([6, 7]),
        }),
      };
      const plan = buildPlan(goal, weeks, km, vdot);
      if (!plan) continue;
      const asOf = addDays(START, 8 + Math.floor(rnd() * (weeks * 7 - 12)));
      const lived = live(plan, km, asOf, 0);
      const held = [{ from: asOf, to: addDays(asOf, 5), stop: false }];
      const opts = { asOf, runs: lived.runs, profile: PROFILE };
      const label = `${goal.distance} ${weeks} weeks ${km} km, as of ${asOf}`;
      const rebuilt = (p: TrainingPlan, days?: HeldDays[]) =>
        replan(p, lived.progress, {
          ...opts,
          currentVdot: { vdot, source: 'race' },
          ...(days ? { held: days } : {}),
        }).plan;
      const onHeld = (p: TrainingPlan) =>
        [...byDate(p)].filter(([d]) => d >= asOf && d <= (held[0]?.to as string));
      hidden += onHeld(plan).filter(([, ss]) =>
        ss.some((s) => anyHard(s) && !isQualitySession(s)),
      ).length;
      for (const [d, ss] of onHeld(rebuilt(plan, held)))
        if (ss.some(anyHard)) wrong.push(`${label}: ${d} is hard`);
      // The days a pain check-in saved in the plan, before and after a re-plan.
      const report = { area: 'knee', severity: pick(['mild', 'moderate', 'severe']) };
      const eased = painCheckIn(plan, lived.progress, report as never, opts as never).plan;
      for (const p of eased ? [eased, rebuilt(eased)] : [])
        for (const [d, ss] of byDate(p))
          if (d >= asOf && holdOn(eased?.holds, d) && ss.some(anyHard))
            wrong.push(`${label}, ${report.severity} pain: ${d} is hard`);
    }
    expect(wrong).toEqual([]);
    expect(hidden).toBeGreaterThan(20);
  });

  it('no rebuild adds to a day that a hold saved in the plan covers', { timeout: 120_000 }, () => {
    const wrong: string[] = [];
    let checked = 0;
    let hardKept = 0;
    for (const goal of GOALS) {
      const plan = buildPlan(goal, 18, 40, 45);
      if (!plan) continue;
      for (const day of [16, 57, 72]) {
        const asOf = addDays(START, day);
        const lived = live(plan, 40, asOf, 0);
        const opts = {
          asOf,
          runs: lived.runs,
          profile: PROFILE,
          currentVdot: { vdot: 46, source: 'race' as const },
        };
        const off = { kind: 'time_off', from: addDays(asOf, 1), to: addDays(asOf, 5) } as const;
        const eased: [string, TrainingPlan | null][] = [
          ...(['mild', 'moderate', 'severe'] as const).map((severity): [string, typeof plan] => {
            const report = { area: 'knee', severity, changesStride: false } as const;
            return [severity, painCheckIn(plan, lived.progress, report, opts).plan as TrainingPlan];
          }),
          ['time off', editPlan(plan, lived.progress, off, opts).plan],
        ];
        for (const [name, now] of eased) {
          if (!now) continue;
          const before = byDate(now);
          for (const vdot of [45, 46]) {
            const r = replan(now, lived.progress, {
              ...opts,
              currentVdot: { vdot, source: 'race' },
            });
            expect(r.validation.valid).toBe(true);
            for (const [d, ss] of byDate(r.plan)) {
              const hold = holdOn(now.holds, d);
              if (d < asOf || !hold || ss.some((s) => s.type === 'race')) continue;
              checked++;
              if (hold.kind === 'light' && hard(ss)) hardKept++;
              const longer = runMinutes(ss) > runMinutes(before.get(d)) + 1e-9;
              if (longer || (hold.kind !== 'light' && hard(ss)))
                wrong.push(`${goal.name}, ${name}, as of ${asOf}: ${d}`);
            }
          }
        }
      }
    }
    expect(wrong).toEqual([]);
    expect(checked).toBeGreaterThan(500);
    // The days back from time off keep their shorter hard sessions.
    expect(hardKept).toBeGreaterThan(0);
  });

  it('a moved race leaves no held week empty that the hold does not empty', () => {
    const km = (plan: TrainingPlan) =>
      plan.weeks.map((w) =>
        w.days
          .flatMap((d) => d.sessions.filter(isRun))
          .reduce((t, s) => t + (s.targetDistanceM ?? 0), 0),
      );
    const tenK = GOALS.find((g) => g.name === '10k') as (typeof GOALS)[number];
    for (const [weeks, left, later] of [
      [16, 10, 28],
      [16, 10, 56],
      [8, 24, 10],
    ] as const) {
      const plan = buildPlan(tenK, weeks, 40, 45) as TrainingPlan;
      const race = addDays(START, weeks * 7 - 1);
      const asOf = addDays(race, -left);
      const { progress, runs } = live(plan, 40, asOf, 0);
      const opts = {
        asOf,
        runs,
        profile: PROFILE,
        currentVdot: { vdot: 45, source: 'race' as const },
      };
      const request = { kind: 'goal', date: addDays(race, later) } as const;
      // Unsaved days, 14 days up to the race or 3 before it.
      const last = addDays(asOf, left < 14 ? 13 : 2);
      const moved = editPlan(plan, progress, request, {
        ...opts,
        held: [{ from: asOf, to: last, stop: false }],
      });
      const now = moved.plan as TrainingPlan;
      expect(
        km(now).every((m) => m > 0),
        `${weeks} weeks, ${later} days later`,
      ).toBe(true);
      const before = byDate(plan);
      for (const [d, ss] of byDate(now)) {
        if (d < asOf || d > last) continue;
        expect(hard(ss), d).toBe(false);
        // The old race day and the days after it set no limit.
        if (d < race)
          expect(runMinutes(ss), d).toBeLessThanOrEqual(runMinutes(before.get(d)) + 1e-9);
      }
      if (left >= 14) continue;
      const report = { area: 'knee', severity: 'severe', changesStride: false } as const;
      const eased = painCheckIn(plan, progress, report, opts).plan as TrainingPlan;
      const after = editPlan(eased, progress, request, opts).plan as TrainingPlan;
      // The week after the old race runs again; only the week of the rest may be empty.
      expect(
        km(after)
          .slice(weeks)
          .every((m) => m > 0),
      ).toBe(true);
    }
  });

  it('a moved race in a held week with a finished long run can be saved', () => {
    for (const [name, weeks, km, later] of [
      ['half', 8, 60, 14],
      ['5k', 12, 25, 7],
    ] as const) {
      const goal = GOALS.find((g) => g.distance === name) as (typeof GOALS)[number];
      const plan = buildPlan(goal, weeks, km, 45) as TrainingPlan;
      const race = addDays(START, weeks * 7 - 1);
      const asOf = addDays(race, -4);
      const { progress, runs } = live(plan, km, asOf, 0);
      const opts = {
        asOf,
        runs,
        profile: PROFILE,
        currentVdot: { vdot: 45, source: 'race' as const },
      };
      const report = { area: 'knee', severity: 'moderate', changesStride: false } as const;
      const eased = painCheckIn(plan, progress, report, opts).plan as TrainingPlan;
      const request = { kind: 'goal', date: addDays(race, later) } as const;
      const moved = editPlan(eased, progress, request, opts).plan as TrainingPlan;
      expect(acceptedFindings(moved, progress, asOf, {}), name).not.toBeNull();
      expect(runMinutes(byDate(moved).get(race)), name).toBeGreaterThan(0);
    }
  });

  it('the weeks after a hold keep their volume when a held week keeps its own runs', () => {
    const marathon = GOALS.find((g) => g.distance === 'marathon') as (typeof GOALS)[number];
    const plan = buildPlan(marathon, 12, 40, 45) as TrainingPlan;
    const asOf = addDays(START, 45);
    const { progress, runs } = live(plan, 40, asOf, 0);
    const opts = {
      asOf,
      runs,
      profile: PROFILE,
      currentVdot: { vdot: 45, source: 'race' as const },
    };
    const last = addDays(asOf, 9);
    for (const longRunDay of [2, 3, 6]) {
      const request = { kind: 'days', longRunDay } as const;
      const km = (held: HeldDays[]) =>
        plannedWeekLoads(
          editPlan(plan, progress, request, { ...opts, held }).plan as TrainingPlan,
        ).map((l) => l.km);
      const free = km([]);
      const eased = km([{ from: asOf, to: last, stop: false }]);
      const after = free.map((_, i) => i).filter((i) => addDays(START, i * 7) > last);
      expect(after.length).toBeGreaterThan(2);
      for (const i of after)
        expect(eased[i], `day ${longRunDay}, week ${i + 1}`).toBeCloseTo(free[i], 0);
      expect(eased.every((x) => x > 0)).toBe(true);
    }
  });

  it('a plan brought back over a finished hard session near its cap can still be saved', () => {
    const plan = handPlan(['QEEEREE', 'QEEEREE', 'QEEEREE', 'QEEEREE', 'QEEEREE', 'REEEERX']);
    const asOf = addDays(START, 15);
    const { progress } = live(plan, 40, asOf, 0);
    const held = [{ from: asOf, to: addDays(asOf, 13), stop: false }];
    const rested: TrainingPlan = {
      ...plan,
      weeks: plan.weeks.map((w) => ({
        ...w,
        days: w.days.map((d) =>
          planDayDate(plan, w, d) < asOf
            ? d
            : { ...d, sessions: d.sessions.map((s) => ({ ...s, ...REST_SESSION })) },
        ),
      })),
    };
    const back = easeHeldDays(plan, rested, held, progress, asOf, {})?.plan as TrainingPlan;
    expect(validatePlan(plan, {}).valid).toBe(true);
    expect(validatePlan(back, {}).valid).toBe(false);
    const accepted = acceptedFindings(back, progress, asOf, {}, plan);
    expect(accepted).not.toBeNull();
    expect(validatePlan(back, { accepted: accepted ?? [] }).valid).toBe(true);
  });

  it('leaves a shorter easy run after a fever as it is', () => {
    const plan = handPlan(['EEEEEEL', 'EEEEEEL', 'REEEERX']);
    const answeredOn = addDays(START, 7);
    const easyDay = addDays(answeredOn, 2);
    const hold = checkInHold({ symptom: 'systemic', answeredOn, since: answeredOn }, easyDay);
    const run = byDate(plan).get(easyDay)?.[0] as WorkoutSuggestion;
    expect(run.targetDurationSec).toBe(ILLNESS_SYSTEMIC_EASY_MAX_MIN * 60);
    expect(suggestionInHold(run, hold)).toBe(run);
    const short = { ...run, targetDurationSec: 1200 };
    expect(suggestionInHold(short, hold)).toBe(short);
    expect(byDate(planInHold(plan, hold, easyDay)).get(easyDay)).toEqual([run]);
  });

  it('a held week keeps no run on an unavailable weekday, whatever day the plan starts (#1162)', () => {
    // Both plans start on a Saturday, so the third day of a week is a Monday.
    const from = (weeks: string[]): TrainingPlan => {
      const p = handPlan(weeks);
      const on = (date: string) => addDays(date, 5);
      return {
        ...p,
        goal: {
          ...p.goal,
          date: on(p.endDate as string),
          preferences: { unavailableDays: [1] },
        } as TrainingPlan['goal'],
        startDate: on(p.startDate),
        endDate: on(p.endDate as string),
        weeks: p.weeks.map((w) => ({
          ...w,
          days: w.days.map((d) => ({ ...d, date: on(d.date as string) })),
        })),
      };
    };
    const before = from(['EEREEEL', 'RREEEER', 'REEEERX']);
    const plan = from(['EEREEEL', 'EERRRRL', 'REEEERX']);
    const asOf = addDays(plan.startDate, 7);
    const held = [{ from: asOf, to: addDays(asOf, 6), stop: false }];
    const eased = easeHeldDays(plan, before, held, null, asOf, {});
    const days = byDate((eased as { plan: TrainingPlan }).plan);
    const runs = [...days].filter(
      ([date, ss]) => date >= asOf && date <= addDays(asOf, 6) && ss.some(isRun),
    );
    expect(runs.map(([date]) => isoWeekday(date))).toEqual([2, 3, 4]);
  });

  it('a cardiac stop has no plan, whatever the readiness', () => {
    const plan = handPlan(WEEKS.slice(0, 3).concat('REEEERX'));
    for (let k = 7; k < 14; k++) {
      const asOf = addDays(START, k);
      const lived = live(plan, 40, asOf, 2);
      const readiness = Object.fromEntries(
        Array.from({ length: 7 }, (_, i) => [addDays(asOf, -i), LOW]),
      );
      const out = adaptPlanForToday({
        asOf,
        plan,
        progress: lived.progress,
        dailyLoads: lived.dailyLoads,
        profile: PROFILE,
        note: 'chest pain',
        readiness,
      });
      expect([out.halted, out.plan, out.today, out.changes]).toEqual([true, null, null, []]);
    }
  });
});
