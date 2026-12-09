import { type WorkoutStep, WorkoutSuggestion } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  DANIELS_POINTS_PER_MIN,
  danielsPoints,
  describeSteps,
  flattenSteps,
  makeSession,
  STEP_POINTS_PER_MIN,
  sessionTotals,
  stepAmount,
  withSteps,
} from '../src/coach/index';

const band = (fastSecPerKm: number, slowSecPerKm: number) => ({ fastSecPerKm, slowSecPerKm });

/** "2 km E + 5 × 1 km I w/3 min jg + 2 km E" with pace bands on the E and I steps. */
const CLASSIC: WorkoutStep[] = [
  { kind: 'warmup', intensity: 'E', distanceM: 2000, paceRange: band(300, 330) },
  {
    repeat: 5,
    steps: [
      { kind: 'work', intensity: 'I', distanceM: 1000, paceRange: band(240, 244) },
      { kind: 'recovery', intensity: 'jog', durationSec: 180 },
    ],
  },
  { kind: 'cooldown', intensity: 'E', distanceM: 2000, paceRange: band(300, 330) },
];

const ZERO = { distanceM: 0, durationSec: 0 };

describe('flattenSteps', () => {
  it('expands repeat blocks in order', () => {
    const flat = flattenSteps(CLASSIC);
    expect(flat).toHaveLength(12);
    expect(flat.map((s) => s.intensity).join(',')).toBe('E,I,jog,I,jog,I,jog,I,jog,I,jog,E');
  });

  it('is empty for no steps', () => {
    expect(flattenSteps([])).toEqual([]);
  });
});

describe('stepAmount / sessionTotals', () => {
  it.each([
    [
      'distance + pace -> time from the midpoint',
      { kind: 'work', intensity: 'E', distanceM: 2000, paceRange: band(300, 330) },
      { distanceM: 2000, durationSec: 630 },
    ],
    [
      'time + pace -> distance from the midpoint (rounded)',
      { kind: 'work', intensity: 'T', durationSec: 1200, paceRange: band(250, 254) },
      { distanceM: 4762, durationSec: 1200 },
    ],
    [
      'time without pace -> distance 0',
      { kind: 'recovery', intensity: 'jog', durationSec: 180 },
      { distanceM: 0, durationSec: 180 },
    ],
    [
      'distance without pace -> time 0',
      { kind: 'recovery', intensity: 'jog', distanceM: 400 },
      { distanceM: 400, durationSec: 0 },
    ],
    [
      'both given -> used as-is',
      { kind: 'work', intensity: 'M', distanceM: 5000, durationSec: 1300, paceRange: band(1, 2) },
      { distanceM: 5000, durationSec: 1300 },
    ],
  ] as const)('%s', (_name, step, expected) => {
    expect(stepAmount(step)).toEqual(expected);
  });

  it('sums the classic interval session overall and by intensity', () => {
    const t = sessionTotals(CLASSIC);
    expect(t.distanceM).toBe(9000);
    expect(t.durationSec).toBe(630 * 2 + 5 * 242 + 5 * 180);
    expect(t.byIntensity).toEqual({
      E: { distanceM: 4000, durationSec: 1260 },
      M: ZERO,
      T: ZERO,
      I: { distanceM: 5000, durationSec: 1210 },
      R: ZERO,
      jog: { distanceM: 0, durationSec: 900 },
      walk: ZERO,
      rest: ZERO,
    });
  });

  it('is all zeros for no steps', () => {
    const t = sessionTotals([]);
    expect(t.distanceM).toBe(0);
    expect(t.durationSec).toBe(0);
    expect(
      Object.values(t.byIntensity).every((a) => a.distanceM === 0 && a.durationSec === 0),
    ).toBe(true);
  });
});

describe('describeSteps', () => {
  it.each<[string, WorkoutStep[], string, string]>([
    [
      'the classic session',
      CLASSIC,
      '2 km E + 5 × 1 km I w/3 min jg + 2 km E',
      '1.24 mi E + 5 × 1000 m I w/3 min jg + 1.24 mi E',
    ],
    [
      'a single steady run',
      [{ kind: 'steady', intensity: 'E', durationSec: 2700 }],
      '45 min E',
      '45 min E',
    ],
    [
      'threshold cruise intervals with odd seconds',
      [
        { kind: 'warmup', intensity: 'E', durationSec: 600 },
        {
          repeat: 3,
          steps: [
            { kind: 'work', intensity: 'T', durationSec: 480 },
            { kind: 'recovery', intensity: 'jog', durationSec: 90 },
          ],
        },
        { kind: 'cooldown', intensity: 'E', durationSec: 600 },
      ],
      '10 min E + 3 × 8 min T w/1:30 min jg + 10 min E',
      '10 min E + 3 × 8 min T w/1:30 min jg + 10 min E',
    ],
    [
      'short reps, one-step repeat, rest recovery between sets',
      [
        { repeat: 8, steps: [{ kind: 'work', intensity: 'R', durationSec: 30 }] },
        { kind: 'recovery', intensity: 'rest', durationSec: 120 },
        { kind: 'steady', intensity: 'M', distanceM: 3218.688 },
      ],
      '8 × 30 s R w/2 min rest + 3.22 km M',
      '8 × 30 s R w/2 min rest + 2 mi M',
    ],
    [
      'a multi-step repeat gets parentheses',
      [
        {
          repeat: 2,
          steps: [
            { kind: 'work', intensity: 'R', distanceM: 400 },
            { kind: 'work', intensity: 'R', distanceM: 200 },
            { kind: 'recovery', intensity: 'walk', distanceM: 400 },
          ],
        },
      ],
      '2 × (400 m R + 200 m R w/400 m walk)',
      '2 × (400 m R + 200 m R w/400 m walk)',
    ],
    ['fractional km', [{ kind: 'work', intensity: 'T', distanceM: 1500 }], '1.5 km T', '1500 m T'],
    ['no steps', [], '', ''],
  ])('%s', (_name, steps, metric, imperial) => {
    expect(describeSteps(steps, 'metric')).toBe(metric);
    expect(describeSteps(steps, 'imperial')).toBe(imperial);
  });

  it('defaults to metric', () => {
    expect(describeSteps(CLASSIC)).toBe('2 km E + 5 × 1 km I w/3 min jg + 2 km E');
  });
});

describe('danielsPoints (DRF4 Figure 4.5)', () => {
  it('uses the DRF4 points-per-minute table', () => {
    expect(DANIELS_POINTS_PER_MIN).toEqual({
      E: 0.2,
      M: 0.4,
      T: 0.6,
      '10K': 0.8,
      I: 1.0,
      R: 1.5,
      FR: 2.0,
    });
    expect(STEP_POINTS_PER_MIN).toEqual({
      E: 0.2,
      M: 0.4,
      T: 0.6,
      I: 1.0,
      R: 1.5,
      jog: 0.2,
      walk: 0,
      rest: 0,
    });
  });

  it.each<[string, WorkoutStep[], number]>([
    [
      '10 min of each intensity',
      [
        { kind: 'work', intensity: 'E', durationSec: 600 },
        { kind: 'work', intensity: 'M', durationSec: 600 },
        { kind: 'work', intensity: 'T', durationSec: 600 },
        { kind: 'work', intensity: 'I', durationSec: 600 },
        { kind: 'work', intensity: 'R', durationSec: 600 },
        { kind: 'recovery', intensity: 'jog', durationSec: 600 },
        { kind: 'recovery', intensity: 'walk', durationSec: 600 },
        { kind: 'recovery', intensity: 'rest', durationSec: 600 },
      ],
      2 + 4 + 6 + 10 + 15 + 2,
    ],
    // E 21 min = 4.2, I 20.17 min = 20.17, jog 15 min = 3 -> 27.37 -> 27.4
    ['the classic session', CLASSIC, 27.4],
    [
      'distance without a pace band scores 0',
      [{ kind: 'work', intensity: 'R', distanceM: 400 }],
      0,
    ],
    ['no steps', [], 0],
  ])('%s', (_name, steps, points) => {
    expect(danielsPoints(steps)).toBe(points);
  });

  it('DRF4 sanity check: a 40 mi week at VDOT 50 (5.5 h E, 20 min T, 16 min I) is ~94 points', () => {
    const week: WorkoutStep[] = [
      { kind: 'steady', intensity: 'E', durationSec: 5.5 * 3600 },
      { repeat: 4, steps: [{ kind: 'work', intensity: 'T', durationSec: 300 }] },
      { repeat: 4, steps: [{ kind: 'work', intensity: 'I', durationSec: 240 }] },
    ];
    expect(danielsPoints(week)).toBeCloseTo(94, 6);
  });
});

describe('withSteps', () => {
  it('sets steps and makes the targets equal the totals', () => {
    const s = withSteps(makeSession('interval', 50, 4.0), CLASSIC);
    const t = sessionTotals(CLASSIC);
    expect(s.steps).toEqual(CLASSIC);
    expect(s.targetDistanceM).toBe(t.distanceM);
    expect(s.targetDurationSec).toBe(t.durationSec);
    expect(s.type).toBe('interval');
    expect(WorkoutSuggestion.parse(s)).toEqual(s);
  });
});
