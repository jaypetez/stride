import { describe, expect, it } from 'vitest';
import {
  IntensityLabel,
  LlmPlanDay,
  PlanPhase,
  RepeatStep,
  SimpleStep,
  StepIntensity,
  StepKind,
  TrainingPlan,
  WorkoutStep,
  WorkoutSuggestion,
  WorkoutType,
} from '../src/index';
// A plan.json as written by `main` before PLAN-010 (CLI `plan --demo --race 10k
// --weeks 4`, STRIDE_NOW=2026-07-09T00:00:00Z).
import legacyPlan from './fixtures/plan.main.json';

const base = {
  type: 'interval',
  title: 'Intervals',
  description: 'x',
  rationale: 'y',
} as const;

describe('StepIntensity / StepKind', () => {
  it('has the Daniels paces plus the recovery modes', () => {
    expect(StepIntensity.options).toEqual(['E', 'M', 'T', 'I', 'R', 'jog', 'walk', 'rest']);
    expect(StepKind.options).toEqual(['warmup', 'work', 'recovery', 'cooldown', 'steady']);
  });

  it('leaves the stored-plan enums unchanged (no value added, removed or renamed)', () => {
    expect(IntensityLabel.options).toEqual(['E', 'M', 'T', 'I', 'R']);
    expect(WorkoutType.options).toEqual([
      'easy',
      'long',
      'recovery',
      'tempo',
      'threshold',
      'interval',
      'repetition',
      'race',
      'rest',
      'cross_training',
    ]);
    expect(PlanPhase.options).toEqual(['base', 'build', 'peak', 'taper', 'recovery']);
  });
});

describe('WorkoutStep', () => {
  it('accepts a time step, a distance step and a one-level repeat', () => {
    const steps = [
      { kind: 'warmup', intensity: 'E', durationSec: 600 },
      {
        repeat: 5,
        steps: [
          {
            kind: 'work',
            intensity: 'I',
            distanceM: 1000,
            paceRange: { fastSecPerKm: 240, slowSecPerKm: 244 },
            note: 'on the track',
          },
          { kind: 'recovery', intensity: 'jog', durationSec: 180 },
        ],
      },
      { kind: 'cooldown', intensity: 'E', distanceM: 2000 },
    ];
    for (const s of steps) expect(WorkoutStep.parse(s)).toEqual(s);
  });

  it('rejects a step with neither distance nor duration', () => {
    expect(SimpleStep.safeParse({ kind: 'work', intensity: 'T' }).success).toBe(false);
    expect(WorkoutStep.safeParse({ kind: 'work', intensity: 'T' }).success).toBe(false);
    expect(
      WorkoutStep.safeParse({ repeat: 3, steps: [{ kind: 'work', intensity: 'T' }] }).success,
    ).toBe(false);
  });

  it('rejects nesting deeper than one repeat level', () => {
    const nested = {
      repeat: 2,
      steps: [
        {
          repeat: 6,
          steps: [{ kind: 'work', intensity: 'R', distanceM: 200 }],
        },
      ],
    };
    expect(RepeatStep.safeParse(nested).success).toBe(false);
    expect(WorkoutStep.safeParse(nested).success).toBe(false);
  });

  it.each([
    ['zero repeats', { repeat: 0, steps: [{ kind: 'work', intensity: 'R', distanceM: 200 }] }],
    ['an empty repeat', { repeat: 2, steps: [] }],
    [
      'a fractional repeat',
      { repeat: 1.5, steps: [{ kind: 'work', intensity: 'R', durationSec: 30 }] },
    ],
    ['an unknown intensity', { kind: 'work', intensity: '10K', durationSec: 60 }],
    ['a negative duration', { kind: 'work', intensity: 'E', durationSec: -1 }],
    [
      'an inverted pace band',
      {
        kind: 'work',
        intensity: 'E',
        durationSec: 60,
        paceRange: { fastSecPerKm: 330, slowSecPerKm: 300 },
      },
    ],
  ])('rejects %s', (_name, step) => {
    expect(WorkoutStep.safeParse(step).success).toBe(false);
  });
});

describe('WorkoutSuggestion PLAN-010 fields', () => {
  it('are all optional: a legacy session parses unchanged', () => {
    expect(WorkoutSuggestion.parse(base)).toEqual(base);
  });

  it('round-trips steps, anchors and library fields', () => {
    const s = {
      ...base,
      steps: [
        { kind: 'warmup', intensity: 'E', durationSec: 600 },
        { repeat: 4, steps: [{ kind: 'work', intensity: 'I', durationSec: 180 }] },
      ],
      vdot: 50,
      thresholdSpeedMps: 4.2,
      libraryId: 'I-3min-x4',
      source: 'DRF4 Table 4.2 B3',
    };
    expect(WorkoutSuggestion.parse(s)).toEqual(s);
  });

  it('rejects a session whose steps are invalid', () => {
    expect(
      WorkoutSuggestion.safeParse({ ...base, steps: [{ kind: 'work', intensity: 'E' }] }).success,
    ).toBe(false);
  });
});

describe('backward compatibility', () => {
  it('a plan.json written by main (committed fixture) still parses, unchanged', () => {
    const raw: unknown = JSON.parse(JSON.stringify(legacyPlan));
    const plan = TrainingPlan.parse(raw);
    expect(plan).toEqual(raw);
    const sessions = plan.weeks.flatMap((w) => w.days.flatMap((d) => d.sessions));
    expect(sessions.length).toBeGreaterThan(0);
    expect(sessions.every((s) => s.steps === undefined && s.vdot === undefined)).toBe(true);
  });

  it('PLAN-031: the re-plan fields are optional and additive', () => {
    const raw = JSON.parse(JSON.stringify(legacyPlan));
    expect(TrainingPlan.parse(raw).revision).toBeUndefined();
    const replanned = { ...raw, revision: 2, replannedFrom: '2026-07-16', replanReason: 'sick' };
    expect(TrainingPlan.parse(replanned)).toEqual(replanned);
    expect(TrainingPlan.safeParse({ ...raw, revision: 0 }).success).toBe(false);
    expect(TrainingPlan.safeParse({ ...raw, replanReason: 'x'.repeat(501) }).success).toBe(false);
  });

  it('the LLM structured-output day schema carries no steps or numbers', () => {
    // PLAN-027 added only an optional `libraryId` (a choice among ids code
    // offers); the model still cannot emit steps, paces or distances.
    expect(Object.keys(LlmPlanDay.shape).sort()).toEqual([
      'dayOfWeek',
      'emphasis',
      'libraryId',
      'rationale',
      'workoutType',
    ]);
    expect(LlmPlanDay.shape.workoutType).toBe(WorkoutType);
    expect(LlmPlanDay.shape.libraryId.safeParse(undefined).success).toBe(true);
    expect(LlmPlanDay.shape.libraryId.safeParse(42).success).toBe(false);
  });
});
