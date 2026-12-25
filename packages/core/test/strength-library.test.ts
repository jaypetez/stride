import { describe, expect, it } from 'vitest';
import {
  buildStrengthSession,
  STRENGTH_EQUIPMENT,
  STRENGTH_EXERCISES,
  STRENGTH_MINUTES,
  STRENGTH_PHASES,
  STRENGTH_ROUTINES,
  type StrengthSession,
  type StrengthSessionSpec,
  strengthExercise,
  strengthSession,
  strengthSteps,
} from '../src/coach/index';

const SPECS: StrengthSessionSpec[] = STRENGTH_PHASES.flatMap((phase) =>
  STRENGTH_EQUIPMENT.flatMap((equipment) =>
    STRENGTH_MINUTES.flatMap((minutes) =>
      (['a', 'b'] as const).flatMap((variant) =>
        [false, true].map((intro) => ({ phase, equipment, minutes, variant, intro })),
      ),
    ),
  ),
);

const sets = (s: StrengthSession) =>
  s.items.filter((i) => !i.warmup).reduce((n, i) => n + i.sets, 0);

describe('strength library', () => {
  it('has unique ids and complete, one-line texts', () => {
    expect(new Set(STRENGTH_EXERCISES.map((e) => e.id)).size).toBe(STRENGTH_EXERCISES.length);
    for (const e of STRENGTH_EXERCISES) {
      for (const text of [
        e.name,
        e.cue,
        e.easier.name,
        e.easier.cue,
        e.harder.name,
        e.harder.cue,
      ]) {
        expect(text.trim().length, e.id).toBeGreaterThan(3);
        expect(text.length, `${e.id}: ${text}`).toBeLessThanOrEqual(100);
      }
      expect(new Set([e.name, e.easier.name, e.harder.name]).size, e.id).toBe(3);
    }
  });

  it('uses every exercise somewhere', () => {
    const used = new Set(
      [...SPECS.map(buildStrengthSession), ...STRENGTH_ROUTINES].flatMap((s) =>
        s.items.map((i) => i.exerciseId),
      ),
    );
    expect(STRENGTH_EXERCISES.map((e) => e.id).filter((id) => !used.has(id))).toEqual([]);
  });

  it('never promises fewer injuries', () => {
    expect(JSON.stringify([STRENGTH_EXERCISES, STRENGTH_ROUTINES])).not.toMatch(/injur|prevent/i);
  });

  it('fits the chosen length and fills most of it', () => {
    for (const spec of SPECS) {
      const s = buildStrengthSession(spec);
      const eased = spec.intro || spec.phase === 'light';
      const cap = (eased ? Math.min(spec.minutes, 20) : spec.minutes) * 60;
      expect(s.estimatedSec, s.id).toBeLessThanOrEqual(cap);
      // A light week is meant to be short.
      const least = spec.phase === 'light' ? 0.5 : 0.6;
      expect(s.estimatedSec, s.id).toBeGreaterThanOrEqual(cap * least);
      expect(s.items.filter((i) => !i.warmup).length, s.id).toBeGreaterThanOrEqual(2);
      expect(new Set(s.items.map((i) => i.exerciseId)).size, s.id).toBe(s.items.length);
      for (const i of s.items) expect((i.reps === null) !== (i.seconds === null), s.id).toBe(true);
    }
  });

  it('reads every session and routine back from its id', () => {
    for (const spec of SPECS) {
      const s = buildStrengthSession(spec);
      expect(strengthSession(s.id)).toEqual(s);
    }
    for (const r of STRENGTH_ROUTINES) expect(strengthSession(r.id)).toEqual(r);
    for (const id of [
      '',
      'strength',
      'strength.build.gym.15.a',
      'strength.build.gym.20.c',
      'x.y',
    ]) {
      expect(strengthSession(id), id).toBeNull();
    }
    expect(strengthSession('strength.build.gym.20.a.extra')).toBeNull();
    expect(() => strengthExercise('nope')).toThrow('unknown strength exercise');
  });

  it('is easier in the first weeks, in a taper and at peak', () => {
    for (const spec of SPECS.filter((s) => !s.intro)) {
      const normal = buildStrengthSession(spec);
      const intro = buildStrengthSession({ ...spec, intro: true });
      expect(intro.estimatedSec, intro.id).toBeLessThanOrEqual(spec.minutes * 60);
      expect(
        intro.items.some((i) => i.exerciseId === 'ankle-hops'),
        intro.id,
      ).toBe(false);
      for (const i of intro.items) {
        const same = normal.items.find((n) => n.exerciseId === i.exerciseId);
        if (same) expect(i.sets, `${intro.id} ${i.exerciseId}`).toBeLessThanOrEqual(same.sets);
      }
      if (spec.phase === 'build' && spec.minutes === 35) {
        expect(sets(buildStrengthSession({ ...spec, phase: 'light' }))).toBeLessThan(sets(normal));
      }
    }
  });

  it('walks a session in steps: both sides of a set, then a rest, none at the end', () => {
    const s = buildStrengthSession({
      phase: 'foundation',
      equipment: 'none',
      minutes: 10,
      variant: 'b',
      intro: false,
    });
    const steps = strengthSteps(s);
    const lunge = s.items.findIndex((i) => i.exerciseId === 'split-squat');
    expect(
      steps.filter((x) => x.item === lunge).map((x) => `${x.kind} ${x.set} ${x.side}`),
    ).toEqual([
      'work 1 left',
      'work 1 right',
      'rest 1 null',
      'work 2 left',
      'work 2 right',
      'rest 2 null',
    ]);
    expect(steps[steps.length - 1].kind).toBe('work');
    expect(strengthSteps({ items: [] })).toEqual([]);
  });
});
