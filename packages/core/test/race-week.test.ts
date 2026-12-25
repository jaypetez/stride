import { RaceGoal } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildDanielsPlan,
  planFuelRuns,
  planRaceMinutes,
  RACE_CHECKLIST,
  raceWeekView,
} from '../src/coach/index';

const RACE = '2026-10-25';
const plan = buildDanielsPlan({
  goal: RaceGoal.parse({ distance: 'marathon', date: RACE }),
  weeks: 16,
  startDate: '2026-07-06',
  asOf: '2026-07-01T00:00:00Z',
  planId: 'p',
  vdot: 45,
  recentWeeklyKm: 60,
}).plan;

describe('raceWeekView', () => {
  it('pulls the taper week and the race from the saved plan', () => {
    const w = raceWeekView({ raceDate: RACE, asOf: '2026-10-20', plan, edits: [] });
    expect(w.phase).toBe('race_week');
    expect(w.daysToRace).toBe(5);
    expect(w.days).toHaveLength(8);
    expect(w.days[7]?.sessions.some((s) => s.type === 'race')).toBe(true);
    expect(w.plannedKm).toBeGreaterThan(0);
    expect(w.itemCount).toBe(RACE_CHECKLIST.length);
    expect(w.days.flatMap((d) => d.items)).toHaveLength(w.itemCount);
  });

  it('keeps edits, ticks, hidden and own items', () => {
    const w = raceWeekView({
      raceDate: RACE,
      asOf: RACE,
      edits: [
        { itemId: 'travel', hidden: true },
        { itemId: 'bib', hidden: false, text: 'Expo', daysBefore: 2, doneAt: '2026-10-23' },
        { itemId: 'own', hidden: false, text: 'Lift', daysBefore: 1 },
      ],
    });
    const items = w.days.flatMap((d) => d.items);
    expect(items.some((i) => i.id === 'travel')).toBe(false);
    expect(items.find((i) => i.id === 'bib')).toMatchObject({ daysBefore: 2, done: true });
    expect(items.find((i) => i.id === 'own')).toMatchObject({ category: 'own', overdue: true });
    expect(w.phase).toBe('race_day');
    expect(w.doneCount).toBe(1);
  });

  it('has unique ids inside the week', () => {
    expect(new Set(RACE_CHECKLIST.map((i) => i.id)).size).toBe(RACE_CHECKLIST.length);
    for (const i of RACE_CHECKLIST) expect(i.daysBefore).toBeLessThanOrEqual(7);
  });
});

describe('planFuelRuns', () => {
  it('finds the long runs still to come, never the race', () => {
    const runs = planFuelRuns(plan, '2026-09-01');
    expect(runs.length).toBeGreaterThan(3);
    for (const r of runs) {
      expect(r.durationMin).toBeGreaterThanOrEqual(75);
      expect(r.date >= '2026-09-01' && r.date < RACE).toBe(true);
    }
    expect(planRaceMinutes(plan)).toBeGreaterThan(150);
    expect(planRaceMinutes({ ...plan, goal: { ...plan.goal, goalTimeSec: 12_600 } })).toBe(210);
  });
});
