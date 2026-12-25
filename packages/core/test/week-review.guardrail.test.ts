/**
 * Guardrail test for the week review (AGENTS.md rule 2): it never blames, never asks for more training or for a session
 * to be made up, and never changes the plan. Every mix of done, partly done, not done and skipped sessions is checked.
 */
import type { PlanSessionStatus } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  REVIEW_STATE_TEXT,
  REVIEW_WHY_TEXT,
  type WeekReview,
  weekReview,
} from '../src/coach/week-review';
import { REVIEW_PLAN, reviewProgress, reviewRun, reviewWellness } from './run-fixtures';

const DATES = ['2026-06-30', '2026-07-01', '2026-07-02', '2026-07-04', '2026-07-05'];
const STATUSES: PlanSessionStatus[] = ['completed', 'partial', 'missed', 'skipped'];
const BLAME =
  /\b(miss|missed|fail|failed|should|must|behind|only|unfortunately|poor|bad|lazy|catch up|run more|train more|harder)\b/i;

const words = (r: WeekReview): string => [r.headline, ...r.lines].join(' ');

function* mixes(): Generator<Record<string, PlanSessionStatus>> {
  for (let i = 0; i < STATUSES.length ** DATES.length; i++) {
    let n = i;
    const out: Record<string, PlanSessionStatus> = {};
    for (const date of DATES) {
      out[date] = STATUSES[n % STATUSES.length];
      n = Math.floor(n / STATUSES.length);
    }
    yield out;
  }
}

describe('week review guardrail', () => {
  it('uses no guilt and gives rest its due, whatever happened', () => {
    const plan = JSON.stringify(REVIEW_PLAN);
    for (const mix of mixes()) {
      const activities = Object.entries(mix)
        .filter(([, s]) => s === 'completed' || s === 'partial')
        .map(([date]) => reviewRun(date, 6));
      const r = weekReview({
        weekStart: '2026-06-29',
        asOf: '2026-07-06',
        plan: REVIEW_PLAN,
        progress: reviewProgress(mix),
        activities,
        wellness: reviewWellness(50, 7.5, 56, 6),
      });
      expect(words(r)).not.toMatch(BLAME);
      expect(r.kept.done).toBeGreaterThanOrEqual(2);
      expect(r.sessions.restDaysTaken).toBe(2);
      if (r.sessions.notDone + r.sessions.skipped > 0) {
        expect(words(r)).toContain('nothing to make up');
      }
    }
    expect(JSON.stringify(REVIEW_PLAN)).toBe(plan);
  });

  it('does not count running on a rest day against the runner', () => {
    const r = weekReview({
      weekStart: '2026-06-29',
      asOf: '2026-07-06',
      plan: REVIEW_PLAN,
      progress: reviewProgress(Object.fromEntries(DATES.map((d) => [d, 'completed']))),
      activities: [...DATES, '2026-07-03'].map((d) => reviewRun(d, 6)),
    });
    expect(r.kept).toEqual({ done: 6, of: 6 });
  });

  it('has plain labels', () => {
    const labels = [...Object.values(REVIEW_STATE_TEXT), ...Object.values(REVIEW_WHY_TEXT)];
    for (const text of labels) expect(text).not.toMatch(BLAME);
  });
});
