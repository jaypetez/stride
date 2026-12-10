import {
  RaceGoal,
  type TrainingPlan,
  type WorkoutStep,
  type WorkoutSuggestion,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildPlanSkeleton,
  formatPlanDistance,
  formatPlanKm,
  formatStepPace,
  formatTargetPace,
  GLYPH_TEXT_COLS,
  glyphText,
  paceInUnits,
  planDisplayUnits,
  planHeaderPlate,
  seasonStrip,
  seasonStripText,
  sessionDateKey,
  sessionPaceText,
  sessionStepLines,
  sessionSummaryText,
  sessionTotalsText,
  shortDayLabel,
  stripBar,
  withSteps,
  workoutGlyph,
} from '../src/coach/index';
import { DEMO_PROFILE } from '../src/fixtures';

const E = { fastSecPerKm: 304, slowSecPerKm: 343 };
const I = { fastSecPerKm: 241, slowSecPerKm: 241 };
const JG = E;

const intervals: WorkoutStep[] = [
  { kind: 'warmup', intensity: 'E', durationSec: 600, paceRange: E },
  {
    repeat: 5,
    steps: [
      { kind: 'work', intensity: 'I', distanceM: 1000, paceRange: I },
      { kind: 'recovery', intensity: 'jog', durationSec: 180, paceRange: JG },
    ],
  },
  { kind: 'recovery', intensity: 'jog', distanceM: 400, paceRange: JG },
  { kind: 'cooldown', intensity: 'E', durationSec: 600, paceRange: E },
];

function session(overrides: Partial<WorkoutSuggestion> = {}): WorkoutSuggestion {
  return withSteps(
    {
      type: 'interval',
      label: 'I',
      title: '5 × 1 km I',
      description: 'Intervals',
      rationale: 'VO2max',
      ...overrides,
    },
    intervals,
  );
}

describe('step and pace text (PLAN-046)', () => {
  it('lists one line per top-level step with its pace range', () => {
    expect(sessionStepLines(intervals)).toEqual([
      'Warm-up: 10 min E @ 5:43–5:04/km',
      '5 × 1 km I w/3 min jg @ I 4:01/km, jg 5:43–5:04/km',
      'Recovery: 400 m jg @ 5:43–5:04/km',
      'Cool-down: 10 min E @ 5:43–5:04/km',
    ]);
    expect(sessionStepLines(undefined)).toEqual([]);
    expect(sessionStepLines([{ kind: 'work', intensity: 'T', durationSec: 1200 }])).toEqual([
      '20 min T',
    ]);
  });

  it('converts paces to miles', () => {
    expect(paceInUnits(300, 'imperial')).toBe(483);
    expect(formatStepPace(E, 'imperial')).toBe('9:12–8:09/mi');
    expect(formatTargetPace(241, 'imperial')).toBe('6:28/mi');
    expect(sessionStepLines(intervals, 'imperial')[1]).toBe(
      '5 × 1000 m I w/3 min jg @ I 6:28/mi, jg 9:12–8:09/mi',
    );
  });

  it('lists a session paces slow to fast, without recoveries', () => {
    expect(sessionPaceText(session())).toBe('E 5:43–5:04/km · I 4:01/km');
    // No steps: the single target pace, labelled when it can be.
    const easy: WorkoutSuggestion = {
      type: 'easy',
      label: 'E',
      title: 'Easy run',
      description: '',
      rationale: '',
      targetPaceSecPerKm: 349,
    };
    expect(sessionPaceText(easy)).toBe('E 5:49/km');
    expect(sessionPaceText({ ...easy, label: undefined })).toBe('5:49/km');
    expect(sessionPaceText({ ...easy, targetPaceSecPerKm: undefined })).toBeNull();
  });

  it('summarises totals and the event title', () => {
    const s = session();
    expect(sessionTotalsText(s)).toMatch(/^\d+\.\d km · \d+ min$/);
    expect(sessionSummaryText(s)).toBe(
      `5 × 1 km I · ${formatPlanDistance(s.targetDistanceM ?? 0)}`,
    );
    expect(sessionSummaryText({ ...s, targetDistanceM: 0 })).toBe('5 × 1 km I');
    expect(formatPlanDistance(10_000, 'imperial')).toBe('6.2 mi');
    expect(formatPlanKm(52.5)).toBe('52.5 km');
    expect(formatPlanKm(52.5, 'imperial')).toBe('32.6 mi');
  });
});

describe('text glyphs and the season strip (PLAN-046)', () => {
  it('draws a glyph as block characters, keeping short fast reps', () => {
    const text = glyphText(workoutGlyph(intervals));
    expect(text).toHaveLength(GLYPH_TEXT_COLS);
    expect(text?.startsWith('▂')).toBe(true); // E warm-up
    expect(text).toContain('▇'); // I reps (level 5)
    expect(text?.endsWith('▂')).toBe(true); // E cool-down
    expect(glyphText(workoutGlyph(undefined))).toBeNull();
    expect(glyphText(workoutGlyph(intervals), 4)).toHaveLength(4);
    // A 20 s R stride among long E running still shows at R height.
    const strides: WorkoutStep[] = [
      { kind: 'steady', intensity: 'E', durationSec: 3000 },
      { kind: 'work', intensity: 'R', durationSec: 20 },
    ];
    expect(glyphText(workoutGlyph(strides))).toMatch(/█$/);
  });

  it('scales strip bars in eighths of the shared axis', () => {
    expect(stripBar(0, 50)).toBe(' ');
    expect(stripBar(0.1, 50)).toBe('▁');
    expect(stripBar(25, 50)).toBe('▄');
    expect(stripBar(50, 50)).toBe('█');
  });

  it('labels each phase band once and marks today and the race week', () => {
    const plan = buildPlanSkeleton({
      profile: DEMO_PROFILE,
      goal: RaceGoal.parse({ distance: '10k', name: '10k', date: '2026-03-29' }),
      weeks: 4,
      startDate: '2026-03-02',
      planId: 'p',
      createdAt: '2026-03-01T00:00:00Z',
    });
    plan.weeks.forEach((w, i) => {
      w.danielsPhase = i < 2 ? 'I' : 'II';
    });
    const cells = seasonStripText(seasonStrip(plan, undefined, '2026-03-10'));
    expect(cells.map((c) => c.phaseLabel)).toEqual(['I', '', 'II', '']);
    expect(cells.map((c) => c.isToday)).toEqual([false, true, false, false]);
    expect(cells[3].isRaceWeek).toBe(true);
    expect(cells.every((c) => c.done === '·')).toBe(true);
    expect(cells.every((c) => c.planned.length === 1)).toBe(true);
  });
});

describe('dates and the header plate (PLAN-046)', () => {
  const plan = (): TrainingPlan =>
    buildPlanSkeleton({
      profile: DEMO_PROFILE,
      goal: RaceGoal.parse({ distance: '10k', name: '10k', date: '2026-03-29', goalTimeSec: 2460 }),
      weeks: 4,
      startDate: '2026-03-02',
      planId: 'p',
      createdAt: '2026-03-01T00:00:00Z',
    });

  it('labels a day and falls back to the plan start for an undated session', () => {
    expect(shortDayLabel('2026-07-30')).toBe('Thu 07-30');
    expect(shortDayLabel('2026-03-02T10:00:00Z')).toBe('Mon 03-02');
    const p = plan();
    expect(sessionDateKey(p, { weekNumber: 2 }, { day: 3 }, {})).toBe('2026-03-11');
    expect(sessionDateKey(p, { weekNumber: 2 }, { day: 3, date: '2026-04-01' }, {})).toBe(
      '2026-04-01',
    );
  });

  it('builds the plate from the race, dates, goal and VDOT provenance', () => {
    const p = plan();
    expect(planHeaderPlate(p, { vdot: 48.4 })).toEqual([
      '10k',
      '4 weeks · 2026-03-02 → 2026-03-29',
      'Goal 41:00',
      'VDOT 48.4',
    ]);
    expect(
      planHeaderPlate(p, { vdotPlate: ['VDOT 48.4', 'from 5k race', '26 days ago'] }).at(-1),
    ).toBe('VDOT 48.4 · from 5k race · 26 days ago');
    const build = { ...p, kind: 'build' as const, goal: { ...p.goal, date: undefined } };
    expect(planHeaderPlate({ ...build, endDate: undefined })).toEqual([
      'Fitness build',
      '4 weeks from 2026-03-02',
    ]);
    expect(planDisplayUnits(p)).toBe('metric');
    expect(
      planDisplayUnits({ ...p, goal: { ...p.goal, preferences: { units: 'mi' } } } as TrainingPlan),
    ).toBe('imperial');
  });
});
