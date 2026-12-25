/**
 * Held days stay held (#1142). An illness rests or eases days, and so does a
 * return from a break; low readiness on an earlier day of the week may never
 * move a hard session onto them. Twin of HeldDaysTest.kt.
 */
import type { Readiness, TrainingPlan, WorkoutSuggestion } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { heldAfterGap } from '../src/coach/disruptions';
import {
  adaptForGap,
  adaptPlanForToday,
  applyReadinessToPlan,
  detectGap,
  gapReturnDays,
  isQualitySession,
  neverAddsLoad,
  planDayDate,
} from '../src/coach/index';
import { addDays } from '../src/science/index';
import { handPlan, live, PROFILE, START } from './disruptions.fixtures';

const LOW: Readiness = { score: 40, level: 'low', reasons: [], insufficientData: false };
const WEEKS = ['RQEEERL', 'REQEEEL', 'RQEEQEL', 'REEQEEL', 'EQEEERL'];

const byDate = (p: TrainingPlan) =>
  new Map(p.weeks.flatMap((w) => w.days.map((d) => [planDayDate(p, w, d), d.sessions] as const)));
const hard = (ss: WorkoutSuggestion[] | undefined) => (ss ?? []).some(isQualitySession);

/** Every day of week 2, for each break length, with some and with all earlier days of the week low. */
function sweep(
  notes: (string | undefined)[],
  breaks: number[],
  check: (c: {
    label: string;
    asOf: string;
    note: string | undefined;
    out: ReturnType<typeof adaptPlanForToday>;
    days: Map<string, WorkoutSuggestion[]>;
    /** The plan after the break step alone. */
    afterBreak: Map<string, WorkoutSuggestion[]>;
  }) => void,
) {
  for (const w of WEEKS) {
    const plan = handPlan([w, w, w, w, w, 'REEEERX']);
    for (let a = 7; a < 14; a++) {
      const asOf = addDays(START, a);
      const all = (1 << ((a % 7) + 1)) - 1;
      for (const missed of breaks) {
        const lived = live(plan, 40, asOf, missed);
        const opts = {
          asOf,
          profile: PROFILE,
          runs: lived.runs,
          currentVdot: { vdot: 50, source: 'race' as const },
        };
        const gap = detectGap(lived.progress, lived.dailyLoads, asOf);
        const g = adaptForGap(plan, lived.progress, gap, opts);
        for (const mask of new Set([2, 3, 6, all].map((m) => m & all))) {
          const low = [...Array(7).keys()].filter((i) => mask & (1 << i));
          for (const note of notes) {
            const out = adaptPlanForToday({
              ...opts,
              plan,
              progress: lived.progress,
              dailyLoads: lived.dailyLoads,
              readiness: Object.fromEntries(low.map((i) => [addDays(asOf, -i), LOW])),
              ...(note ? { note } : {}),
            });
            const label = JSON.stringify({ w, asOf, missed, low, note });
            const adapted = out.plan as TrainingPlan;
            expect(neverAddsLoad(plan, adapted, lived.progress, asOf), label).toBe(true);
            check({
              label,
              asOf,
              note,
              out,
              days: byDate(adapted),
              afterBreak: byDate(g.plan as TrainingPlan),
            });
          }
        }
      }
    }
  }
}

describe('held days stay held', () => {
  it('no hard session lands on a day an illness rests or eases', { timeout: 60_000 }, () => {
    let cases = 0;
    sweep(['fever', 'head cold'], [0, 1, 2, 4, 8], ({ label, asOf, days }) => {
      cases++;
      for (const k of [0, 1]) expect(hard(days.get(addDays(asOf, k))), label).toBe(false);
    });
    expect(cases).toBeGreaterThan(1000);
  });

  it('an injury note leaves no run today, whatever the other rules moved', {
    timeout: 60_000,
  }, () => {
    sweep(['sharp knee pain, injured'], [0, 1, 4, 8], ({ label, asOf, days }) => {
      expect(
        days.get(asOf)?.map((s) => s.type),
        label,
      ).toEqual(['rest']);
    });
  });

  it('nor on the easy days of a return from a break', { timeout: 60_000 }, () => {
    let heldDays = 0;
    sweep([undefined], [3, 4, 5, 8, 14], ({ label, asOf, out, days, afterBreak }) => {
      const held = heldAfterGap(out.gap);
      expect(held, label).not.toBeNull();
      for (const [date, sessions] of days) {
        if (!held || date < asOf || date < held.from || date > held.to) continue;
        heldDays++;
        expect(hard(sessions) && !hard(afterBreak.get(date)), `${date} ${label}`).toBe(false);
      }
    });
    expect(heldDays).toBeGreaterThan(500);
  });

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
    expect(heldAfterGap(gap(4, 'resume'))).toEqual({ from: '2026-03-11', to: '2026-03-12' });
    expect(heldAfterGap(gap(9, 'return_short'))).toEqual({
      from: '2026-03-11',
      to: addDays('2026-03-10', gapReturnDays(9)),
    });
  });

  it('a deferred session goes past the held days when it fits, else it is dropped', () => {
    const plan = handPlan(['RQEEEEL', 'RQEEEEL', 'REEEERX']);
    const asOf = '2026-03-10';
    const hardDays = (held: { from: string; to: string }[]) => {
      const r = applyReadinessToPlan(plan, live(plan, 40, asOf, 0).progress, {
        asOf,
        readiness: { [asOf]: LOW },
        held,
      });
      const days = [...byDate(r.plan as TrainingPlan)];
      return days.filter(([d, s]) => d.startsWith('2026-03-1') && hard(s)).map(([d]) => d);
    };
    expect(hardDays([])).toEqual(['2026-03-11']);
    expect(hardDays([{ from: '2026-03-11', to: '2026-03-11' }])).toEqual(['2026-03-12']);
    expect(hardDays([{ from: '2026-03-11', to: '2026-03-12' }])).toEqual([]);
  });
});
