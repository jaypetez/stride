import { type SimpleStep, type Units, WorkoutSuggestion } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  breaksBoutLimit,
  DANIELS_WORKOUT_IDS,
  DANIELS_WORKOUTS,
  type DanielsWorkoutFamily,
  danielsWorkout,
  danielsWorkoutOffered,
  describeSteps,
  flattenSteps,
  I_BOUT_LIMIT_SEC,
  inBracket,
  R_BOUT_LIMIT_SEC,
  resolveRange,
  sessionTotals,
  stepAmount,
  workoutsFor,
} from '../src/coach/index';
import { danielsPaces, thresholdSpeedFromVdot } from '../src/science/index';

const FAMILIES: DanielsWorkoutFamily[] = ['M', 'T', 'I', 'R', 'combo', 'strides'];

function workSteps(w: WorkoutSuggestion): SimpleStep[] {
  return flattenSteps(w.steps ?? []).filter((s) => s.kind === 'work');
}

describe('DANIELS_WORKOUTS catalogue', () => {
  it('has at least 40 entries spanning every family', () => {
    expect(DANIELS_WORKOUT_IDS.length).toBeGreaterThanOrEqual(40);
    expect(Object.keys(DANIELS_WORKOUTS)).toEqual(DANIELS_WORKOUT_IDS);
    for (const family of FAMILIES) {
      expect(Object.values(DANIELS_WORKOUTS).some((d) => d.family === family)).toBe(true);
    }
  });

  it('cites the table id in every table entry', () => {
    const table: Partial<Record<DanielsWorkoutFamily, string>> = {
      M: '4.1',
      T: '4.2',
      I: '4.3',
      R: '4.4',
    };
    for (const def of Object.values(DANIELS_WORKOUTS)) {
      expect(def.source).toMatch(/^DRF4 /);
      const t = table[def.family];
      if (t && !def.id.includes('CRUISE')) {
        expect(def.source).toBe(`DRF4 Table ${t} ${def.id.slice(2)}`);
      }
    }
  });
});

describe('danielsWorkout: every library id', () => {
  it.each(DANIELS_WORKOUT_IDS.filter((id) => danielsWorkoutOffered(id, 50)))('%s', (id) => {
    const def = DANIELS_WORKOUTS[id];
    const weeklyKm = def.bracket.minKm;
    const w = danielsWorkout(id, { vdot: 50, weeklyKm });
    expect(WorkoutSuggestion.parse(w)).toEqual(w);
    expect(w.libraryId).toBe(id);
    expect(w.source).toBe(def.source);
    expect(w.type).toBe(def.type);
    expect(w.label).toBe(def.label);
    expect(w.vdot).toBe(50);
    expect(w.thresholdSpeedMps).toBe(thresholdSpeedFromVdot(50));
    expect(w.description).toBe(describeSteps(w.steps ?? []));

    const totals = sessionTotals(w.steps ?? []);
    expect(w.targetDistanceM).toBe(totals.distanceM);
    expect(w.targetDurationSec).toBe(totals.durationSec);
    expect(totals.distanceM).toBeGreaterThan(0);

    // Paces come from danielsPaces, whole s/km.
    const p = danielsPaces(50);
    const pace = {
      M: Math.round(p.marathon.secPerKm),
      T: Math.round(p.threshold.secPerKm),
      I: Math.round(p.interval.secPerKm),
      R: Math.round(p.repetition.secPerKm),
    };
    const easy = {
      fastSecPerKm: Math.round(p.easy.fast.secPerKm),
      slowSecPerKm: Math.round(p.easy.slow.secPerKm),
    };
    for (const step of flattenSteps(w.steps ?? [])) {
      if (step.intensity === 'E' || step.intensity === 'jog') {
        expect(step.paceRange).toEqual(easy);
      } else {
        const sec = pace[step.intensity as keyof typeof pace];
        expect(step.paceRange).toEqual({ fastSecPerKm: sec, slowSecPerKm: sec });
      }
    }

    // Default warm-up: 10 min E + strides; and a 10 min E cool-down.
    const flat = flattenSteps(w.steps ?? []);
    if (def.warmup) {
      expect(flat[0]).toMatchObject({ kind: 'warmup', intensity: 'E', durationSec: 600 });
      expect(flat.at(-1)).toMatchObject({ kind: 'cooldown', intensity: 'E', durationSec: 600 });
    }
    expect(workSteps(w).length).toBeGreaterThan(0);
  });

  it('describes in the requested units (road miles stay miles in imperial)', () => {
    const metric = danielsWorkout('COMBO-SPLITM', { vdot: 50, weeklyKm: 120 });
    const imperial = danielsWorkout('COMBO-SPLITM', {
      vdot: 50,
      weeklyKm: 120,
      units: 'imperial',
    });
    expect(imperial.description).toBe('1 mi E + 8 mi M + 1 mi E + 6 mi M + 1 mi E');
    expect(metric.description).toBe('1.5 km E + 13 km M + 1.5 km E + 9.5 km M + 1.5 km E');
    // Track reps are the same distance in both systems.
    const a = danielsWorkout('I-C3', { vdot: 50, weeklyKm: 70 });
    const b = danielsWorkout('I-C3', { vdot: 50, weeklyKm: 70, units: 'imperial' });
    expect(a.steps).toEqual(b.steps);
  });

  it('rejects an unknown id, a bad weekly volume and a NaN VDOT', () => {
    expect(() => danielsWorkout('X-1', { vdot: 50, weeklyKm: 50 })).toThrow(RangeError);
    expect(() => danielsWorkout('T-A1', { vdot: 50, weeklyKm: -1 })).toThrow(RangeError);
    expect(() => danielsWorkout('T-A1', { vdot: 50, weeklyKm: Number.NaN })).toThrow(RangeError);
    expect(() => danielsWorkout('T-A1', { vdot: Number.NaN, weeklyKm: 50 })).toThrow(RangeError);
  });

  it('clamps an out-of-table VDOT like danielsPaces', () => {
    expect(danielsWorkout('T-A1', { vdot: 92, weeklyKm: 50 }).vdot).toBe(85);
  });
});

describe('bracket eligibility (workoutsFor)', () => {
  it.each([
    ['T', 50, ['T-A1']],
    ['T', 70, ['T-B1', 'T-B2', 'T-B3', 'T-B4', 'T-B5', 'T-B6']],
    ['T', 90, ['T-B1', 'T-B2', 'T-B3', 'T-B4', 'T-B5', 'T-B6', 'T-CRUISE-1MI']],
    ['I', 30, ['I-A1', 'I-A2', 'I-A3', 'I-A4']],
    ['I', 48, ['I-B1', 'I-B2', 'I-B3', 'I-B4', 'I-B5']],
    ['I', 73, ['I-C1', 'I-C2', 'I-C3', 'I-C4', 'I-C5']],
    ['I', 200, ['I-E1', 'I-E2', 'I-E3']],
    ['R', 40, ['R-A1', 'R-A4', 'R-A5']],
    ['R', 60, ['R-B1', 'R-B4']],
    ['M', 120, ['M-C1', 'M-C2', 'M-C3', 'M-E1', 'M-E2', 'M-E3', 'M-E4']],
    ['strides', 0, ['STRIDES']],
  ] as const)('%s at %d km/week', (family, km, ids) => {
    expect(workoutsFor(family, km)).toEqual(ids);
  });

  it('puts every weekly volume in exactly one column of Tables 4.2-4.4', () => {
    for (const family of ['T', 'I', 'R'] as const) {
      for (let km = 0; km <= 250; km += 0.5) {
        const columns = new Set(
          Object.values(DANIELS_WORKOUTS)
            .filter((d) => d.family === family && !d.id.includes('CRUISE'))
            .filter((d) => inBracket(d.bracket, km))
            .map((d) => d.id.split('-')[1]?.[0]),
        );
        expect(columns.size, `${family} at ${km} km`).toBe(1);
      }
    }
  });

  it('with a VDOT, leaves out sessions the R bout limit rules out', () => {
    expect(workoutsFor('R', 90)).toEqual(['R-D1', 'R-D6', 'R-D7', 'R-D12']);
    expect(workoutsFor('R', 90, { vdot: 45 })).toEqual(['R-D1', 'R-D6']);
    expect(workoutsFor('R', 90, { vdot: 60 })).toEqual(['R-D1', 'R-D6', 'R-D7']);
    expect(workoutsFor('R', 90, { vdot: 80 })).toEqual(['R-D1', 'R-D6', 'R-D7', 'R-D12']);
  });
});

describe('range resolution', () => {
  it('takes the lower count below the bracket midpoint, else the upper', () => {
    const repsAt = (id: string, weeklyKm: number) => {
      const w = danielsWorkout(id, { vdot: 50, weeklyKm });
      const block = (w.steps ?? []).find(
        (s) => 'repeat' in s && s.steps[0]?.kind === 'work' && s.steps[0].intensity !== 'R',
      );
      return block && 'repeat' in block ? block.repeat : undefined;
    };
    // T-B1 5-6 × 6 min, bracket 66-114 (midpoint 90).
    expect(repsAt('T-B1', 66)).toBe(5);
    expect(repsAt('T-B1', 89.9)).toBe(5);
    expect(repsAt('T-B1', 90)).toBe(6);
    // I-E1 6-8 × 1000 m, bracket 90-114 (open-ended): 8 above the table too.
    expect(repsAt('I-E1', 90)).toBe(6);
    expect(repsAt('I-E1', 110)).toBe(8);
    expect(repsAt('I-E1', 160)).toBe(8);
  });

  it('resolves time ranges the same way', () => {
    const bracket = { minKm: 80, maxKm: 138 };
    expect(resolveRange([30, 60], bracket, 100)).toBe(30);
    expect(resolveRange([30, 60], bracket, 109)).toBe(60);
    expect(resolveRange(7, bracket, 0)).toBe(7);
    const tlt = (km: number) =>
      flattenSteps(danielsWorkout('COMBO-TLT', { vdot: 50, weeklyKm: km }).steps ?? []).find(
        (s) => s.kind === 'steady',
      )?.durationSec;
    expect(tlt(80)).toBe(1800);
    expect(tlt(120)).toBe(3600);
  });
});

describe('bout limits', () => {
  it('turns 1000 m I reps at VDOT 35 into 4-5 min H reps', () => {
    const w = danielsWorkout('I-D1', { vdot: 35, weeklyKm: 80 });
    const work = workSteps(w).filter((s) => s.intensity === 'I');
    expect(work).toHaveLength(5);
    for (const s of work) {
      expect(s.distanceM).toBeUndefined();
      expect(s.durationSec).toBeGreaterThanOrEqual(240);
      expect(s.durationSec).toBeLessThanOrEqual(300);
      expect(s.note).toMatch(/^H/);
    }
    // From VDOT 37 Table 5.2 prints the 1000 m split, so the distance stays.
    const at40 = workSteps(danielsWorkout('I-D1', { vdot: 40, weeklyKm: 80 })).filter(
      (s) => s.intensity === 'I',
    );
    expect(at40.every((s) => s.distanceM === 1000)).toBe(true);
  });

  it('runs D3 mile reps as 5 min H below VDOT 66', () => {
    const intervalOf = (vdot: number) =>
      workSteps(danielsWorkout('I-D3', { vdot, weeklyKm: 80 })).filter(
        (s) => s.intensity === 'I',
      )[0];
    expect(intervalOf(50)).toMatchObject({ durationSec: 300 });
    expect(intervalOf(70)).toMatchObject({ distanceM: 1609.344 });
  });

  it('does not offer 600 m R reps at VDOT 45', () => {
    expect(breaksBoutLimit('R', 600, 45)).toBe(true);
    expect(danielsWorkoutOffered('R-D7', 45)).toBe(false);
    expect(() => danielsWorkout('R-D7', { vdot: 45, weeklyKm: 90 })).toThrow(/not offered/);
    expect(danielsWorkoutOffered('R-D7', 56)).toBe(true);
  });

  it('never prescribes an I bout over 5 min or an R bout over 2 min (VDOT 30-85)', () => {
    for (let vdot = 30; vdot <= 85; vdot += 0.5) {
      for (const id of DANIELS_WORKOUT_IDS) {
        if (!danielsWorkoutOffered(id, vdot)) continue;
        const def = DANIELS_WORKOUTS[id];
        const w = danielsWorkout(id, { vdot, weeklyKm: def.bracket.minKm });
        for (const s of workSteps(w)) {
          const sec = stepAmount(s).durationSec;
          if (s.intensity === 'I')
            expect(sec, `${id} @${vdot}`).toBeLessThanOrEqual(I_BOUT_LIMIT_SEC);
          if (s.intensity === 'R')
            expect(sec, `${id} @${vdot}`).toBeLessThanOrEqual(R_BOUT_LIMIT_SEC);
        }
      }
    }
  });
});

describe('determinism', () => {
  it('returns identical output for identical input', () => {
    for (const id of DANIELS_WORKOUT_IDS) {
      if (!danielsWorkoutOffered(id, 47.3)) continue;
      const opts = { vdot: 47.3, weeklyKm: 77 };
      expect(danielsWorkout(id, opts)).toEqual(danielsWorkout(id, opts));
    }
  });

  it('snapshots every library id at VDOT 40, 50, 60 in km and miles', () => {
    const out: Record<string, string> = {};
    for (const units of ['metric', 'imperial'] as Units[]) {
      for (const vdot of [40, 50, 60]) {
        for (const id of DANIELS_WORKOUT_IDS) {
          const key = `${id} @${vdot} ${units}`;
          if (!danielsWorkoutOffered(id, vdot)) {
            out[key] = 'not offered';
            continue;
          }
          const w = danielsWorkout(id, {
            vdot,
            weeklyKm: DANIELS_WORKOUTS[id].bracket.minKm,
            units,
          });
          out[key] =
            `${w.description} | ${w.targetDistanceM} m ${w.targetDurationSec} s | ` +
            `${w.targetPaceSecPerKm} s/km`;
        }
      }
    }
    expect(out).toMatchSnapshot();
  });
});
