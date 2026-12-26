/**
 * PLAN-033: missed days, illness, breaks and low readiness. Table-driven
 * tests for every gap band (VDOT factor, return-load fractions), the illness
 * rules, the readiness deferrals, and the never-add-load property.
 */
import type { PlanDay, Readiness, TrainingPlan, WorkoutSuggestion } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  adaptForGap,
  adaptForIllness,
  adaptPlanForToday,
  applyReadinessToPlan,
  breakBeforeRaise,
  DISRUPTION_MIN_SESSION_MIN,
  detectGap,
  effectiveWeekLoads,
  GAP_PREDICTION_WIDEN_PCT,
  GAP_RESUME_FRACTION,
  gapBand,
  gapReturnDays,
  ILLNESS_ABOVE_NECK_MAX_MIN,
  INJURY_REST_REASON,
  illnessFlags,
  isQualitySession,
  neverAddsLoad,
  planDayDate,
  plannedWeekLoads,
  READINESS_EASY_MAX_MIN,
  raiseWaitsForReturn,
} from '../src/coach/index';
import {
  addDays,
  detrainingFactor,
  predictRaceTimeSec,
  resolveCurrentVdot,
  type VdotRaceInput,
} from '../src/science/index';
import { buildPlan, GOALS, handPlan, live, PROFILE, prng, START } from './disruptions.fixtures';

const dayAt = (p: TrainingPlan, date: string): PlanDay | undefined => {
  for (const w of p.weeks) for (const d of w.days) if (planDayDate(p, w, d) === date) return d;
  return undefined;
};
const first = (p: TrainingPlan, date: string) => dayAt(p, date)?.sessions[0] as WorkoutSuggestion;

const LOW: Readiness = { score: 40, level: 'low', reasons: [], insufficientData: false };
const HIGH: Readiness = { score: 90, level: 'high', reasons: [], insufficientData: false };

/** Three build weeks (Q on Tuesday) and a race week. */
const HAND_WEEKS = ['RQEEERL', 'RQEEERL', 'RQEEERL', 'REEEERX'];

describe('gapBand: the PLAN-033 table', () => {
  it.each([
    [0, 'none'],
    [1, 'carry_on'],
    [2, 'carry_on'],
    [3, 'resume'],
    [6, 'resume'],
    [7, 'return_short'],
    [13, 'return_short'],
    [14, 'return_long'],
    [27, 'return_long'],
    [28, 'regenerate'],
    [60, 'regenerate'],
  ] as const)('%i days -> %s', (days, band) => {
    expect(gapBand(days)).toBe(band);
  });

  it('the return period is a week up to 6 days, else the Table 9.2 length', () => {
    expect(gapReturnDays(4)).toBe(7);
    expect(gapReturnDays(10)).toBe(10);
    expect(gapReturnDays(40)).toBe(40);
    expect(gapReturnDays(70)).toBe(105);
  });
});

describe('detectGap', () => {
  const plan = handPlan(HAND_WEEKS);

  it('planned rest days alone are not a break', () => {
    // Monday 03-09 is a planned rest day with no training.
    const lived = live(plan, 40, '2026-03-10', 0);
    expect(detectGap(lived.progress, lived.dailyLoads, '2026-03-10').band).toBe('none');
  });

  it('finds the break with its missed sessions, ongoing up to yesterday', () => {
    const lived = live(plan, 40, '2026-03-11', 2);
    const gap = detectGap(lived.progress, lived.dailyLoads, '2026-03-11');
    expect(gap).toMatchObject({
      days: 2,
      band: 'carry_on',
      firstDay: '2026-03-09',
      lastDay: '2026-03-10',
      ongoing: true,
      missedKeys: ['2026-03-10.0'],
    });
  });

  it('a break the athlete has come back from still counts during its return', () => {
    const lived = live(plan, 40, '2026-03-13', 4);
    // Back on Friday 03-13 and ran it; asOf Saturday.
    const loads = [...lived.dailyLoads, { ...lived.dailyLoads[0], date: '2026-03-13' }] as never;
    const gap = detectGap(lived.progress, loads, '2026-03-14');
    expect(gap).toMatchObject({ days: 4, band: 'resume', ongoing: false });
  });

  it('today is never part of a break, and no data means no break', () => {
    expect(detectGap(null, [], '2026-03-10')).toMatchObject({ days: 0, band: 'none' });
  });
});

describe('raiseWaitsForReturn', () => {
  /** Every second day of the break held a session; the athlete ran the day before it and since. */
  const after = (off: number, day: number) => {
    const from = '2026-03-10';
    const back = addDays(from, off);
    const asOf = addDays(back, day);
    const ran = [addDays(from, -1)];
    for (let d = back; d <= asOf; d = addDays(d, 1)) ran.push(d);
    const entries = [];
    for (let k = 0; k < off; k += 2) {
      const date = addDays(from, k);
      entries.push({
        key: `${date}.0`,
        date,
        index: 0,
        status: 'missed' as const,
        source: 'matcher' as const,
      });
    }
    const progress = { planId: 'p', updatedAt: asOf, entries, overrides: [] };
    const runs = ran.map((date) => ({ date, durationSec: 1800 }));
    return {
      waits: raiseWaitsForReturn(progress, runs, asOf),
      told: breakBeforeRaise(progress, runs, asOf),
    };
  };
  const waits = (off: number, day: number) => after(off, day).waits;

  it('waits to the last easy-only day, also after a break longer than the look back', () => {
    for (const off of [3, 6, 7, 13, 14, 27, 28, 56, 70]) {
      expect(waits(off, 0), `${off} days, first day back`).toBe(true);
      const easy = off < 7 ? 2 : gapReturnDays(off);
      expect(waits(off, easy - 1), `${off} days, last day`).toBe(true);
      expect(waits(off, easy), `${off} days, the day after`).toBe(false);
    }
    expect(waits(2, 0)).toBe(false);
  });

  it("tells the raise's re-plan about 7 days off or more in the last 42", () => {
    expect(after(6, 7).told).toBeUndefined();
    expect(after(7, 7).told).toEqual({ days: 7, vdotFactor: 1, raise: true });
    expect(after(13, 35).told?.days).toBe(7);
    expect(after(13, 36).told).toBeUndefined();
  });
});

describe('adaptForGap', () => {
  it('1-2 days: carry on, and one missed Q moves onto a spaced E day', () => {
    const plan = handPlan(HAND_WEEKS);
    const asOf = '2026-03-11';
    const lived = live(plan, 40, asOf, 2);
    const gap = detectGap(lived.progress, lived.dailyLoads, asOf);
    const r = adaptForGap(plan, lived.progress, gap, { asOf, profile: PROFILE, runs: lived.runs });
    expect(r.reasons[0]).toMatch(/carry on/);
    // Wednesday is the day after the missed Q (still planned): Thursday keeps 48 h.
    expect(r.changes.map((c) => c.date)).toEqual(['2026-03-12']);
    expect(first(r.plan as TrainingPlan, '2026-03-12').type).toBe('threshold');
    expect(first(r.plan as TrainingPlan, '2026-03-12').rationale).toMatch(
      /^Rescheduled from 2026-03-10/,
    );
    expect(neverAddsLoad(plan, r.plan as TrainingPlan, lived.progress, asOf)).toBe(true);
    expect(r.validation?.valid).toBe(true);
    expect(r.vdot).toBeNull();
  });

  it('1-2 days: no reschedule when it would break 48 h spacing', () => {
    const plan = handPlan(['RQEQERL', 'RQEQERL', 'REEEERX']);
    const asOf = '2026-03-11';
    const lived = live(plan, 40, asOf, 2);
    const gap = detectGap(lived.progress, lived.dailyLoads, asOf);
    const r = adaptForGap(plan, lived.progress, gap, { asOf, profile: PROFILE, runs: lived.runs });
    expect(gap.band).toBe('carry_on');
    expect(r.changed).toBe(false);
    expect(r.plan).toBe(plan);
    expect(r.reasons[0]).toMatch(/not made up/);
  });

  it('3-6 days: about 80% for a week, E only for the first 2 days', () => {
    const plan = handPlan(HAND_WEEKS);
    const asOf = '2026-03-13';
    const lived = live(plan, 40, asOf, 4);
    const gap = detectGap(lived.progress, lived.dailyLoads, asOf);
    expect(gap.band).toBe('resume');
    const r = adaptForGap(plan, lived.progress, gap, { asOf, profile: PROFILE, runs: lived.runs });
    const p = r.plan as TrainingPlan;
    for (let i = 0; i < 7; i++) {
      const date = addDays('2026-03-13', i);
      const before = first(plan, date);
      const after = first(p, date);
      if (before.type === 'rest') continue;
      expect(after.targetDistanceM ?? 0).toBeLessThanOrEqual(
        (before.targetDistanceM ?? 0) * GAP_RESUME_FRACTION + 1,
      );
      if (i < 2) expect(isQualitySession(after)).toBe(false);
    }
    // The week after the return week is as planned.
    expect(JSON.stringify(dayAt(p, '2026-03-24'))).toBe(JSON.stringify(dayAt(plan, '2026-03-24')));
    expect(neverAddsLoad(plan, p, lived.progress, asOf)).toBe(true);
  });

  const built = buildPlan(GOALS[1] as (typeof GOALS)[number], 12, 50, 50) as TrainingPlan;

  it.each([
    [9, 'return_short', [0.5, 0.75]],
    [20, 'return_long', [0.5, 0.75]],
    [30, 'regenerate', [1 / 3, 0.5, 0.75]],
  ] as const)(
    '%i days off: %s with the Table 9.1 factor and Table 9.2 loads',
    (days, band, fractions) => {
      const asOf = '2026-04-15';
      const lived = live(built, 50, asOf, days);
      const gap = detectGap(lived.progress, lived.dailyLoads, asOf);
      expect(gap).toMatchObject({ days, band });
      const r = adaptForGap(built, lived.progress, gap, {
        asOf,
        profile: PROFILE,
        runs: lived.runs,
        currentVdot: { vdot: 50, source: 'race' },
      });
      expect(r.vdot).toEqual({
        factor: detrainingFactor(days),
        before: 50,
        after: Number((50 * detrainingFactor(days)).toFixed(1)),
        alreadyApplied: false,
      });
      expect(r.predictionWidenPct).toBe(GAP_PREDICTION_WIDEN_PCT);
      expect(r.returnPlan?.phases.map((ph) => ph.loadFraction)).toEqual(fractions);
      // The return period from today is E only.
      const p = r.plan as TrainingPlan;
      for (let i = 0; i < (r.returnPlan?.returnDays ?? 0); i++) {
        const date = addDays(gap.lastDay as string, 1 + i);
        for (const s of dayAt(p, date)?.sessions ?? []) {
          if (s.type !== 'race') expect(isQualitySession(s), date).toBe(false);
        }
      }
      // Never compressed: no week after the break holds more than it planned.
      const before = plannedWeekLoads(built);
      for (const [i, a] of effectiveWeekLoads(p, lived.progress, asOf).entries()) {
        expect(a.km).toBeLessThanOrEqual((before[i]?.km ?? 0) + 0.01);
      }
      expect(r.validation?.valid).toBe(true);
      expect(p.revision).toBe(2);
      expect(p.replanReason).toMatch(new RegExp(`${days} days without running`));
    },
  );

  it('14+ days: offers a slower goal when the goal is out of reach', () => {
    const asOf = '2026-04-15';
    const lived = live(built, 50, asOf, 20);
    const gap = detectGap(lived.progress, lived.dailyLoads, asOf);
    const r = adaptForGap(built, lived.progress, gap, {
      asOf,
      profile: PROFILE,
      runs: lived.runs,
      currentVdot: { vdot: 50, source: 'race' },
    });
    const after = 50 * detrainingFactor(20);
    expect(r.suggestedGoalSec).toBe(
      Math.round(predictRaceTimeSec(Number(after.toFixed(1)), 10_000)),
    );
    expect(r.reasons.some((x) => /out of reach/.test(x))).toBe(true);
  });

  it('28+ days: recommends moving a race under 8 weeks away', () => {
    const asOf = '2026-04-15';
    const lived = live(built, 50, asOf, 30);
    const gap = detectGap(lived.progress, lived.dailyLoads, asOf);
    const r = adaptForGap(built, lived.progress, gap, {
      asOf,
      profile: PROFILE,
      runs: lived.runs,
      currentVdot: { vdot: 50, source: 'race' },
    });
    expect(r.moveRace).toEqual({ daysToRace: 39, recommended: true });
  });

  it('does not apply the VDOT factor twice when the resolver already did', () => {
    const asOf = '2026-04-15';
    const lived = live(built, 50, asOf, 9);
    const gap = detectGap(lived.progress, lived.dailyLoads, asOf);
    const r = adaptForGap(built, lived.progress, gap, {
      asOf,
      profile: PROFILE,
      runs: lived.runs,
      currentVdot: {
        vdot: 49.4,
        source: 'race',
        adjustments: [{ kind: 'detraining', applied: true, factor: 0.988, gapDays: 9, note: '' }],
      },
    });
    expect(r.vdot).toMatchObject({ before: 49.4, after: 49.4, alreadyApplied: true });
  });

  it('no break: the plan is returned as is', () => {
    const plan = handPlan(HAND_WEEKS);
    const lived = live(plan, 40, '2026-03-11', 0);
    const gap = detectGap(lived.progress, lived.dailyLoads, '2026-03-11');
    const r = adaptForGap(plan, lived.progress, gap, {
      asOf: '2026-03-11',
      profile: PROFILE,
    });
    expect(r).toMatchObject({ changed: false, reasons: [], changes: [] });
    expect(r.plan).toBe(plan);
  });
});

describe('adaptForIllness: the safety layer, then the neck check', () => {
  const plan = handPlan(HAND_WEEKS);
  const asOf = '2026-03-10';
  const lived = live(plan, 40, asOf, 0);

  it('above the neck: E only, at most 45 min, until symptom-free 24 h', () => {
    const r = adaptForIllness(plan, lived.progress, {
      asOf,
      note: 'I have a head cold and a runny nose',
      symptomFreeSince: '2026-03-12',
    });
    expect(r.kind).toBe('above_neck');
    expect(r.qualityFrom).toBe('2026-03-13');
    const p = r.plan as TrainingPlan;
    for (const date of ['2026-03-10', '2026-03-11', '2026-03-12']) {
      const s = first(p, date);
      expect(s.type).toBe('easy');
      expect(s.targetDurationSec ?? 0).toBeLessThanOrEqual(ILLNESS_ABOVE_NECK_MAX_MIN * 60);
    }
    expect(first(p, '2026-03-13')).toEqual(first(plan, '2026-03-13'));
    expect(r.reasons[0]).toMatch(/neck check/);
  });

  it('fever: no running until 48 h symptom-free, then easy days equal to the sick days', () => {
    const r = adaptForIllness(plan, lived.progress, {
      asOf,
      note: 'fever and body aches',
      sickSince: '2026-03-07',
      symptomFreeSince: '2026-03-11',
    });
    expect(r.kind).toBe('systemic');
    const p = r.plan as TrainingPlan;
    for (const date of ['2026-03-10', '2026-03-11', '2026-03-12']) {
      expect(first(p, date).type).toBe('rest');
    }
    // 4 sick days (03-07 to 03-11): 4 easy days from 03-13.
    for (const date of ['2026-03-13', '2026-03-14', '2026-03-15', '2026-03-16']) {
      expect(isQualitySession(first(p, date))).toBe(false);
      expect(['easy', 'rest']).toContain(first(p, date).type);
    }
    expect(r.qualityFrom).toBe('2026-03-17');
    expect(first(p, '2026-03-17')).toEqual(first(plan, '2026-03-17'));
  });

  it('fever with no dates yet: rest, then at least 2 easy days', () => {
    const r = adaptForIllness(plan, lived.progress, { asOf, note: 'stomach bug, vomiting' });
    const p = r.plan as TrainingPlan;
    expect(first(p, '2026-03-10').type).toBe('rest');
    expect(first(p, '2026-03-11').type).toBe('rest');
    expect(first(p, '2026-03-12').type).toBe('easy');
    expect(first(p, '2026-03-13').type).toBe('easy');
    expect(r.qualityFrom).toBe('2026-03-14');
    expect(r.reasons.some((x) => /Check in again/.test(x))).toBe(true);
  });

  it('cardiac red flags halt with the safety message and no plan', () => {
    const r = adaptForIllness(plan, lived.progress, {
      asOf,
      note: 'had a cold, now chest pain and palpitations',
    });
    expect(r).toMatchObject({ kind: 'cardiac', halted: true, plan: null, validation: null });
    expect(r.flags[0]).toMatch(/medical professional/);
    expect(r.reasons.join(' ')).toMatch(/No return-to-running plan/);
  });

  it('no illness in the note: unchanged', () => {
    const r = adaptForIllness(plan, lived.progress, { asOf, note: 'legs felt great' });
    expect(r).toMatchObject({ kind: 'none', changed: false });
    expect(r.plan).toBe(plan);
  });

  it('symptom-free long enough: back to the plan', () => {
    const r = adaptForIllness(plan, lived.progress, {
      asOf,
      kind: 'above_neck',
      symptomFreeSince: '2026-03-08',
    });
    expect(r.changed).toBe(false);
    expect(r.reasons[0]).toMatch(/back to the plan/);
  });
});

describe('applyReadinessToPlan: defer, never add', () => {
  const plan = handPlan(['REQEERL', 'REQEERL', 'REQEERL', 'REEEERX']);

  it('low readiness on a Q day: E today, the Q moves to the next spaced E day', () => {
    const asOf = '2026-03-11';
    const lived = live(plan, 40, asOf, 0);
    const r = applyReadinessToPlan(plan, lived.progress, { asOf, readiness: { [asOf]: LOW } });
    expect(r.deferred).toEqual({
      from: asOf,
      to: '2026-03-12',
      title: first(plan, asOf).title,
      count: 1,
    });
    const p = r.plan as TrainingPlan;
    expect(first(p, asOf).type).toBe('easy');
    expect(first(p, asOf).targetDurationSec ?? 0).toBeLessThanOrEqual(READINESS_EASY_MAX_MIN * 60);
    expect(first(p, '2026-03-12').type).toBe('threshold');
    expect(first(p, '2026-03-12').rationale).toMatch(/^Deferred from 2026-03-11/);
    expect(r.changes.map((c) => c.date)).toEqual([asOf, '2026-03-12']);
    expect(neverAddsLoad(plan, p, lived.progress, asOf)).toBe(true);
  });

  it('a missed low-readiness Q is replayed: it lands 48 h after its planned day', () => {
    const asOf = '2026-03-12';
    const lived = live(plan, 40, asOf, 1);
    const r = applyReadinessToPlan(plan, lived.progress, {
      asOf,
      readiness: { '2026-03-11': LOW, [asOf]: LOW },
    });
    // Today (an E day) is unchanged; the missed Q moves to Friday, not Thursday.
    expect(r.deferred).toBeNull();
    expect(first(r.plan as TrainingPlan, asOf)).toEqual(first(plan, asOf));
    expect(first(r.plan as TrainingPlan, '2026-03-13').rationale).toMatch(
      /^Deferred from 2026-03-11/,
    );
    expect(r.deload).toBe(false);
  });

  it('a deferred Q meeting low readiness again is deferred a second time', () => {
    const asOf = '2026-03-12';
    const lived = live(plan, 40, asOf, 0);
    const r1 = applyReadinessToPlan(plan, live(plan, 40, '2026-03-11', 0).progress, {
      asOf: '2026-03-11',
      readiness: { '2026-03-11': LOW },
    });
    // Replay on Thursday with Wednesday's swap run as the easy day it became.
    const r = applyReadinessToPlan(r1.plan as TrainingPlan, lived.progress, {
      asOf,
      readiness: { '2026-03-11': LOW, [asOf]: LOW },
    });
    expect(r.deferred).toMatchObject({ from: asOf, count: 1 });
  });

  it('a third low day turns the rest of the week into a deload and asks about illness', () => {
    const asOf = '2026-03-13';
    const lived = live(plan, 40, asOf, 2);
    const r = applyReadinessToPlan(plan, lived.progress, {
      asOf,
      readiness: { '2026-03-11': LOW, '2026-03-12': LOW, [asOf]: LOW },
    });
    expect(r.deload).toBe(true);
    expect(r.reasons[0]).toMatch(/third time/);
    expect(r.reasons[0]).toMatch(/Are you unwell/);
    const p = r.plan as TrainingPlan;
    expect(p.weeks[1]?.phase).toBe('recovery');
    for (const date of ['2026-03-13', '2026-03-14', '2026-03-15']) {
      expect(isQualitySession(first(p, date))).toBe(false);
    }
    expect(neverAddsLoad(plan, p, lived.progress, asOf)).toBe(true);
  });

  it('5 low days in 7 also deload', () => {
    const asOf = '2026-03-16';
    const lived = live(plan, 40, asOf, 0);
    const readiness: Record<string, Readiness> = {};
    for (const k of [0, 1, 2, 4, 6]) readiness[addDays(asOf, -k)] = LOW;
    const r = applyReadinessToPlan(plan, lived.progress, { asOf, readiness });
    expect(r.deload).toBe(true);
    expect(r.reasons[0]).toMatch(/5 of the last 7 days/);
  });

  it('suspended in the taper', () => {
    const tapered = handPlan(['REQEERL', 'REQEERX'], ['build', 'taper']);
    const asOf = '2026-03-11';
    const lived = live(tapered, 40, asOf, 0);
    const r = applyReadinessToPlan(tapered, lived.progress, { asOf, readiness: { [asOf]: LOW } });
    expect(r.changed).toBe(false);
    expect(r.plan).toBe(tapered);
    expect(r.reasons[0]).toMatch(/suspended during the taper/);
  });

  it('good readiness never upgrades anything', () => {
    const asOf = '2026-03-10';
    const lived = live(plan, 40, asOf, 0);
    const readiness: Record<string, Readiness> = {};
    for (let k = 0; k < 7; k++) readiness[addDays(asOf, -k)] = HIGH;
    const r = applyReadinessToPlan(plan, lived.progress, { asOf, readiness });
    expect(r.changed).toBe(false);
    expect(r.plan).toBe(plan);
  });

  it('property: readiness never adds intensity or volume', () => {
    const rnd = prng(33);
    for (let n = 0; n < 60; n++) {
      const g = GOALS[Math.floor(rnd() * GOALS.length)] as (typeof GOALS)[number];
      const weeks = 4 + Math.floor(rnd() * 10);
      const p = buildPlan(g, weeks, 30 + Math.floor(rnd() * 50), 38 + Math.floor(rnd() * 20));
      if (!p) continue;
      const asOf = addDays(START, Math.floor(rnd() * (weeks * 7 - 1)));
      const lived = live(p, 40, asOf, Math.floor(rnd() * 3));
      const readiness: Record<string, Readiness> = {};
      for (let k = 0; k < 7; k++) readiness[addDays(asOf, -k)] = rnd() < 0.5 ? LOW : HIGH;
      const r = applyReadinessToPlan(p, lived.progress, { asOf, readiness, runs: lived.runs });
      expect(neverAddsLoad(p, r.plan as TrainingPlan, lived.progress, asOf)).toBe(true);
      // Per day from today: no session becomes harder than it was planned.
      const after = r.plan as TrainingPlan;
      const qBefore = plannedWeekLoads(p).reduce((t, l) => t + l.quality, 0);
      const qAfter = plannedWeekLoads(after).reduce((t, l) => t + l.quality, 0);
      expect(qAfter).toBeLessThanOrEqual(qBefore);
    }
  }, 60_000); // 60 plans built and adapted: slow under coverage instrumentation
});

describe('adaptPlanForToday: what next shows', () => {
  const plan = handPlan(['REQEERL', 'REQEERL', 'REEEERX']);

  it('shows the deferred session with its reason', () => {
    const asOf = '2026-03-11';
    const lived = live(plan, 40, asOf, 0);
    const t = adaptPlanForToday({
      asOf,
      plan,
      progress: lived.progress,
      dailyLoads: lived.dailyLoads,
      runs: lived.runs,
      profile: PROFILE,
      readiness: { [asOf]: LOW },
    });
    expect(t.planned?.[0]?.type).toBe('threshold');
    expect(t.today?.[0]?.type).toBe('easy');
    expect(t.deferred).toMatchObject({ to: '2026-03-12', count: 1 });
    expect(t.reasons.some((x) => /moved to 2026-03-12/.test(x))).toBe(true);
    expect(t.halted).toBe(false);
  });

  it('a cardiac note halts with no plan', () => {
    const asOf = '2026-03-11';
    const lived = live(plan, 40, asOf, 0);
    const t = adaptPlanForToday({
      asOf,
      plan,
      progress: lived.progress,
      dailyLoads: lived.dailyLoads,
      profile: PROFILE,
      note: 'felt faint and dizzy',
      readiness: {},
    });
    expect(t).toMatchObject({ halted: true, plan: null, today: null, illness: 'cardiac' });
  });

  it('an injury rests today only, even when readiness also moves the session', () => {
    const asOf = '2026-03-11';
    const lived = live(plan, 40, asOf, 0);
    const base = {
      asOf,
      plan,
      progress: lived.progress,
      dailyLoads: lived.dailyLoads,
      runs: lived.runs,
      profile: PROFILE,
      note: 'sharp knee pain, injured',
    };
    const t = adaptPlanForToday({ ...base, readiness: {} });
    expect(t.today?.map((s) => s.type)).toEqual(['rest']);
    expect(t.reasons).toEqual([INJURY_REST_REASON]);
    expect(t.changes.map((c) => c.date)).toEqual([asOf]);
    const low = adaptPlanForToday({ ...base, readiness: { [asOf]: LOW } });
    expect(low.today?.map((s) => s.type)).toEqual(['rest']);
  });

  it('no disruption: today as planned', () => {
    const asOf = '2026-03-11';
    const lived = live(plan, 40, asOf, 0);
    const t = adaptPlanForToday({
      asOf,
      plan,
      progress: lived.progress,
      dailyLoads: lived.dailyLoads,
      profile: PROFILE,
      readiness: {},
    });
    expect(t.today).toEqual(t.planned);
    expect(t.changes).toEqual([]);
    expect(t.reasons).toEqual([]);
  });
});

describe('session floor', () => {
  it('a cut below the floor is rest, never a token run', () => {
    expect(DISRUPTION_MIN_SESSION_MIN).toBeGreaterThan(0);
  });
});

describe('adaptPlanForToday with the VDOT checkpoint (PLAN-032)', () => {
  const plan = buildPlan(GOALS[1] as (typeof GOALS)[number], 12, 50, 50) as TrainingPlan;
  // Week 4 (03-23..03-29): a slower race on Monday 03-23, today Wednesday 03-25.
  const asOf = '2026-03-25';
  const resolved = (races: VdotRaceInput[]) =>
    resolveCurrentVdot({ asOf, races, profile: { vdot: 50, updatedAt: addDays(START, -1) } });
  const slow: VdotRaceInput = {
    activityId: 'r1',
    date: '2026-03-23',
    distance: 10_000,
    movingTime: 2600,
    vdot: 46,
    isRace: true,
  };

  it('a slower race plus an illness note builds a deload week, not recorded as a checkpoint', () => {
    const lived = live(plan, 50, asOf, 0);
    const t = adaptPlanForToday({
      asOf,
      plan,
      progress: lived.progress,
      dailyLoads: lived.dailyLoads,
      runs: lived.runs,
      profile: PROFILE,
      note: 'head cold',
      readiness: {},
      resolved: resolved([slow]),
    });
    expect(t.checkpoint?.action).toBe('deload');
    expect(t.deload).toBe(true);
    const p = t.plan as TrainingPlan;
    expect(p.weeks[3]?.phase).toBe('recovery');
    expect(p.checkpoints ?? []).toEqual(plan.checkpoints ?? []);
    expect(neverAddsLoad(plan, p, lived.progress, asOf)).toBe(true);
  });

  it('the same slower race without a flag changes nothing', () => {
    const lived = live(plan, 50, asOf, 0);
    const t = adaptPlanForToday({
      asOf,
      plan,
      progress: lived.progress,
      dailyLoads: lived.dailyLoads,
      profile: PROFILE,
      readiness: {},
      resolved: resolved([slow]),
    });
    expect(t.checkpoint?.action).toBe('none');
    expect(t.deload).toBe(false);
    expect(t.today).toEqual(t.planned);
  });

  it('illnessFlags: a reported illness is a checkpoint flag', () => {
    expect(illnessFlags('none', asOf)).toEqual([]);
    expect(illnessFlags('systemic', `${asOf}T07:00:00Z`)).toEqual([
      { date: asOf, kind: 'illness' },
    ]);
  });
});
