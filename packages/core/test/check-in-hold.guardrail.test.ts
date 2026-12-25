import type { RaceGoal, TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  adaptForIllness,
  adaptPlanForToday,
  type CheckInAnswer,
  checkInHold,
  ILLNESS_ABOVE_NECK_MAX_MIN,
  isQualitySession,
  planDayDate,
  planInHold,
  recordCheckIn,
  suggestionInHold,
} from '../src/coach/index';
import { addDays, eachDay } from '../src/science/dates';
import { buildPlan, GOALS, PROFILE, START } from './disruptions.fixtures';

const DAY = '2026-12-24';
const answer = (
  symptom: CheckInAnswer['symptom'],
  answeredOn = DAY,
  since = answeredOn,
): CheckInAnswer => ({ symptom, answeredOn, since });

describe('checkInHold', () => {
  it('holds a cardiac stop until a clinician clears the runner, however long that takes', () => {
    for (const today of [DAY, addDays(DAY, 1), addDays(DAY, 400), addDays(DAY, -3)]) {
      expect(checkInHold(answer('cardiac'), today)).toMatchObject({
        phase: 'stopped',
        until: null,
        ends: 'clinician_clearance',
      });
    }
    expect(checkInHold(answer('cardiac'), DAY, true)).toBeNull();
  });

  it('holds a fever for two days of rest and two easy days', () => {
    const phases = eachDay(DAY, addDays(DAY, 4)).map(
      (d) => checkInHold(answer('systemic'), d)?.phase ?? null,
    );
    expect(phases).toEqual(['rest', 'rest', 'easy', 'easy', null]);
  });

  it('gives as many easy days as sick days after a longer fever', () => {
    const hold = checkInHold(answer('systemic', addDays(DAY, 3), DAY), addDays(DAY, 3));
    expect(hold).toMatchObject({ restUntil: addDays(DAY, 4), until: addDays(DAY, 7) });
  });

  it('holds a head cold for that day only', () => {
    expect(checkInHold(answer('above_neck'), DAY)?.phase).toBe('easy');
    expect(checkInHold(answer('above_neck'), addDays(DAY, 1))).toBeNull();
  });

  it('never ends early when the clock or the time zone moves back', () => {
    for (const s of ['systemic', 'above_neck', 'cardiac'] as const) {
      expect(checkInHold(answer(s), addDays(DAY, -1))).not.toBeNull();
    }
  });

  it('refuses a date it cannot read, so the caller can ask again', () => {
    for (const bad of ['', '24/12/2026', '2026-02-30', '2026-13-01']) {
      expect(() => checkInHold(answer('systemic', bad), DAY)).toThrow(RangeError);
      expect(() => checkInHold(answer('cardiac'), bad)).toThrow(RangeError);
      expect(() => recordCheckIn(null, 'none', bad)).toThrow(RangeError);
    }
  });

  it('agrees with the plan rules on the first day quality may return', () => {
    const plan = buildPlan(GOALS[0] as RaceGoal, 12, 40, 45) as TrainingPlan;
    for (const kind of ['systemic', 'above_neck'] as const) {
      for (const sick of [0, 1, 3, 5]) {
        const asOf = START;
        const since = kind === 'systemic' ? addDays(asOf, -sick) : asOf;
        const hold = checkInHold(answer(kind, asOf, since), asOf);
        const adapted = adaptForIllness(plan, null, {
          asOf,
          kind,
          sickSince: since,
          symptomFreeSince: asOf,
        });
        expect(addDays(hold?.until as string, 1)).toBe(adapted.qualityFrom);
      }
    }
  });
});

describe('a kept answer on later days', () => {
  it('eases today exactly as long as it holds, and never beyond', () => {
    const plan = buildPlan(GOALS[0] as RaceGoal, 12, 40, 45) as TrainingPlan;
    const kept = answer('systemic', START);
    for (const today of eachDay(START, addDays(START, 6))) {
      const hold = checkInHold(kept, today);
      const adapted = adaptPlanForToday({
        plan,
        progress: null,
        dailyLoads: [],
        profile: PROFILE,
        currentVdot: { vdot: 45, source: 'race' },
        asOf: today,
        readiness: {},
        ...(hold ? { note: 'I have a fever', sickSince: hold.since } : {}),
        ...(hold ? { symptomFreeSince: hold.answeredOn } : {}),
      });
      const allowed = hold?.phase === 'rest' ? ['rest'] : ['rest', 'easy', 'recovery', 'strides'];
      if (hold) for (const s of adapted.today ?? []) expect(allowed).toContain(s.type);
      expect(adapted.illness).toBe(hold ? 'systemic' : 'none');
    }
  });
});

describe('suggestionInHold', () => {
  const hard = {
    type: 'threshold',
    title: 'Threshold',
    description: '',
    rationale: '',
    targetDurationSec: 3600,
  } as const;
  const on = (kept: CheckInAnswer, offset: number) =>
    suggestionInHold({ ...hard }, checkInHold(kept, addDays(DAY, offset)));

  it('offers nothing on a rest day, an easy run on the easy days, and the session again after them', () => {
    const fever = answer('systemic');
    expect([1, 2, 3, 4].map((d) => on(fever, d)?.type ?? null)).toEqual([
      null,
      'easy',
      'easy',
      'threshold',
    ]);
  });

  it('never makes the run longer, and keeps a head cold within its cap', () => {
    const cold = on(answer('above_neck'), 0);
    expect(cold?.type).toBe('easy');
    expect(cold?.targetDurationSec).toBeLessThanOrEqual(ILLNESS_ABOVE_NECK_MAX_MIN * 60);
    expect(on(answer('systemic'), 2)?.targetDurationSec).toBeLessThanOrEqual(3600);
  });

  it('suggests nothing while training is stopped, not even rest', () => {
    expect(on(answer('cardiac'), 400)).toBeNull();
  });
});

describe('recordCheckIn', () => {
  it('never lets a milder answer lift a cardiac hold', () => {
    const cardiac = answer('cardiac');
    for (const milder of ['none', 'above_neck', 'systemic'] as const) {
      expect(recordCheckIn(cardiac, milder, addDays(DAY, 30))).toEqual(cardiac);
    }
  });

  it('never lets a milder answer shorten a fever hold, and forgets it once it is over', () => {
    const fever = answer('systemic');
    expect(recordCheckIn(fever, 'none', addDays(DAY, 1))).toEqual(fever);
    expect(recordCheckIn(fever, 'above_neck', addDays(DAY, 3))).toEqual(fever);
    expect(recordCheckIn(fever, 'none', addDays(DAY, 4))).toBeNull();
  });

  it('keeps the first day of a repeated answer', () => {
    expect(recordCheckIn(answer('systemic'), 'systemic', addDays(DAY, 2))).toEqual(
      answer('systemic', addDays(DAY, 2), DAY),
    );
    expect(recordCheckIn(answer('cardiac'), 'cardiac', addDays(DAY, 9))?.since).toBe(DAY);
    expect(recordCheckIn(answer('systemic'), 'systemic', addDays(DAY, 9))?.since).toBe(
      addDays(DAY, 9),
    );
  });

  it('lets a worse answer replace a milder one, and fine end a head cold', () => {
    expect(recordCheckIn(answer('above_neck'), 'systemic', DAY)?.symptom).toBe('systemic');
    expect(recordCheckIn(answer('systemic'), 'cardiac', DAY)?.symptom).toBe('cardiac');
    expect(recordCheckIn(answer('above_neck'), 'none', DAY)).toBeNull();
  });

  it('never starts a spell in the future after the clock moved back', () => {
    const back = addDays(DAY, -2);
    expect(recordCheckIn(answer('systemic'), 'systemic', back)).toEqual(answer('systemic', back));
  });
});

describe('planInHold', () => {
  const plan = buildPlan(GOALS[0] as RaceGoal, 12, 40, 45) as TrainingPlan;
  const dated = (p: TrainingPlan) =>
    p.weeks.flatMap((w) =>
      w.days.map((d) => ({ date: planDayDate(p, w, d), sessions: d.sessions })),
    );
  const race = dated(plan).find((d) => d.sessions.some((s) => s.type === 'race'))?.date as string;

  it('shows no hard session on a held day and never adds load, whatever the day of the answer', () => {
    for (const symptom of ['systemic', 'above_neck', 'cardiac'] as const) {
      for (const { date: today } of dated(plan)) {
        const hold = checkInHold(answer(symptom, today), today);
        const shown = planInHold(plan, hold, today);
        const before = dated(plan);
        for (const [i, d] of dated(shown).entries()) {
          const held = d.date >= today && (hold?.until == null || d.date <= hold.until);
          if (!held) {
            expect(d).toEqual(before[i]);
            continue;
          }
          const rest =
            symptom === 'cardiac' || (hold?.restUntil != null && d.date <= hold.restUntil);
          for (const [k, s] of d.sessions.entries()) {
            const was = before[i]?.sessions[k];
            expect(isQualitySession(s)).toBe(false);
            expect(s.type === 'race').toBe(was?.type === 'race');
            if (rest && s.type !== 'race') expect(s.type).toBe('rest');
            expect(s.targetTss ?? 0).toBeLessThanOrEqual(was?.targetTss ?? 0);
            expect(s.targetDurationSec ?? 0).toBeLessThanOrEqual(was?.targetDurationSec ?? 0);
          }
        }
      }
    }
  });

  it('keeps a race inside the hold in sight, without a target, on every phase', () => {
    const cases = [
      [answer('cardiac', addDays(race, -30)), 'Do not race while training is paused.'],
      [answer('systemic', race), 'Do not race while you are recovering.'],
      [answer('systemic', addDays(race, -2)), 'Do not race while you are recovering.'],
      [answer('above_neck', race), 'Do not race while you are recovering.'],
    ] as const;
    for (const [kept, why] of cases) {
      const shown = planInHold(plan, checkInHold(kept, race), race);
      const s = dated(shown).find((d) => d.date === race)?.sessions[0];
      expect(s).toMatchObject({ type: 'race', title: 'Race', description: why, rationale: why });
      expect(s?.targetDistanceM).toBeGreaterThan(0);
      for (const key of [
        'targetPaceSecPerKm',
        'targetDurationSec',
        'targetHrZone',
        'targetTss',
        'steps',
        'heat',
      ]) {
        expect(s).not.toHaveProperty(key);
      }
    }
  });

  it('leaves a race after the hold, and a session already run, as they are', () => {
    const hold = checkInHold(answer('systemic', addDays(race, -4)), addDays(race, -4));
    const shown = planInHold(plan, hold, addDays(race, -4));
    expect(dated(shown).at(-1)).toEqual(dated(plan).at(-1));
    const hard = dated(plan).find((d) => d.sessions.some(isQualitySession))?.date as string;
    const day = (p: TrainingPlan) => dated(p).find((d) => d.date === hard);
    const fever = checkInHold(answer('systemic', hard), hard);
    expect(day(planInHold(plan, fever, hard, [`${hard}.0`]))).toEqual(day(plan));
    expect(day(planInHold(plan, fever, hard))).not.toEqual(day(plan));
  });

  it('takes the share of a saved pain stage off the longest run, once', () => {
    const minutes = (p: TrainingPlan, date: string) =>
      dated(p)
        .find((d) => d.date === date)
        ?.sessions.map((s) => (s.targetDurationSec ?? 0) / 60) ?? [];
    for (const symptom of ['systemic', 'above_neck'] as const) {
      for (const { date } of dated(plan)) {
        const hold = checkInHold(answer(symptom, date), date);
        const last = hold?.until as string;
        for (const share of [0.5, 0.75]) {
          const holds = [{ from: date, to: last, kind: 'easy', share, cause: 'pain' }] as const;
          const saved = { ...plan, holds: [...holds] };
          const shown = planInHold(saved, hold, date);
          const alone = planInHold(plan, hold, date);
          for (const d of eachDay(date, last)) {
            for (const [i, m] of minutes(shown, d).entries()) {
              if (dated(shown).find((x) => x.date === d)?.sessions[i]?.type === 'race') continue;
              expect(m).toBeLessThanOrEqual(ILLNESS_ABOVE_NECK_MAX_MIN * share);
              expect(m).toBeLessThanOrEqual(minutes(alone, d)[i] as number);
            }
          }
          expect(planInHold(shown, hold, date)).toEqual(shown);
          const timeOff = {
            ...plan,
            holds: holds.map((h) => ({ ...h, cause: 'time_off' as const })),
          };
          expect(planInHold(timeOff, hold, date).weeks).toEqual(alone.weeks);
        }
      }
    }
  });

  it('changes nothing without a hold, and nothing more the second time', () => {
    expect(planInHold(plan, null, START)).toBe(plan);
    const hold = checkInHold(answer('systemic', START), START);
    const once = planInHold(plan, hold, START);
    expect(planInHold(once, hold, START)).toEqual(once);
  });
});
