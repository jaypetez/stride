import { readFileSync } from 'node:fs';
import { Decoder, Stream } from '@garmin/fitsdk';
import {
  RaceGoal,
  type SimpleStep,
  type WorkoutStep,
  type WorkoutSuggestion,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildCoachContext,
  encodeFitWorkout,
  FIT_EPOCH_OFFSET_SEC,
  fitCrc,
  fitWorkoutFileName,
  fitWorkoutMessages,
  fitWorkoutName,
  flattenSteps,
  generatePlan,
  hasFitWorkout,
  sessionToFitWorkout,
} from '../src/coach/index';
import { DEMO_PROFILE, demoHistory } from '../src/fixtures';
import { demoCurrentVdot } from '../src/time-trials';

const band = (fastSecPerKm: number, slowSecPerKm: number) => ({ fastSecPerKm, slowSecPerKm });

function session(
  over: Partial<WorkoutSuggestion> & Pick<WorkoutSuggestion, 'type'>,
): WorkoutSuggestion {
  return { title: 'Session', description: '', rationale: '', date: '2026-12-20', ...over };
}

const cruise = session({
  type: 'threshold',
  title: '3 × 8 min T w/90 s jg',
  steps: [
    { kind: 'warmup', intensity: 'E', durationSec: 600, paceRange: band(330, 360) },
    {
      repeat: 3,
      steps: [
        { kind: 'work', intensity: 'T', durationSec: 480, paceRange: band(250, 254) },
        { kind: 'recovery', intensity: 'jog', durationSec: 90 },
      ],
    },
    { kind: 'cooldown', intensity: 'E', durationSec: 600, paceRange: band(330, 360) },
  ],
});

const intervals = session({
  type: 'interval',
  title: '5 × 1 km I w/3 min jg',
  steps: [
    { kind: 'warmup', intensity: 'E', distanceM: 2000, paceRange: band(300, 330) },
    {
      repeat: 5,
      steps: [
        { kind: 'work', intensity: 'I', distanceM: 1000, paceRange: band(240, 244) },
        { kind: 'recovery', intensity: 'rest', durationSec: 180 },
      ],
    },
    { kind: 'cooldown', intensity: 'E', distanceM: 2000 },
  ],
});

interface DecodedStep {
  messageIndex: number;
  durationType: string;
  durationValue?: number;
  targetType: string;
  targetValue: number;
  customTargetValueLow?: number;
  customTargetValueHigh?: number;
  intensity?: string;
}

function decode(bytes: Uint8Array) {
  const stream = () => Stream.fromByteArray(Array.from(bytes));
  const decoder = new Decoder(stream());
  expect(Decoder.isFIT(stream())).toBe(true);
  expect(decoder.checkIntegrity()).toBe(true);
  const { messages, errors } = new Decoder(stream()).read();
  expect(errors).toEqual([]);
  return messages as unknown as {
    fileIdMesgs: Array<{ type: string; manufacturer: string; product: number; timeCreated: Date }>;
    workoutMesgs: Array<{ sport: string; numValidSteps: number; wktName: string }>;
    workoutStepMesgs: DecodedStep[];
  };
}

/** What a leaf step must decode to: the step's own numbers in FIT units. */
function expectLeaf(decoded: DecodedStep, step: SimpleStep) {
  if (step.distanceM !== undefined) {
    expect(decoded.durationType).toBe('distance');
    expect(decoded.durationValue).toBe(Math.round(step.distanceM * 100));
  } else {
    expect(decoded.durationType).toBe('time');
    expect(decoded.durationValue).toBe(Math.round((step.durationSec ?? 0) * 1000));
  }
  if (step.paceRange) {
    expect(decoded.targetType).toBe('speed');
    expect(decoded.customTargetValueLow).toBe(Math.round(1e6 / step.paceRange.slowSecPerKm));
    expect(decoded.customTargetValueHigh).toBe(Math.round(1e6 / step.paceRange.fastSecPerKm));
  } else {
    expect(decoded.targetType).toBe('open');
    expect(decoded.customTargetValueLow).toBeUndefined();
  }
}

/** Walk the session's steps against the decoded messages (leaves and repeat steps, in order). */
function expectSteps(decoded: DecodedStep[], steps: readonly WorkoutStep[]) {
  let i = 0;
  for (const step of steps) {
    if ('repeat' in step) {
      const first = i;
      for (const inner of step.steps) expectLeaf(decoded[i++], inner);
      const rep = decoded[i++];
      expect(rep.durationType).toBe('repeatUntilStepsCmplt');
      expect(rep.durationValue).toBe(first);
      expect(rep.targetValue).toBe(step.repeat);
    } else {
      expectLeaf(decoded[i++], step);
    }
  }
  expect(decoded).toHaveLength(i);
  decoded.forEach((d, n) => {
    expect(d.messageIndex).toBe(n);
  });
}

describe('sessionToFitWorkout (PLAN-068)', () => {
  it('decodes with the Garmin FIT SDK: file id, workout and the session steps', () => {
    const m = decode(sessionToFitWorkout(cruise) as Uint8Array);
    expect(m.fileIdMesgs).toEqual([
      {
        type: 'workout',
        manufacturer: 'development',
        product: 0,
        timeCreated: new Date('2026-12-20T00:00:00Z'),
      },
    ]);
    expect(m.workoutMesgs).toEqual([
      { sport: 'running', numValidSteps: 5, wktName: '3 x 8 min T w/9' },
    ]);
    expectSteps(m.workoutStepMesgs, cruise.steps ?? []);
    expect(m.workoutStepMesgs.map((s) => s.intensity)).toEqual([
      'warmup',
      'active',
      'recovery',
      undefined,
      'cooldown',
    ]);
  });

  it('encodes a repeat block as repeat_until_steps_cmplt pointing at its first step', () => {
    const m = decode(sessionToFitWorkout(intervals) as Uint8Array);
    expectSteps(m.workoutStepMesgs, intervals.steps ?? []);
    const repeat = m.workoutStepMesgs[3];
    expect(repeat).toMatchObject({
      durationType: 'repeatUntilStepsCmplt',
      durationValue: 1,
      targetValue: 5,
    });
    // A recovery standing still is a FIT rest step.
    expect(m.workoutStepMesgs[2].intensity).toBe('rest');
    expect(m.workoutMesgs[0].numValidSteps).toBe(5);
  });

  it('is byte-identical across runs: no clock, no randomness', () => {
    const a = sessionToFitWorkout(intervals);
    const b = sessionToFitWorkout(structuredClone(intervals));
    expect(Buffer.from(a as Uint8Array).toString('base64')).toBe(
      Buffer.from(b as Uint8Array).toString('base64'),
    );
    // The date is the only time in the file.
    const later = sessionToFitWorkout({ ...intervals, date: '2026-12-21' }) as Uint8Array;
    expect(later).not.toEqual(a);
  });

  it('writes the header and file CRCs of the FIT protocol', () => {
    const bytes = sessionToFitWorkout(cruise) as Uint8Array;
    const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
    expect(bytes[0]).toBe(14);
    expect(String.fromCharCode(...bytes.slice(8, 12))).toBe('.FIT');
    expect(view.getUint32(4, true)).toBe(bytes.length - 16);
    expect(view.getUint16(12, true)).toBe(fitCrc(bytes, 0, 12));
    expect(view.getUint16(bytes.length - 2, true)).toBe(fitCrc(bytes, 0, bytes.length - 2));
    // A CRC over the whole file, its own CRC included, is zero.
    expect(fitCrc(bytes)).toBe(0);
    // FIT CRC-16 check value.
    expect(fitCrc(new TextEncoder().encode('123456789'))).toBe(0xbb3d);
    const corrupt = Uint8Array.from(bytes);
    corrupt[20] ^= 0xff;
    expect(new Decoder(Stream.fromByteArray(Array.from(corrupt))).checkIntegrity()).toBe(false);
  });

  it('gives rest and cross-training days, and sessions without steps, no file', () => {
    expect(sessionToFitWorkout(session({ type: 'rest' }))).toBeNull();
    expect(
      sessionToFitWorkout(session({ type: 'cross_training', steps: cruise.steps })),
    ).toBeNull();
    expect(sessionToFitWorkout(session({ type: 'easy' }))).toBeNull();
    expect(hasFitWorkout(cruise)).toBe(true);
  });

  it('makes a race one open step at race pace', () => {
    const race = session({
      type: 'race',
      title: 'Race day: 10k',
      targetPaceSecPerKm: 250,
      targetDistanceM: 10_000,
    });
    const m = decode(sessionToFitWorkout(race) as Uint8Array);
    expect(m.workoutStepMesgs).toEqual([
      expect.objectContaining({
        messageIndex: 0,
        durationType: 'open',
        targetType: 'speed',
        customTargetValueLow: 4000,
        customTargetValueHigh: 4000,
        intensity: 'active',
      }),
    ]);
    expect(m.workoutStepMesgs[0].durationValue).toBeUndefined();
  });

  it('names the workout from the title in at most 15 ASCII characters', () => {
    expect(fitWorkoutName(session({ type: 'easy', title: 'Easy run' }))).toBe('Easy run');
    expect(fitWorkoutName(session({ type: 'interval', title: '7–8 × 2 min H w/1 min jg' }))).toBe(
      '7-8 x 2 min H w',
    );
    expect(fitWorkoutName(session({ type: 'long', title: '×' }))).toBe('x');
    expect(fitWorkoutName(session({ type: 'long', title: '✓' }))).toBe('long');
    expect(fitWorkoutName(session({ type: 'easy', title: 'Fácil  run' }))).toBe('Fcil run');
  });

  it('names files YYYY-MM-DD-<slug>.fit', () => {
    expect(fitWorkoutFileName(cruise, '2026-12-20')).toBe('2026-12-20-3-x-8-min-t-w-90-s-jg.fit');
    expect(fitWorkoutFileName(cruise, '2026-12-20T07:00:00Z', 1)).toBe(
      '2026-12-20-3-x-8-min-t-w-90-s-jg-2.fit',
    );
  });

  it('needs a date', () => {
    expect(() => sessionToFitWorkout({ ...cruise, date: undefined })).toThrow(/no date/);
    expect(
      fitWorkoutMessages({ ...cruise, date: undefined }, { date: '2026-12-22' })?.fileId
        .timeCreated,
    ).toBe(Date.parse('2026-12-22T00:00:00Z') / 1000 - FIT_EPOCH_OFFSET_SEC);
  });

  it('encodes what fitWorkoutMessages returns', () => {
    const messages = fitWorkoutMessages(intervals);
    expect(messages).not.toBeNull();
    expect(encodeFitWorkout(messages as NonNullable<typeof messages>)).toEqual(
      sessionToFitWorkout(intervals),
    );
  });
});

describe('FIT export of a guardrail-valid plan (PLAN-068 guardrail)', () => {
  it('exports every demo-season session with steps exactly as planned: no step, distance or time added', async () => {
    // The plan `stride plan --demo` and `/plan.ics?demo=true` build, with the guardrails' verdict on it.
    const now = '2026-07-09T08:00:00.000Z';
    const goal = RaceGoal.parse({ distance: '10k', name: '10k' });
    const { plan: p, validation } = await generatePlan({
      profile: DEMO_PROFILE,
      goal,
      weeks: 8,
      startDate: now.slice(0, 10),
      context: buildCoachContext({
        activities: demoHistory(),
        profile: DEMO_PROFILE,
        goal,
        asOfDate: now,
      }),
      activities: demoHistory(),
      currentVdot: demoCurrentVdot(now),
      deps: { nowIso: () => now },
    });
    expect(validation.valid).toBe(true);
    let files = 0;
    for (const week of p.weeks) {
      for (const day of week.days) {
        for (const s of day.sessions) {
          const bytes = sessionToFitWorkout(s, { date: day.date });
          if (!hasFitWorkout(s)) {
            expect(bytes).toBeNull();
            continue;
          }
          files++;
          const m = decode(bytes as Uint8Array);
          if (s.type === 'race') {
            expect(m.workoutStepMesgs).toHaveLength(1);
            continue;
          }
          expectSteps(m.workoutStepMesgs, s.steps ?? []);
          // The watch runs the plan's own load: the leaf steps sum to the session's planned steps.
          const leaves = flattenSteps(s.steps ?? []);
          const plannedCm = leaves.reduce((t, l) => t + Math.round((l.distanceM ?? 0) * 100), 0);
          const plannedMs = leaves.reduce(
            (t, l) => t + (l.distanceM === undefined ? Math.round((l.durationSec ?? 0) * 1000) : 0),
            0,
          );
          let cm = 0;
          let ms = 0;
          const decoded = m.workoutStepMesgs;
          const sum = (from: number, to: number, times: number) => {
            for (let k = from; k < to; k++) {
              const d = decoded[k];
              if (d.durationType === 'distance') cm += (d.durationValue ?? 0) * times;
              if (d.durationType === 'time') ms += (d.durationValue ?? 0) * times;
            }
          };
          let start = 0;
          decoded.forEach((d, k) => {
            if (d.durationType !== 'repeatUntilStepsCmplt') return;
            sum(start, d.durationValue ?? 0, 1);
            sum(d.durationValue ?? 0, k, d.targetValue);
            start = k + 1;
          });
          sum(start, decoded.length, 1);
          expect(cm).toBe(plannedCm);
          expect(ms).toBe(plannedMs);
        }
      }
    }
    expect(files).toBeGreaterThanOrEqual(8);
  });
});

describe('contracts/science-golden/fit-workout.json (PLAN-068)', () => {
  const golden = JSON.parse(
    readFileSync(
      new URL('../../../contracts/science-golden/fit-workout.json', import.meta.url),
      'utf8',
    ),
  ) as {
    cases: Array<{
      name: string;
      input: { session: WorkoutSuggestion };
      output: { base64: string; messages: { steps: unknown[] } } | null;
    }>;
  };

  it.each(golden.cases.map((c) => [c.name, c] as const))(
    '%s: the FIT SDK decodes the pinned file',
    (_, c) => {
      if (c.output === null) {
        expect(sessionToFitWorkout(c.input.session)).toBeNull();
        return;
      }
      const bytes = Uint8Array.from(Buffer.from(c.output.base64, 'base64'));
      expect(sessionToFitWorkout(c.input.session)).toEqual(bytes);
      const m = decode(bytes);
      expect(m.workoutStepMesgs).toHaveLength(c.output.messages.steps.length);
      if (c.input.session.type !== 'race')
        expectSteps(m.workoutStepMesgs, c.input.session.steps ?? []);
    },
  );
});
