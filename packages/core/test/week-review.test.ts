import { describe, expect, it } from 'vitest';
import { type WeekReviewInput, weekReview } from '../src/coach/week-review';
import { REVIEW_PLAN, reviewProgress, reviewRun, reviewWellness } from './run-fixtures';

const FULL = {
  '2026-06-30': 'completed',
  '2026-07-01': 'completed',
  '2026-07-02': 'completed',
  '2026-07-04': 'completed',
  '2026-07-05': 'completed',
} as const;
const RUNS = [
  reviewRun('2026-06-24', 10),
  reviewRun('2026-06-30', 8),
  reviewRun('2026-07-01', 9.4),
  reviewRun('2026-07-02', 6),
  reviewRun('2026-07-04', 6),
  reviewRun('2026-07-05', 18),
];
const input = (over: Partial<WeekReviewInput> = {}): WeekReviewInput => ({
  weekStart: '2026-06-29',
  asOf: '2026-07-06',
  plan: REVIEW_PLAN,
  progress: reviewProgress(FULL),
  activities: RUNS,
  ...over,
});

describe('week review', () => {
  it('counts runs, and rest days on their own', () => {
    const r = weekReview(input());
    expect(r.kept).toEqual({ done: 5, of: 5 });
    expect(r.sessions).toMatchObject({ planned: 5, done: 5, restDaysPlanned: 2, restDaysTaken: 2 });
    expect(r.headline).toBe('You did the whole week as planned.');
    expect(r.lines[0]).toContain('2 rest days taken as planned');
    expect(r.running).toMatchObject({ count: 5, distanceM: 47_400, plannedDistanceM: 47_500 });
    expect(r.load.previousWeek).toBe(55);
    expect(r.load.running).toBeUndefined();
  });

  it('names key sessions with their execution, and the three that matter next week', () => {
    const r = weekReview(
      input({
        execution: {
          '2026-07-01.0': { status: 'on_target', summary: 'All 5 faster parts were on target.' },
        },
      }),
    );
    expect(r.keySessions.map((s) => s.date)).toEqual(['2026-07-01', '2026-07-05']);
    expect(r.keySessions[0].executionStatus).toBe('on_target');
    expect(r.nextWeek?.sessions.map((s) => [s.date, s.why])).toEqual([
      ['2026-07-07', 'easy_running'],
      ['2026-07-08', 'faster_running'],
      ['2026-07-12', 'race'],
    ]);
  });

  it('compares sleep and resting heart rate with the runner, and needs enough days', () => {
    const r = weekReview(input({ wellness: reviewWellness(50, 7.5, 54, 6.6) }));
    expect(r.sleep).toMatchObject({ word: 'lower', normal: 7.5 });
    expect(r.restingHr).toMatchObject({ word: 'higher', days: 7 });
    expect(weekReview(input({ wellness: reviewWellness(50, 7.5, 50, 7.5).slice(-9) })).sleep).toBe(
      undefined,
    );
  });

  it('stops at today in a running week', () => {
    const r = weekReview(
      input({
        asOf: '2026-07-01',
        progress: reviewProgress({ '2026-06-30': 'completed' }),
        activities: RUNS.slice(0, 2),
      }),
    );
    expect(r.inProgress).toBe(true);
    expect(r.kept).toEqual({ done: 1, of: 1 });
    expect(r.sessions.toCome).toBe(4);
    expect(r.headline).toBe('Everything planned so far is done.');
  });

  it('works without a plan, and carries a separate running load when there is one', () => {
    const r = weekReview(
      input({
        plan: null,
        progress: null,
        activities: [
          reviewRun('2026-06-30', 8, { runningLoad: 40 }),
          reviewRun('2026-07-01', 20, { isRun: false }),
        ],
      }),
    );
    expect(r.hasPlan).toBe(false);
    expect(r.otherActivities).toBe(1);
    expect(r.load).toMatchObject({ total: 154, running: 40 });
    expect(r.headline).toBe('1 run this week.');
    expect(r.nextWeek).toBeUndefined();
  });
});

describe('week review while a check-in rests today or stops training', () => {
  const ADVICE = /carries on|good answer|just starting/;
  const says = (r: ReturnType<typeof weekReview>) =>
    [r.headline, ...r.lines, r.sleep?.text].join(' ');

  it('keeps the facts and gives no advice', () => {
    const over = input({
      progress: reviewProgress({ ...FULL, '2026-07-02': 'missed' }),
      wellness: reviewWellness(50, 7.5, 50, 6.6),
    });
    expect(says(weekReview(over))).toMatch(ADVICE);
    const resting = weekReview({ ...over, resting: true });
    expect(says(resting)).not.toMatch(ADVICE);
    expect(resting.lines).toContain('1 session did not happen.');
    expect(resting.sleep?.text).toBe('You slept less than is normal for you.');
  });

  it('does not say that the week is about to begin', () => {
    const monday = input({ plan: null, progress: null, activities: [], asOf: '2026-06-29' });
    expect(weekReview(monday).headline).toBe('Your week is just starting.');
    expect(weekReview({ ...monday, resting: true }).headline).toBe('No runs so far this week.');
  });
});

describe('week review with days a check-in held or eased (#1269)', () => {
  const progress = reviewProgress({ ...FULL, '2026-07-01': 'partial', '2026-07-02': 'missed' });
  const notJudged = ['2026-07-01', '2026-07-02'];

  it('does not compare those days with the plan', () => {
    const r = weekReview(input({ progress, notJudged }));
    expect(r.sessions).toMatchObject({ planned: 3, done: 3, partlyDone: 0, notDone: 0 });
    expect(r.keySessions.map((s) => s.date)).toEqual(['2026-07-05']);
    // Neither "the whole week as planned" nor "4 of 5".
    expect(r.kept).toEqual({ done: 0, of: 0 });
    expect(r.headline).toBe('5 runs this week.');
    expect(r.lines.join(' ')).not.toContain('did not happen');
    expect(r.running).toMatchObject({ count: 5, distanceM: 47_400 });
    expect(r.running.plannedDistanceM).toBeUndefined();
    expect(r.running.plannedDurationSec).toBeUndefined();
    expect(r.nextWeek).toEqual(weekReview(input({ progress })).nextWeek);
  });

  it('still knows that there is a plan, and that a week was not run', () => {
    const r = weekReview(input({ progress, notJudged: Object.keys(FULL), activities: [] }));
    expect(r.hasPlan).toBe(true);
    expect(r.kept).toEqual({ done: 0, of: 0 });
    expect(r.headline).toBe('A week without running. Rest counts too.');
  });

  it('leaves today and other dates alone', () => {
    const today = input({ asOf: '2026-07-01', progress: null, activities: [] });
    expect(weekReview({ ...today, notJudged: ['2026-07-01', '2026-06-10'] })).toEqual(
      weekReview(today),
    );
  });
});

describe('week review before the runs are matched', () => {
  it('claims nothing about the plan', () => {
    const r = weekReview(input({ progress: null }));
    expect(r.headline).toBe('This week is not lined up with your plan yet.');
    expect(r.sessions.toCome).toBe(5);
  });
});
