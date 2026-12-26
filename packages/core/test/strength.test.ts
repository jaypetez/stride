import type { PlanPhase, TrainingPlan, WorkoutType } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  STRENGTH_MAX_PER_WEEK,
  type StrengthInput,
  type StrengthPreferences,
  strengthOutlook,
  strengthSession,
  strengthWeek,
} from '../src/coach/index';
import { addDays } from '../src/science/index';

const MONDAY = '2026-03-02';
/** Quality on Tuesday and Friday, long on Sunday, rest on Saturday. */
const WEEK: WorkoutType[] = ['easy', 'threshold', 'easy', 'easy', 'interval', 'rest', 'long'];

function planOf(phases: PlanPhase[], days: WorkoutType[] = WEEK): TrainingPlan {
  return {
    id: 'p',
    createdAt: `${MONDAY}T00:00:00Z`,
    kind: 'build',
    goal: { distance: '10k' },
    startDate: MONDAY,
    weeks: phases.map((phase, w) => ({
      weekNumber: w + 1,
      phase,
      focus: '',
      days: days.map((type, d) => ({
        day: d + 1,
        date: addDays(MONDAY, w * 7 + d),
        sessions: [{ type, title: type, description: '', rationale: '' }],
      })),
    })),
  };
}

const prefs = (over: Partial<StrengthPreferences> = {}): StrengthPreferences => ({
  sessionsPerWeek: 2,
  equipment: 'none',
  minutes: 20,
  avoidDays: [],
  startedOn: '2026-01-05',
  ...over,
});

const input = (over: Partial<StrengthInput> = {}): StrengthInput => ({
  asOf: MONDAY,
  preferences: prefs(),
  plan: planOf(['build', 'build']),
  ...over,
});

const dates = (i: StrengthInput) => strengthWeek(i).days.map((d) => d.date);

describe('strengthWeek', () => {
  it('goes on the hard days, after the run', () => {
    const week = strengthWeek(input());
    expect(week.days.map((d) => [d.day, d.timing, d.status])).toEqual([
      [2, 'after_run', 'planned'],
      [5, 'after_run', 'planned'],
    ]);
    expect(week.days.map((d) => strengthSession(d.sessionId)?.name).sort()).toEqual([
      'Strength A',
      'Strength B',
    ]);
    expect(week.notes).toEqual([]);
  });

  it('reads a stored preference of three as two', () => {
    expect(STRENGTH_MAX_PER_WEEK).toBe(2);
    const three = strengthWeek(input({ preferences: prefs({ sessionsPerWeek: 3 }) }));
    expect(three).toEqual(strengthWeek(input({ preferences: prefs({ sessionsPerWeek: 2 }) })));
    expect(three.days).toHaveLength(2);
    expect(three.notes).toEqual([]);
  });

  it('says when a second session does not fit', () => {
    const week = strengthWeek(input({ preferences: prefs({ avoidDays: [2, 3, 4] }) }));
    expect(week.days).toHaveLength(1);
    expect(week.notes).toEqual(['no_room']);
  });

  it('respects days to keep free', () => {
    expect(dates(input({ preferences: prefs({ avoidDays: [2] }) }))).toEqual([
      '2026-03-04',
      '2026-03-06',
    ]);
  });

  it('spreads out without a plan', () => {
    const week = strengthWeek(input({ plan: null, preferences: prefs({ sessionsPerWeek: 3 }) }));
    expect(week.days.map((d) => d.day)).toEqual([1, 4]);
    expect(week.days[0].timing).toBe('free');
    expect(week.phase).toBe('build');
  });

  it('is off without sessions or a start', () => {
    expect(dates(input({ preferences: prefs({ sessionsPerWeek: 0 }) }))).toEqual([]);
    expect(dates(input({ preferences: prefs({ startedOn: null }) }))).toEqual([]);
    expect(dates(input({ preferences: prefs({ startedOn: '2026-03-20' }) }))).toEqual([]);
  });

  it('starts partway through a week without missed sessions, and easier', () => {
    const week = strengthWeek(
      input({
        asOf: '2026-03-05',
        preferences: prefs({ startedOn: '2026-03-05', sessionsPerWeek: 3, minutes: 35 }),
      }),
    );
    expect(week.days.map((d) => [d.date, d.status])).toEqual([['2026-03-06', 'planned']]);
    expect(week.days[0].sessionId).toMatch(/\.20\.[ab]\.intro$/);
    expect(week.notes).toEqual(['intro']);
  });

  it.each([
    ['peak', 'peak'],
    ['taper', 'light'],
    ['recovery', 'light'],
  ] as const)('holds one session in a %s week', (phase, note) => {
    const week = strengthWeek(input({ plan: planOf([phase, 'build']) }));
    expect(week.days).toHaveLength(1);
    expect(week.notes).toEqual([note]);
  });

  it('leaves race week and the week after a race free, even without a plan', () => {
    const race = '2026-03-22';
    const at = (asOf: string) =>
      strengthWeek(input({ asOf, plan: null, raceDates: [race], preferences: prefs() }));
    expect(at('2026-03-09')).toMatchObject({ phase: 'light', notes: ['light'] });
    expect(at('2026-03-16')).toMatchObject({ days: [], notes: ['light', 'race'] });
    expect(at('2026-03-23')).toMatchObject({ days: [], notes: ['race'] });
    expect(at('2026-03-30').days).toHaveLength(2);
  });

  it('counts a session done on another day once', () => {
    const at = (doneDates: string[]) =>
      strengthWeek(input({ asOf: '2026-03-07', doneDates })).days.map((d) => [d.status, d.doneOn]);
    expect(at(['2026-03-03'])).toEqual([
      ['done', '2026-03-03'],
      ['missed', null],
    ]);
    expect(at(['2026-03-04', '2026-03-04'])).toEqual([
      ['done', '2026-03-04'],
      ['missed', null],
    ]);
    // Done early: the next one is off the list.
    expect(at(['2026-03-02'])[0]).toEqual(['done', '2026-03-02']);
    expect(at(['2026-02-28', '2026-03-09'])[0][0]).toBe('missed');
    expect(at(['2026-03-02', '2026-03-04', '2026-03-05']).map((d) => d[0])).toEqual([
      'done',
      'done',
    ]);
  });

  it('drops today for low readiness, and keeps a session already done', () => {
    const asOf = '2026-03-03';
    const eased = strengthOutlook(input({ asOf, lowReadiness: true }));
    expect(eased.today).toMatchObject({ status: 'dropped', dropReason: 'readiness' });
    expect(eased.next?.date).toBe('2026-03-06');
    const done = strengthOutlook(input({ asOf, lowReadiness: true, doneDates: [asOf] }));
    expect(done.today).toMatchObject({ status: 'done', dropReason: null });
  });

  it('drops a week after pain, across the weekend', () => {
    const o = strengthOutlook(input({ asOf: '2026-03-06', painOn: '2026-03-05' }));
    expect(o.week.days.map((d) => d.dropReason)).toEqual([null, 'pain']);
    expect(o.next?.date).toBe('2026-03-13');
  });

  it('looks into next week for the next session', () => {
    const o = strengthOutlook(input({ asOf: '2026-03-07' }));
    expect(o.today).toBeNull();
    expect(o.next?.date).toBe('2026-03-10');
  });
});
