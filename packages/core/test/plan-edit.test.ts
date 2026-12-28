/** Editing a plan: the outcomes, the words and the rules one by one. */
import { type PlanDay, PlanPreferences, type TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  describeSteps,
  editPlan,
  evaluateCheckpoint,
  isQualitySession,
  newRaceMinDays,
  type PlanEditRequest,
  painCheckIn,
  painHolds,
  planDayDate,
  replan,
  seasonStrip,
  sessionTotals,
  shortenSession,
  timeOffHolds,
} from '../src/coach/index';
import { holdOn } from '../src/coach/plan-keep';
import { addDays, resolveCurrentVdot } from '../src/science/index';
import { buildPlan, GOALS, handPlan, live, PROFILE, START } from './disruptions.fixtures';

const TEN_K = GOALS[1] as (typeof GOALS)[number];
const daniels = () => buildPlan(TEN_K, 12, 50, 50) as TrainingPlan;
/** Mon rest, Tue Q, Wed-Fri E, Sat rest, Sun long; the race on the last day. */
const HAND = ['RQEEERL', 'RQEEERL', 'RQEEERL', 'REEEERX'];
const day = (n: number) => addDays(START, n);

function edit(plan: TrainingPlan, q: PlanEditRequest, asOf: string) {
  const l = live(plan, 50, asOf, 0);
  return editPlan(plan, l.progress, q, {
    asOf,
    profile: PROFILE,
    runs: l.runs,
    currentVdot: { vdot: 50, source: 'race' },
  });
}
const on = (p: TrainingPlan | null, date: string) =>
  p?.weeks.flatMap((w) => w.days.filter((d) => planDayDate(p, w, d) === date))[0] as PlanDay;

describe('move and swap', () => {
  it('moves a run to a rest day and rests the old day', () => {
    const plan = handPlan(HAND);
    const r = edit(plan, { kind: 'move', from: day(8), to: day(7) }, day(7));
    expect(r.status).toBe('ready');
    expect(r.summary).toBe('Move the threshold run from Tue 10 Mar to Mon 9 Mar');
    expect(on(r.plan, day(7)).sessions[0]).toEqual({
      ...on(plan, day(8)).sessions[0],
      date: day(7),
    });
    expect(on(r.plan, day(8)).sessions[0]?.type).toBe('rest');
    expect(r.weeks).toEqual([]);
    expect(r.plan?.revision).toBe(2);
    expect(r.plan?.replanReason).toBe(r.summary);
  });

  it('refuses the past, a run already done, race day and a rest day, in plain words', () => {
    const plan = handPlan(HAND);
    const at = day(9);
    const why = (from: string, to: string) => edit(plan, { kind: 'move', from, to }, at).reason;
    expect(why(day(8), day(10))).toBe('Tue 10 Mar has passed, and past days stay as they are.');
    expect(why(day(12), day(13))).toBe('There is no run on Sat 14 Mar.');
    expect(why(day(24), day(27))).toBe('Race day stays where it is.');
    expect(why(day(9), day(60))).toBe('Fri 1 May is not in your plan.');
  });

  it('offers the eased plan and the nearest clean day when hard days would touch', () => {
    const plan = handPlan(['RQEQERL', 'RQEQERL', 'REEEERX']);
    const r = edit(plan, { kind: 'move', from: day(8), to: day(9) }, day(7));
    expect(r.status).toBe('adjusted');
    expect(r.broken.map((b) => b.message)).toEqual(['Two hard days would be too close together.']);
    const hard = [8, 9, 10].filter((n) => on(r.plan, day(n)).sessions.some(isQualitySession));
    expect(hard).toHaveLength(1);
    expect(r.nearest).toEqual({ kind: 'move', from: day(8), to: day(7) });
  });

  it('refuses a move that would fill another week above its plan', () => {
    const r = edit(handPlan(HAND), { kind: 'move', from: day(13), to: day(14) }, day(7));
    expect(r.status).toBe('refused');
    expect(r.reason).toBe('One of the weeks would hold more running than planned.');
  });
});

describe('shorten and skip', () => {
  it('keeps the key part and cuts the easy ends first', () => {
    const plan = daniels();
    const quality = plan.weeks
      .flatMap((w) => w.days.flatMap((d) => d.sessions))
      .filter((s) => isQualitySession(s) && s.steps);
    expect(quality.length).toBeGreaterThan(5);
    for (const s of quality) {
      const full = s.targetDurationSec as number;
      for (const share of [0.9, 0.7, 0.5, 0.3]) {
        const short = shortenSession(s, full * share);
        expect(short.targetDurationSec).toBeLessThanOrEqual(Math.ceil(full * share));
        expect(short.targetDistanceM).toBeLessThanOrEqual(s.targetDistanceM as number);
        expect(short.targetTss).toBeLessThanOrEqual(s.targetTss as number);
        if (!short.steps) continue;
        const hard = (x: typeof s) => {
          const by = sessionTotals(x.steps ?? []).byIntensity;
          return by.T.durationSec + by.I.durationSec + by.R.durationSec + by.M.durationSec;
        };
        expect(hard(short)).toBeGreaterThan(0);
        expect(hard(short)).toBeLessThanOrEqual(hard(s));
      }
    }
  });

  it('describes what is left in the units of the plan (#1209)', () => {
    const plan = daniels();
    const dates = plan.weeks
      .flatMap((w) => w.days.map((d) => ({ d, date: planDayDate(plan, w, d) })))
      .filter(({ d }) => d.sessions.some((s) => isQualitySession(s) && s.steps))
      .map(({ date }) => date);
    let differ = 0;
    for (const units of ['mi', 'km'] as const) {
      const goal = { ...plan.goal, preferences: PlanPreferences.parse({ units }) };
      for (const date of dates) {
        const r = edit({ ...plan, goal }, { kind: 'shorten', date, minutes: 45 }, date);
        const s = r.plan ? on(r.plan, date).sessions[0] : undefined;
        if (!s?.title.endsWith('(short version)')) continue;
        const own = describeSteps(s.steps ?? [], units === 'mi' ? 'imperial' : 'metric');
        expect(s.description).toBe(own);
        if (units === 'mi' && own !== describeSteps(s.steps ?? [])) differ++;
      }
    }
    expect(differ).toBeGreaterThan(0);
  });

  it('turns under ten minutes into a skip', () => {
    const r = edit(handPlan(HAND), { kind: 'shorten', date: day(9), minutes: 5 }, day(9));
    expect(r.status).toBe('refused');
    expect(r.nearest).toEqual({ kind: 'skip', date: day(9) });
  });
});

describe('time off', () => {
  it('needs no return for two days, eases after a few, and follows Table 9.2 from a week', () => {
    const kinds = (n: number) => timeOffHolds(START, day(n - 1)).map((h) => [h.kind, h.share]);
    expect(kinds(2)).toEqual([['rest', undefined]]);
    expect(kinds(5)).toEqual([
      ['rest', undefined],
      ['easy', 0.8],
      ['light', 0.8],
    ]);
    expect(kinds(10)).toEqual([
      ['rest', undefined],
      ['easy', 0.5],
      ['easy', 0.75],
    ]);
  });

  it('survives a later re-plan', () => {
    const plan = daniels();
    const asOf = day(23);
    const r = edit(plan, { kind: 'time_off', from: day(30), to: day(34) }, asOf);
    const l = live(plan, 50, asOf, 0);
    const again = replan(r.plan as TrainingPlan, l.progress, {
      asOf,
      profile: PROFILE,
      runs: l.runs,
      currentVdot: { vdot: 51, source: 'race' },
    });
    expect(again.validation.valid).toBe(true);
    for (let n = 30; n <= 34; n++) {
      expect(on(again.plan, day(n)).sessions.every((s) => s.type === 'rest')).toBe(true);
    }
    expect(again.plan.holds).toEqual(r.plan?.holds);
  });

  it('stops the day before the race', () => {
    const r = edit(handPlan(HAND), { kind: 'time_off', from: day(20), to: day(30) }, day(9));
    expect(r.nearest).toEqual({ kind: 'time_off', from: day(20), to: day(26) });
  });
});

describe('the goal', () => {
  it('moves the race by any number of days and keeps the past byte for byte', () => {
    const plan = daniels();
    const asOf = day(24);
    for (const shift of [-7, -3, 1, 6, 7, 16]) {
      const date = addDays(plan.goal.date as string, shift);
      const r = edit(plan, { kind: 'goal', date }, asOf);
      expect(r.status, `${shift}`).toBe('ready');
      expect(r.plan?.goal.date).toBe(date);
      expect(on(r.plan, date).day).toBe(7);
      for (let n = 0; n < 24; n++) {
        expect(JSON.stringify(on(r.plan, day(n)).sessions)).toBe(
          JSON.stringify(on(plan, day(n)).sessions),
        );
      }
    }
  });

  it('drops the old goal time with the old distance', () => {
    const r = edit(daniels(), { kind: 'goal', distance: 'half' }, day(10));
    expect(r.plan?.goal.goalTimeSec).toBeUndefined();
    expect(r.summary).toBe('Change your goal: half marathon, no goal time');
  });

  it('refuses a date with no time left to ease off, and says how much is needed', () => {
    const plan = daniels();
    const asOf = day(24);
    const close = edit(plan, { kind: 'goal', date: day(33) }, asOf);
    expect(close).toMatchObject({ status: 'refused', plan: null });
    expect(close.reason).toBe(
      'That is too close: leave at least 10 days from today, so there is time to ease off before the race.',
    );
    expect(close.nearest).toEqual({ kind: 'goal', date: day(34) });
    expect(edit(plan, { kind: 'goal', date: day(34) }, asOf).status).toBe('ready');
    // A longer race needs longer; the same date is fine for the shorter one.
    const half = edit(plan, { kind: 'goal', date: day(34), distance: 'half' }, asOf);
    expect(half.reason).toContain('leave at least 14 days');
    expect([5000, 10000, 21097.5, 42195].map(newRaceMinDays)).toEqual([7, 10, 14, 14]);
    // In race week a race put back a day is never too close.
    expect(edit(plan, { kind: 'goal', date: day(84) }, day(79)).reason ?? '').not.toContain(
      'close',
    );
  });

  it('corrects the date of a race that is almost here, and nothing bigger', () => {
    const race = day(83);
    // Days left when the date turns out to be a day early: the four cases of the review.
    for (const [goal, left] of [
      [GOALS[0], 6],
      [GOALS[1], 8],
      [GOALS[2], 10],
      [GOALS[3], 12],
    ] as const) {
      const plan = buildPlan(goal as (typeof GOALS)[number], 12, 50, 50) as TrainingPlan;
      const asOf = addDays(race, -left);
      const r = edit(plan, { kind: 'goal', date: day(82) }, asOf);
      expect(r.status, goal?.distance).not.toBe('refused');
      expect(r.plan?.goal.date).toBe(day(82));
      expect(r.notes).toContain('The race is close, so the plan only gets easier.');
      expect(on(r.plan, day(82)).sessions[0]).toEqual({
        ...on(plan, race).sessions[0],
        date: day(82),
      });
      const far = edit(plan, { kind: 'goal', date: day(79) }, asOf);
      expect(far.reason).toContain('That is too close: leave at least');
      expect(far.nearest).toEqual({ kind: 'goal', date: day(80) });
    }
  });

  it('corrects a race at or just outside the minimum too, once the new date is inside it', () => {
    const plan = daniels();
    // 10k: at least 10 days. Days left, days earlier, corrected?
    for (const [left, back, corrected] of [
      [10, 1, true],
      [10, 3, true],
      [12, 3, true],
      [12, 2, false],
      [13, 3, false],
    ] as const) {
      const r = edit(plan, { kind: 'goal', date: day(83 - back) }, day(83 - left));
      expect(r.status, `${left} -${back}`).not.toBe('refused');
      expect(r.notes.includes('The race is close, so the plan only gets easier.')).toBe(corrected);
    }
    const far = edit(plan, { kind: 'goal', date: day(79) }, day(73));
    expect(far.nearest).toEqual({ kind: 'goal', date: day(80) });
  });

  it('keeps the rules of a correction', () => {
    const plan = daniels();
    const asOf = day(77);
    // A new goal time goes into the race; a longer race is no correction.
    const time = edit(plan, { kind: 'goal', date: day(82), goalTimeSec: 2700 }, asOf);
    expect(time.plan?.goal.goalTimeSec).toBe(2700);
    expect(on(time.plan, day(82)).sessions[0]?.targetDurationSec).toBe(2700);
    const half = edit(plan, { kind: 'goal', date: day(82), distance: 'half' }, asOf);
    expect(half.reason).toContain('leave at least 14 days');
    expect(half.nearest).toBeNull();
    // A race still far enough away is not corrected but re-planned, and never offered later.
    const far = edit(plan, { kind: 'goal', date: day(75) }, day(66));
    expect(far.reason).toContain('leave at least 10 days');
    expect(far.nearest).toEqual({ kind: 'goal', date: day(76) });
    // No race on a day off the athlete asked for.
    const off = edit(plan, { kind: 'time_off', from: day(81), to: day(82) }, asOf);
    const onto = edit(off.plan as TrainingPlan, { kind: 'goal', date: day(82) }, asOf);
    expect(onto.reason).toBe('Sat 23 May is a rest day or an easy day for now.');
    expect(onto.nearest).toEqual({ kind: 'goal', date: day(80) });
  });

  it('refuses a date that has passed and a change that is none', () => {
    const plan = daniels();
    expect(edit(plan, { kind: 'goal', date: day(3) }, day(10)).reason).toBe(
      'The race needs a date after today.',
    );
    expect(edit(plan, { kind: 'goal', distance: '10k' }, day(10)).reason).toBe(
      'Nothing would change.',
    );
  });
});

describe('tune-up races', () => {
  const plan = daniels();
  const asOf = day(16);
  const added = edit(plan, { kind: 'add_tune_up', date: day(41), distanceM: 5000 }, asOf);

  it('is not the race week of the season strip', () => {
    expect(added.status).not.toBe('refused');
    const before = seasonStrip(plan, undefined, asOf);
    const after = seasonStrip(added.plan as TrainingPlan, undefined, asOf);
    expect(after.raceWeek).toBe(before.raceWeek);
  });

  it('counts as a checkpoint: a faster result raises the training level', () => {
    const e = evaluateCheckpoint(
      added.plan as TrainingPlan,
      null,
      resolveCurrentVdot({
        asOf: day(43),
        races: [
          {
            activityId: 'r',
            date: day(41),
            distance: 5000,
            movingTime: 1140,
            vdot: 53,
            isRace: true,
          },
        ],
        profile: { vdot: 50, updatedAt: addDays(START, -1) },
      }),
      day(43),
    );
    expect(e).toMatchObject({ action: 'raise', source: 'race', sourceRef: 'r' });
    expect(e.to).toBeGreaterThan(50);
  });

  it('refuses a race longer than the goal or too close to it, with a way out', () => {
    const long = edit(plan, { kind: 'add_tune_up', date: day(41), distanceM: 21097 }, asOf);
    expect(long.reason).toBe('A tune-up race is no longer than your goal race.');
    expect(long.nearest).toEqual({ kind: 'add_tune_up', date: day(41), distanceM: 10000 });
    const close = edit(plan, { kind: 'add_tune_up', date: day(81), distanceM: 5000 }, asOf);
    expect(close.nearest).toEqual({ kind: 'add_tune_up', date: day(76), distanceM: 5000 });
  });

  it('refuses a second race in the last three weeks and says why', () => {
    // The race is on day 83, so its last three weeks start on day 62.
    const first = (n: number) =>
      edit(plan, { kind: 'add_tune_up', date: day(n), distanceM: 5000 }, asOf).plan as TrainingPlan;
    const second = (p: TrainingPlan) =>
      edit(p, { kind: 'add_tune_up', date: day(74), distanceM: 5000 }, asOf);
    expect(second(first(62))).toMatchObject({
      status: 'refused',
      reason: 'One race in the last three weeks before your goal race is enough.',
      plan: null,
    });
    // One day earlier it is outside them.
    expect(second(first(61)).reason ?? '').not.toContain('One race in the last three weeks');
  });
});

describe('moving a tune-up race', () => {
  const plan = daniels();
  const asOf = day(16);
  const added = edit(
    plan,
    { kind: 'add_tune_up', date: day(41), distanceM: 5000, name: 'Park' },
    asOf,
  ).plan as TrainingPlan;
  const move = (to: number, from = 41) =>
    edit(added, { kind: 'move_tune_up', from: day(from), to: day(to) }, asOf);

  it('is one revision that keeps the race and the past', () => {
    const r = move(48);
    expect(r.status).not.toBe('refused');
    expect(r.summary).toBe(`Move the 5 km race from Sun 12 Apr to Sun 19 Apr`);
    expect(r.plan?.revision).toBe((added.revision as number) + 1);
    expect(r.plan?.tuneUps).toEqual([{ date: day(48), distanceM: 5000, name: 'Park' }]);
    expect(on(r.plan, day(48)).sessions.map((s) => s.type)).toEqual(['race']);
    expect(on(r.plan, day(41)).sessions.some((s) => s.type === 'race')).toBe(false);
    for (let n = 0; n < 16; n++) {
      expect(JSON.stringify(on(r.plan, day(n)))).toBe(JSON.stringify(on(added, day(n))));
    }
  });

  it('keeps the rules of a new one, and offers the nearest date', () => {
    expect(move(81).reason).toContain('too close to your race');
    expect(move(81).nearest).toEqual({ kind: 'move_tune_up', from: day(41), to: day(76) });
    expect(move(41).reason).toBe('That is the same day.');
    expect(move(48, 40).reason).toBe('There is no race that day.');
    expect(move(10).reason).toBe('A race needs a date after today.');
    // It does not count against itself in the last three weeks.
    const late = edit(plan, { kind: 'add_tune_up', date: day(64), distanceM: 5000 }, asOf);
    const later = edit(
      late.plan as TrainingPlan,
      { kind: 'move_tune_up', from: day(64), to: day(69) },
      asOf,
    );
    expect(later.status).not.toBe('refused');
  });

  it('removing it leaves the past byte for byte', () => {
    const off = edit(added, { kind: 'remove_tune_up', date: day(41) }, asOf).plan;
    for (let n = 0; n < 16; n++) {
      expect(JSON.stringify(on(off, day(n)))).toBe(JSON.stringify(on(added, day(n))));
    }
  });
});

describe('pain', () => {
  const opts = { asOf: START, profile: PROFILE, runs: [] };
  it('halts on a red flag in the note, whatever the severity', () => {
    const r = painCheckIn(
      daniels(),
      null,
      { area: 'other', severity: 'mild', changesStride: false, note: 'chest pain on the hill' },
      opts,
    );
    expect(r.level).toBe('halt');
    expect(r.plan).toBeNull();
    expect(r.runToday).toBe(false);
  });

  it('stages the return: rest, half, three quarters, then easy', () => {
    expect(painHolds('stop', START).map((h) => [h.from, h.to, h.kind, h.share])).toEqual([
      [START, day(6), 'rest', undefined],
      [day(7), day(9), 'easy', 0.5],
      [day(10), day(12), 'easy', 0.75],
      [day(13), day(14), 'easy', undefined],
    ]);
  });

  it('does not bring running back sooner when the pain is gone', () => {
    const first = painCheckIn(
      daniels(),
      null,
      { area: 'knee', severity: 'severe', changesStride: true },
      opts,
    );
    const clear = painCheckIn(
      first.plan as TrainingPlan,
      null,
      { area: 'knee', severity: 'none', changesStride: false },
      { ...opts, asOf: day(2) },
    );
    expect(clear.level).toBe('clear');
    expect(clear.runToday).toBe(false);
    expect(clear.plan).toBeNull();
  });

  it('a milder answer does not end the rest of a severe one', () => {
    const knee = { area: 'knee', changesStride: false } as const;
    const severe = painCheckIn(daniels(), null, { ...knee, severity: 'severe' }, opts);
    for (const severity of ['mild', 'moderate'] as const) {
      const next = painCheckIn(
        severe.plan as TrainingPlan,
        null,
        { ...knee, severity },
        { ...opts, asOf: day(1) },
      );
      expect(next.runToday).toBe(false);
      expect(next.messages[0]).toBe(
        'Your plan still rests until Sun 8 Mar, then comes back in stages. Start them only when walking does not hurt.',
      );
      expect(next.messages.join(' ')).not.toMatch(/Keep it easy|today and tomorrow/);
      expect(next.recheckOn).toBe(day(7));
      expect(holdOn(next.plan?.holds, day(1))?.kind).toBe('rest');
    }
    // Once the rest is over, mild pain eases as always.
    const later = painCheckIn(
      severe.plan as TrainingPlan,
      null,
      { ...knee, severity: 'mild' },
      { ...opts, asOf: day(7) },
    );
    expect(later.runToday).toBe(true);
    expect(later.messages[0]).toContain('Keep it easy');
  });

  it('an easy hold without a share does not hide a shorter one', () => {
    const off = { from: day(0), to: day(6), kind: 'light', share: 0.8, cause: 'time_off' } as const;
    const pain = { from: day(3), to: day(9), kind: 'easy', cause: 'pain' } as const;
    const rest = { from: day(5), to: day(5), kind: 'rest', cause: 'pain' } as const;
    for (const holds of [
      [off, pain, rest],
      [rest, pain, off],
    ]) {
      expect(holdOn(holds, day(1))).toEqual(off);
      expect(holdOn(holds, day(3))).toEqual({ ...pain, share: 0.8 });
      expect(holdOn(holds, day(5))).toEqual(rest);
      expect(holdOn(holds, day(8))).toEqual(pain);
    }
    expect(holdOn([off], day(8))).toBeNull();
  });

  it('does not cut the same day twice', () => {
    const report = { area: 'calf', severity: 'mild', changesStride: false } as const;
    const once = painCheckIn(daniels(), null, report, opts);
    const twice = painCheckIn(once.plan as TrainingPlan, null, report, opts);
    expect(twice.changes).toEqual([]);
  });
});
