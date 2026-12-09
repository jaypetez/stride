/**
 * PLAN-040: plan visual data (workout glyphs, season strip, caps bars, pace
 * ladder, accessible summary). Table tests per function, plus a drift test that
 * ties the caps bars to the guardrail's own cap findings.
 */
import type {
  PlanProgress,
  PlanWeek,
  SimpleStep,
  TrainingPlan,
  WorkoutStep,
  WorkoutSuggestion,
} from '@stride/schemas';
import { RaceGoal } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  CAP_RULES,
  DANIELS_WORKOUT_IDS,
  DANIELS_WORKOUTS,
  danielsVolumeCaps,
  danielsWorkout,
  danielsWorkoutOffered,
  formatMinSec,
  formatPaceRange,
  GLYPH_LEVEL,
  inBracket,
  makeSession,
  paceLadder,
  planA11ySummary,
  qualityLetter,
  seasonSkeleton,
  seasonStrip,
  sessionCapFindings,
  sessionEffectiveCaps,
  sessionWorkVolume,
  weekIntensityVsCaps,
  withSteps,
  workoutGlyph,
} from '../src/coach/index';
import { addDays } from '../src/science/dates';
import { danielsPaces } from '../src/science/index';

const START = '2026-07-13'; // a Monday

const at = (
  intensity: SimpleStep['intensity'],
  amount: { m?: number; sec?: number },
  pace = 300,
  kind: SimpleStep['kind'] = 'work',
): SimpleStep => ({
  kind,
  intensity,
  ...(amount.m !== undefined ? { distanceM: amount.m } : {}),
  ...(amount.sec !== undefined ? { durationSec: amount.sec } : {}),
  paceRange: { fastSecPerKm: pace, slowSecPerKm: pace },
});
const rep = (repeat: number, ...steps: SimpleStep[]): WorkoutStep => ({ repeat, steps });

function weekOf(
  weekNumber: number,
  byDay: Record<number, WorkoutSuggestion[]>,
  extra: Partial<PlanWeek> = {},
): PlanWeek {
  return {
    weekNumber,
    phase: 'build',
    focus: 'test',
    ...extra,
    days: Array.from({ length: 7 }, (_, i) => {
      const date = addDays(START, (weekNumber - 1) * 7 + i);
      const sessions = (byDay[i + 1] ?? [makeSession('rest', 0, 3.33)]).map((s) => ({
        ...s,
        date,
      }));
      return { day: i + 1, date, sessions };
    }),
  };
}

function planOf(weeks: PlanWeek[], goalDate?: string): TrainingPlan {
  return {
    id: 'plan-visuals',
    createdAt: '2026-07-01T00:00:00Z',
    methodology: 'daniels',
    goal: RaceGoal.parse({ distance: '10k', ...(goalDate ? { date: goalDate } : {}) }),
    startDate: START,
    endDate: addDays(START, weeks.length * 7 - 1),
    weeks,
  };
}

/** A 17-week season: phases from the skeleton, one T and one I session, a long run, E days. */
function season17(): TrainingPlan {
  const skeleton = seasonSkeleton(17, { startKm: 50, runsPerWeek: 6, peakKm: 80 });
  const weeks = skeleton.map((s) => {
    const km = s.weeklyKm;
    const t = danielsWorkout('T-A1', { vdot: 50, weeklyKm: km });
    const i = danielsWorkout('I-A1', { vdot: 50, weeklyKm: km });
    const easy = (m: number): WorkoutSuggestion => ({
      ...makeSession('easy', 40, 3.33),
      targetDistanceM: m,
    });
    const long = { ...makeSession('long', 90, 3.33), targetDistanceM: km * 220 };
    const quality = s.danielsPhase === 'I' ? [easy(8000)] : [t];
    const second = s.danielsPhase === 'I' || s.danielsPhase === 'II' ? [easy(8000)] : [i];
    return weekOf(
      s.weekNumber,
      { 2: quality, 3: [easy(8000)], 4: second, 6: [easy(6000)], 7: [long] },
      { danielsPhase: s.danielsPhase, phase: s.phase },
    );
  });
  const last = weeks[16] as PlanWeek;
  const raceDay = last.days[6]?.date as string;
  last.days[6] = {
    day: 7,
    date: raceDay,
    sessions: [{ ...makeSession('race', 40, 3.33), targetDistanceM: 10_000, date: raceDay }],
  };
  return planOf(weeks, raceDay);
}

describe('formatting', () => {
  it.each([
    [0, '0:00'],
    [59.4, '0:59'],
    [59.6, '1:00'],
    [87, '1:27'],
    [334, '5:34'],
    [3600, '60:00'],
  ])('formatMinSec(%s) = %s', (sec, out) => {
    expect(formatMinSec(sec)).toBe(out);
  });
  it('ranges use an en dash and collapse equal ends', () => {
    expect(formatPaceRange(334, 296)).toBe('5:34–4:56');
    expect(formatPaceRange(255, 255.2)).toBe('4:15');
  });
});

describe('workoutGlyph', () => {
  it('returns null without steps', () => {
    expect(workoutGlyph(undefined)).toBeNull();
    expect(workoutGlyph([])).toBeNull();
  });

  it('is identical for identical steps', () => {
    const w = danielsWorkout('I-A1', { vdot: 50, weeklyKm: 60 });
    const copy = JSON.parse(JSON.stringify(w.steps)) as WorkoutStep[];
    expect(workoutGlyph(copy)).toEqual(workoutGlyph(w.steps));
  });

  it('draws width as time and height as the six fixed levels', () => {
    const steps: WorkoutStep[] = [
      at('E', { sec: 600 }, 330, 'warmup'),
      rep(2, at('I', { sec: 180 }, 240), at('jog', { sec: 120 }, 330, 'recovery')),
      at('E', { sec: 600 }, 330, 'cooldown'),
    ];
    const g = workoutGlyph(steps, { width: 64, height: 20 });
    expect(g).not.toBeNull();
    if (!g) return;
    // jog (level 1) and the E cool-down (level 2) differ, so nothing merges: 6 segments.
    expect(g.segments.map((s) => s.zone)).toEqual(['E', 'I', 'recovery', 'I', 'recovery', 'E']);
    expect(g.segments.map((s) => s.level)).toEqual([2, 5, 1, 5, 1, 2]);
    expect(g.durationSec).toBe(1800);
    // 5 gaps of 1 unit, 59 units of bars over 1800 s.
    const widths = g.segments.reduce((a, s) => a + s.w, 0);
    expect(widths).toBeCloseTo(59, 1);
    expect(g.segments[0]?.w).toBeCloseTo((600 / 1800) * 59, 2);
    expect(g.segments[1]?.x).toBeCloseTo(g.segments[0]!.w + 1, 2);
    // Bottom-aligned: level 5 of 6 at height 20 is 16.67 tall.
    expect(g.segments[1]?.h).toBeCloseTo(16.67, 2);
    expect(g.segments[1]?.y).toBeCloseTo(3.33, 2);
    expect(g.segments[1]?.zoneIndex).toBe(3);
    expect(g.segments[2]?.zoneIndex).toBeNull();
    expect(g.d.startsWith('M0 13.33H19.67V20H0Z')).toBe(true);
    expect(g.d.match(/Z/g)?.length).toBe(6);
  });

  it('merges neighbours at the same level and leaves rest undrawn', () => {
    const steps: WorkoutStep[] = [
      at('E', { sec: 300 }),
      at('E', { sec: 300 }),
      at('rest', { sec: 60 }, 300, 'recovery'),
      at('R', { sec: 60 }),
    ];
    const g = workoutGlyph(steps);
    expect(g?.segments.map((s) => [s.zone, s.durationSec])).toEqual([
      ['E', 600],
      ['rest', 60],
      ['R', 60],
    ]);
    expect(g?.d.match(/Z/g)?.length).toBe(2);
  });

  it('falls back to distance when no step has a time', () => {
    const steps: WorkoutStep[] = [
      { kind: 'work', intensity: 'T', distanceM: 3000 },
      { kind: 'work', intensity: 'E', distanceM: 1000 },
    ];
    const g = workoutGlyph(steps, { width: 41, height: 12 });
    expect(g?.durationSec).toBe(0);
    expect(g?.segments.map((s) => s.w)).toEqual([30, 10]);
  });

  it('narrows the gaps when there are very many segments', () => {
    const steps: WorkoutStep[] = [
      rep(60, at('R', { sec: 20 }), at('walk', { sec: 20 }, 300, 'recovery')),
    ];
    const g = workoutGlyph(steps);
    if (!g) throw new Error('glyph');
    expect(g.segments).toHaveLength(120);
    const last = g.segments[119] as { x: number; w: number };
    expect(last.x + last.w).toBeCloseTo(64, 1);
    expect(g.segments.every((s) => s.w > 0)).toBe(true);
  });

  it('draws every library workout at VDOT 50 inside its box', () => {
    for (const id of DANIELS_WORKOUT_IDS) {
      if (!danielsWorkoutOffered(id, 50)) continue;
      const w = danielsWorkout(id, { vdot: 50, weeklyKm: DANIELS_WORKOUTS[id]!.bracket.minKm });
      const g = workoutGlyph(w.steps);
      expect(g, id).not.toBeNull();
      if (!g) continue;
      const end = g.segments[g.segments.length - 1]!;
      expect(end.x + end.w, id).toBeCloseTo(64, 1);
      for (const s of g.segments) {
        expect(s.level, id).toBeGreaterThanOrEqual(0);
        expect(s.level, id).toBeLessThanOrEqual(6);
        expect(s.y + s.h, id).toBeCloseTo(20, 5);
      }
    }
  });

  it('maps every step intensity to a fixed level', () => {
    expect(GLYPH_LEVEL).toEqual({ rest: 0, walk: 1, jog: 1, E: 2, M: 3, T: 4, I: 5, R: 6 });
  });
});

describe('qualityLetter', () => {
  it.each([
    ['T-A1', 'T'],
    ['I-A1', 'I'],
    ['R-A1', 'R'],
    ['STRIDES', null],
  ])('%s -> %s', (id, letter) => {
    expect(qualityLetter(danielsWorkout(id, { vdot: 50, weeklyKm: 60 }))).toBe(letter);
  });
  it('uses the label, then the legacy type, without steps', () => {
    expect(qualityLetter(makeSession('threshold', 40, 3.33))).toBe('T');
    expect(qualityLetter({ ...makeSession('long', 90, 3.33), label: 'M' })).toBe('M');
    expect(qualityLetter(makeSession('easy', 40, 3.33))).toBeNull();
    expect(qualityLetter(makeSession('race', 40, 3.33))).toBeNull();
    expect(qualityLetter(makeSession('rest', 0, 3.33))).toBeNull();
  });
});

describe('seasonStrip', () => {
  const plan = season17();

  it('summarises a 17-week season with bands, letters, today and race week', () => {
    const strip = seasonStrip(plan, undefined, '2026-09-10T07:00:00Z');
    expect(strip.weeks).toHaveLength(17);
    expect(strip.bands.map((b) => b.phase)).toEqual(['I', 'II', 'III', 'IV']);
    expect(strip.bands[0]?.fromWeek).toBe(1);
    expect(strip.bands[3]?.toWeek).toBe(17);
    for (let i = 1; i < strip.bands.length; i++) {
      expect(strip.bands[i]?.fromWeek).toBe((strip.bands[i - 1]?.toWeek ?? 0) + 1);
    }
    // 2026-09-10 is in week 9 (2026-09-07 .. 09-13).
    expect(strip.todayWeek).toBe(9);
    expect(strip.weeks.filter((w) => w.isToday).map((w) => w.weekNumber)).toEqual([9]);
    expect(strip.raceWeek).toBe(17);
    expect(strip.weeks[0]?.qualityLetters).toEqual([]);
    const phaseIII = strip.weeks.find((w) => w.danielsPhase === 'III');
    expect(phaseIII?.qualityLetters).toEqual(['T', 'I']);
    expect(strip.weeks.every((w) => w.completedKm === 0)).toBe(true);
    expect(strip.maxKm).toBe(Math.max(...strip.weeks.map((w) => w.plannedKm)));
  });

  it('counts completed and partial progress in the right week', () => {
    const progress: PlanProgress = {
      planId: plan.id,
      updatedAt: '2026-07-20T00:00:00Z',
      overrides: [],
      entries: [
        {
          key: '2026-07-14.0',
          date: '2026-07-14',
          index: 0,
          status: 'completed',
          actualDistanceM: 8200,
          source: 'matcher',
        },
        {
          key: '2026-07-15.0',
          date: '2026-07-15',
          index: 0,
          status: 'partial',
          actualDistanceM: 4100,
          source: 'matcher',
        },
        { key: '2026-07-16.0', date: '2026-07-16', index: 0, status: 'missed', source: 'matcher' },
        {
          key: '2026-07-21.0',
          date: '2026-07-21',
          index: 0,
          status: 'completed',
          actualDistanceM: 9000,
          source: 'user',
        },
      ],
    };
    const strip = seasonStrip(plan, progress, '2026-07-21');
    expect(strip.weeks[0]?.completedKm).toBe(12.3);
    expect(strip.weeks[1]?.completedKm).toBe(9);
    expect(strip.todayWeek).toBe(2);
  });

  it('has no today week outside the plan and no bands without phases', () => {
    const legacy = planOf([weekOf(1, {}), weekOf(2, {})]);
    const strip = seasonStrip(legacy, undefined, '2025-01-01');
    expect(strip.todayWeek).toBeNull();
    expect(strip.raceWeek).toBeNull();
    expect(strip.bands).toEqual([]);
    expect(strip.weeks[0]?.danielsPhase).toBeNull();
  });
});

describe('weekIntensityVsCaps', () => {
  it('splits the week by zone and reads the caps from the guardrail', () => {
    const t = danielsWorkout('T-A1', { vdot: 50, weeklyKm: 60 });
    const i = danielsWorkout('I-A1', { vdot: 50, weeklyKm: 60 });
    const easy = { ...makeSession('easy', 40, 3.33), targetDistanceM: 10_000 };
    const long = { ...makeSession('long', 90, 3.33), targetDistanceM: 15_000 };
    const week = weekOf(3, { 2: [t], 3: [easy], 4: [i], 5: [easy], 7: [long] });
    const out = weekIntensityVsCaps(week);
    const weeklyM = (t.targetDistanceM ?? 0) + (i.targetDistanceM ?? 0) + 2 * 10_000 + 15_000;
    expect(out.weekNumber).toBe(3);
    expect(out.weekKm).toBe(Math.round(weeklyM / 100) / 10);
    expect(out.zones.map((z) => z.zone)).toEqual(['E', 'M', 'T', 'I', 'R']);
    expect(out.zones.map((z) => z.zoneIndex)).toEqual([0, 1, 2, 3, 4]);
    const share = out.zones.reduce((a, z) => a + z.sharePct, 0);
    expect(share).toBeCloseTo(100, 0);
    const e = out.zones[0]!;
    expect(e.capKm).toBeNull();
    expect(e.status).toBeNull();
    const T = out.zones[2]!;
    expect(T.sessionKm).toBe(Math.round(sessionWorkVolume(t.steps!).T.volumeM / 100) / 10);
    expect(T.capKm).toBe(Math.round(sessionEffectiveCaps(t.steps!, weeklyM).T / 100) / 10);
    // No M work: the base cap, under.
    const M = out.zones[1]!;
    expect(M.sessionKm).toBe(0);
    expect(M.capKm).toBe(Math.round(danielsVolumeCaps(weeklyM).mM / 100) / 10);
    expect(M.status).toBe('under');
    expect(out.long?.km).toBe(15);
    expect(out.long?.capKm).toBe(Math.round(danielsVolumeCaps(weeklyM).longM / 100) / 10);
  });

  it('flags a session over its cap, and near it as at', () => {
    const tOver: WorkoutSuggestion = withSteps(makeSession('threshold', 40, 3.33), [
      at('T', { m: 10_000 }, 255),
    ]);
    const filler = { ...makeSession('easy', 40, 3.33), targetDistanceM: 40_000 };
    const over = weekIntensityVsCaps(weekOf(1, { 2: [tOver], 4: [filler] }));
    expect(over.zones[2]?.status).toBe('over');
    // T cap at 50 km is 5 km, or 20 min steady at 4:15 = 4.7 km: 4.6 km is "at".
    const tAt = withSteps(makeSession('threshold', 40, 3.33), [at('T', { m: 4_600 }, 255)]);
    const near = weekIntensityVsCaps(
      weekOf(1, { 2: [tAt], 4: [{ ...filler, targetDistanceM: 45_400 }] }),
    );
    expect(near.zones[2]?.status).toBe('at');
    expect(near.zones[2]?.capKm).toBe(5);
  });

  it('marks a long run over its time ceiling as over', () => {
    const long = { ...makeSession('long', 160, 3.33), targetDistanceM: 20_000 };
    const filler = { ...makeSession('easy', 40, 3.33), targetDistanceM: 80_000 };
    const out = weekIntensityVsCaps(weekOf(1, { 2: [filler], 7: [long] }));
    expect(out.long?.status).toBe('over');
    expect(out.long?.capSec).toBe(9000);
  });

  it('never drifts from the guardrail: over exactly when sessionCapFindings fires', () => {
    // The zone each cap rule speaks for (irCombined names its zone in the message).
    const zoneOf = (rule: string, message: string): 'M' | 'T' | 'I' | 'R' | undefined => {
      if (rule === CAP_RULES.mCap || rule === CAP_RULES.mTime) return 'M';
      if (rule === CAP_RULES.tCap) return 'T';
      if (rule === CAP_RULES.iCap) return 'I';
      if (rule === CAP_RULES.rCap) return 'R';
      if (rule === CAP_RULES.irCombined) return message.includes(' of I ') ? 'I' : 'R';
      return undefined;
    };
    const ownRules: Record<'M' | 'T' | 'I' | 'R', string[]> = {
      M: [CAP_RULES.mCap, CAP_RULES.mTime],
      T: [CAP_RULES.tCap],
      I: [CAP_RULES.iCap, CAP_RULES.irCombined],
      R: [CAP_RULES.rCap, CAP_RULES.irCombined],
    };
    let overs = 0;
    let checked = 0;
    for (const id of DANIELS_WORKOUT_IDS) {
      const def = DANIELS_WORKOUTS[id]!;
      for (const vdot of [35, 50, 65]) {
        if (!danielsWorkoutOffered(id, vdot)) continue;
        for (const weeklyKm of [30, 50, 80, 120]) {
          // The library session built for its bracket, dropped into a week of `weeklyKm`.
          const w = danielsWorkout(id, {
            vdot,
            weeklyKm: inBracket(def.bracket, weeklyKm) ? weeklyKm : def.bracket.minKm,
          });
          const rest = Math.max(1000, weeklyKm * 1000 - (w.targetDistanceM ?? 0));
          const filler = { ...makeSession('easy', 40, 3.33), targetDistanceM: rest };
          const bars = weekIntensityVsCaps(weekOf(1, { 2: [w], 4: [filler] }));
          const weeklyM = (w.targetDistanceM ?? 0) + rest;
          const findings = sessionCapFindings(w, weeklyM);
          const fired = new Set(findings.map((f) => zoneOf(f.rule, f.message)));
          const rules = new Set(findings.map((f) => f.rule));
          const vol = sessionWorkVolume(w.steps!);
          for (const z of ['M', 'T', 'I', 'R'] as const) {
            const bar = bars.zones.find((x) => x.zone === z)!;
            const ctx = JSON.stringify({ id, vdot, weeklyKm, z, bar, findings });
            // A guardrail finding for the zone always shows as over ...
            if (fired.has(z)) expect(bar.status, ctx).toBe('over');
            // ... and an over bar always has a guardrail finding behind it.
            if (bar.status === 'over') {
              expect(
                ownRules[z].some((r) => rules.has(r)),
                ctx,
              ).toBe(true);
              overs++;
            }
            // The bar's cap is the guardrail's own effective cap.
            if (vol[z].volumeM > 0) {
              expect(bar.capKm, ctx).toBe(
                Math.round(sessionEffectiveCaps(w.steps!, weeklyM)[z] / 100) / 10,
              );
            }
          }
          checked++;
        }
      }
    }
    expect(checked).toBeGreaterThan(500);
    expect(overs).toBeGreaterThan(0);
  });
});

describe('paceLadder', () => {
  it('reproduces the VDOT 50 paces from the README on a shared axis', () => {
    const ladder = paceLadder(50);
    const p = danielsPaces(50);
    expect(ladder.unit).toBe('/km');
    expect(ladder.per400Unit).toBe('/400 m');
    expect(ladder.lanes.map((l) => l.zone)).toEqual(['E', 'M', 'T', 'I', 'R']);
    const [E, M, T, I, R] = ladder.lanes;
    expect(E?.label).toBe('5:34–4:56');
    expect(M?.label).toBe('4:31');
    expect(T?.label).toBe('4:15');
    expect(I?.label).toBe('3:55');
    // Table 5.2 at VDOT 50 prints R 400 as 88 s.
    expect(R?.per400Label).toBe('1:28');
    expect(R?.per400FastSec).toBe(p.splits.repetition.m400);
    expect(I?.per400FastSec).toBe(p.splits.interval.m400);
    expect(T?.per400FastSec).toBe(p.splits.threshold.m400);
    // Positions increase with speed, E is a range, all within [0, 1].
    expect(E!.from).toBeLessThan(E!.to);
    const tos = ladder.lanes.map((l) => l.to);
    expect([...tos].sort((a, b) => a - b)).toEqual(tos);
    for (const l of ladder.lanes) {
      expect(l.from).toBeGreaterThanOrEqual(0);
      expect(l.to).toBeLessThanOrEqual(1);
    }
    expect(ladder.axis.slowSec % 30).toBe(0);
    expect(ladder.axis.fastSec % 30).toBe(0);
    expect(ladder.axis.ticks[0]).toEqual({
      sec: ladder.axis.slowSec,
      label: formatMinSec(ladder.axis.slowSec),
      pos: 0,
    });
    expect(ladder.axis.ticks[ladder.axis.ticks.length - 1]?.pos).toBe(1);
  });

  it.each([30, 40, 60, 70, 85, 95])('VDOT %s, both unit systems, stays ordered', (vdot) => {
    for (const units of ['metric', 'imperial'] as const) {
      const ladder = paceLadder(vdot, units);
      expect(ladder.unit).toBe(units === 'imperial' ? '/mi' : '/km');
      for (let i = 1; i < ladder.lanes.length; i++) {
        expect(ladder.lanes[i]!.fastSec).toBeLessThan(ladder.lanes[i - 1]!.fastSec);
      }
    }
  });

  it('per mile is the per-km pace scaled', () => {
    const km = paceLadder(50, 'metric');
    const mi = paceLadder(50, 'imperial');
    expect(Math.abs(mi.lanes[2]!.fastSec - km.lanes[2]!.fastSec * 1.609344)).toBeLessThanOrEqual(1);
    expect(mi.lanes[2]!.per400Label).toBe(km.lanes[2]!.per400Label);
  });
});

describe('planA11ySummary', () => {
  const plan = season17();
  it.each([
    [
      '2026-07-01',
      undefined,
      'Week 1 of 17 starts 2026-07-13, phase I, 41 km planned, no quality sessions.',
    ],
    [
      '2026-12-31',
      undefined,
      `Plan complete: 17 weeks, ${Math.round(seasonStrip(plan, undefined, '2026-12-31').weeks.reduce((a, w) => a + w.plannedKm, 0))} km planned.`,
    ],
  ])('asOf %s', (asOf, progress, sentence) => {
    expect(planA11ySummary(plan, progress, asOf)).toBe(sentence);
  });

  it('names the current week with phase, km done and quality sessions', () => {
    const strip = seasonStrip(plan, undefined, '2026-09-10');
    const w9 = strip.weeks[8]!;
    const progress: PlanProgress = {
      planId: plan.id,
      updatedAt: '2026-09-10T00:00:00Z',
      overrides: [],
      entries: [
        {
          key: '2026-09-08.0',
          date: '2026-09-08',
          index: 0,
          status: 'completed',
          actualDistanceM: 12_400,
          source: 'matcher',
        },
      ],
    };
    expect(planA11ySummary(plan, progress, '2026-09-10')).toBe(
      `Week 9 of 17, phase ${w9.danielsPhase}, 12 of ${Math.round(w9.plannedKm)} km done, ${w9.qualityLetters.length === 2 ? 'two quality sessions' : w9.qualityLetters.length === 1 ? 'one quality session' : 'no quality sessions'}.`,
    );
  });

  it('marks the race week and speaks miles', () => {
    const s = planA11ySummary(plan, undefined, '2026-11-05', 'imperial');
    expect(s.startsWith('Week 17 of 17')).toBe(true);
    expect(s).toContain(' mi planned');
    expect(s.endsWith(', race week.')).toBe(true);
  });

  it('handles an empty plan', () => {
    expect(planA11ySummary(planOf([]), undefined, '2026-07-13')).toBe('The plan has no weeks.');
  });
});
