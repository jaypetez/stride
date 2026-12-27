import {
  type PlanWeek,
  type SimpleStep,
  type WorkoutSuggestion,
  WorkoutSuggestion as WorkoutSuggestionSchema,
} from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  applyTaper,
  cutQualitySession,
  danielsWorkout,
  flattenSteps,
  goalRaceSession,
  makeSession,
  RACE_WEEK_LAST_Q_DAYS_OUT,
  type RaceImportance,
  raceWeek,
  raceWeekAround,
  SHORT_RACE_LONG_RUN_CAP_MIN,
  TAPER_MAX_DAYS,
  TAPER_MEAN_CUT_MAX,
  TAPER_MEAN_CUT_MIN,
  TAPER_MIN_RUN_FREQUENCY,
  TAPER_QUALITY_CUT_MAX,
  TAPER_QUALITY_CUT_MIN,
  taperDistanceClass,
  taperLengthDays,
  taperSummaryOf,
  taperWeekCount,
  taperWeekCuts,
  weekRuns,
  weekVolumeKm,
  workSec,
} from '../src/coach/index';
import { danielsPaces, easyDaysBeforeRace, predictRaceTimeSec } from '../src/science/index';
import { trainingBlock } from './taper-block';

const QUALITY = new Set(['tempo', 'threshold', 'interval', 'repetition']);
const sessionsOf = (w: PlanWeek) => w.days.flatMap((d) => d.sessions);
const dayOf = (w: PlanWeek, day: number) => w.days.find((d) => d.day === day)?.sessions[0];
const workPaces = (s: WorkoutSuggestion) =>
  flattenSteps(s.steps ?? [])
    .filter((x: SimpleStep) => x.kind === 'work')
    .map((x) => x.paceRange);

describe('taperLengthDays', () => {
  it('5k 7, 10k 10, half 14; marathon 21 for a block >= 12 weeks, else 14', () => {
    expect(taperLengthDays('5k', 10)).toBe(7);
    expect(taperLengthDays('10k', 10)).toBe(10);
    expect(taperLengthDays('half', 12)).toBe(14);
    expect(taperLengthDays('marathon', 16)).toBe(21);
    expect(taperLengthDays('marathon', 12)).toBe(21);
    expect(taperLengthDays('marathon', 11)).toBe(14);
  });

  it('is never longer than 21 days nor the block', () => {
    for (const d of ['5k', '10k', 'half', 'marathon'] as const) {
      for (let weeks = 1; weeks <= 30; weeks++) {
        const days = taperLengthDays(d, weeks);
        expect(days).toBeLessThanOrEqual(TAPER_MAX_DAYS);
        expect(days).toBeLessThanOrEqual(weeks * 7);
      }
    }
    expect(taperLengthDays('marathon', 1)).toBe(7);
    expect(taperLengthDays('half', 1)).toBe(7);
  });

  it('classes custom distances (15K–30K with the half, DRF4 ch. 15)', () => {
    expect(taperDistanceClass(5000)).toBe('5k');
    expect(taperDistanceClass(8000)).toBe('10k');
    expect(taperDistanceClass(15_000)).toBe('half');
    expect(taperDistanceClass(30_000)).toBe('half');
    expect(taperDistanceClass(30_001)).toBe('marathon');
    expect(taperDistanceClass('custom')).toBe('10k');
    expect(taperLengthDays(25_000, 12)).toBe(14);
    expect(() => taperDistanceClass(0)).toThrow(RangeError);
    expect(() => taperLengthDays('5k', 0)).toThrow(RangeError);
    expect(() => taperLengthDays('5k', 2.5)).toThrow(RangeError);
  });
});

describe('taperWeekCuts', () => {
  it('3 weeks −25/−45/−60%, 2 weeks −40/−60%, 1 week −50%', () => {
    expect(taperWeekCuts(21).map((c) => c.cut)).toEqual([0.25, 0.45, 0.6]);
    expect(taperWeekCuts(14).map((c) => c.cut)).toEqual([0.4, 0.6]);
    expect(taperWeekCuts(7).map((c) => c.cut)).toEqual([0.5]);
    expect(taperWeekCount(10)).toBe(2);
  });

  it('a partial first week spreads its cut over the whole week', () => {
    const [first, last] = taperWeekCuts(10);
    expect(first).toMatchObject({ taperDays: 3, cut: 0.4 });
    expect(first?.weekCut).toBeCloseTo((0.4 * 3) / 7, 12);
    expect(last).toMatchObject({ taperDays: 7, cut: 0.6, weekCut: 0.6 });
  });

  it("every taper length's window-weighted mean cut is inside Bosquet's 41–60%", () => {
    for (const lengthDays of [7, 10, 14, 21]) {
      const cuts = taperWeekCuts(lengthDays);
      const mean = cuts.reduce((a, c) => a + c.cut * c.taperDays, 0) / lengthDays;
      expect(mean).toBeGreaterThanOrEqual(TAPER_MEAN_CUT_MIN);
      expect(mean).toBeLessThanOrEqual(TAPER_MEAN_CUT_MAX);
    }
    expect(() => taperWeekCuts(0)).toThrow(RangeError);
    expect(() => taperWeekCuts(22)).toThrow(RangeError);
  });
});

describe('applyTaper: volume', () => {
  it('marathon, 16-week block: a 21-day taper at −25/−45/−60%', () => {
    const block = trainingBlock({ weeks: 16, distance: 'marathon', vdot: 50 });
    const r = applyTaper(block, { distance: 'marathon', blockWeeks: 16 });
    expect(r.summary.lengthDays).toBe(21);
    expect(r.summary.weeks.map((w) => w.weekNumber)).toEqual([14, 15, 16]);
    const cuts = r.summary.weeks.map((w) => w.cut);
    for (const [got, want] of cuts.map((c, i) => [c, [0.25, 0.45, 0.6][i]] as const)) {
      expect(got).toBeCloseTo(want as number, 2);
    }
    expect(r.summary.meanCut).toBeGreaterThanOrEqual(TAPER_MEAN_CUT_MIN);
    expect(r.summary.meanCut).toBeLessThanOrEqual(TAPER_MEAN_CUT_MAX);
    expect(r.weeks.slice(13).every((w) => w.phase === 'taper')).toBe(true);
    // The weeks before the taper are untouched.
    expect(r.weeks.slice(0, 13)).toEqual(block.slice(0, 13));
  });

  it('5k: a 7-day taper at −50%', () => {
    const block = trainingBlock({ weeks: 8, distance: '5k', vdot: 50 });
    const r = applyTaper(block, { distance: '5k', blockWeeks: 8 });
    expect(r.summary.lengthDays).toBe(7);
    expect(r.summary.weeks).toHaveLength(1);
    expect(r.summary.weeks[0]?.cut).toBeCloseTo(0.5, 2);
  });

  it('10k: 10 days, the first week cut over 3 days; half: 14 days at −40/−60%', () => {
    const tenK = applyTaper(trainingBlock({ weeks: 10, distance: '10k', vdot: 50 }), {
      distance: '10k',
      blockWeeks: 10,
    });
    expect(tenK.summary.lengthDays).toBe(10);
    expect(tenK.summary.weeks.map((w) => w.taperDays)).toEqual([3, 7]);
    expect(tenK.summary.weeks[0]?.cut).toBeCloseTo((0.4 * 3) / 7, 2);
    // Window-weighted: (3 × 40% + 7 × 60%) / 10 = 54%, give or take the race-week Q share.
    expect(tenK.summary.meanCut).toBeCloseTo((3 * 0.4 + 7 * 0.6) / 10, 1);
    const half = applyTaper(trainingBlock({ weeks: 12, distance: 'half', vdot: 50 }), {
      distance: 'half',
      blockWeeks: 12,
    });
    expect(half.summary.weeks[0]?.cut).toBeCloseTo(0.4, 2);
    // Race week aims at −60%, but Daniels' Q (3 × 1 mile T) and two-thirds L come
    // first and E days keep 10 min, so a moderate-volume half cuts a little less.
    expect(half.summary.weeks[1]?.cut).toBeGreaterThan(0.5);
    expect(half.summary.weeks[1]?.cut).toBeLessThanOrEqual(0.6 + 1e-3);
    expect(half.summary.meanCut).toBeGreaterThanOrEqual(TAPER_MEAN_CUT_MIN);
  });

  it('is strictly progressive, even after a deload week', () => {
    // 15 weeks: week 12 is a recovery week right before the 3-week taper.
    const block = trainingBlock({ weeks: 15, distance: 'marathon', vdot: 50 });
    expect(block[11]?.phase).toBe('recovery');
    const r = applyTaper(block, { distance: 'marathon', blockWeeks: 15 });
    const vols = [r.summary.preTaperKm as number, ...r.summary.weeks.map((w) => w.volumeKm)];
    for (let i = 1; i < vols.length; i++) {
      expect(vols[i]).toBeLessThan(vols[i - 1] as number);
    }
  });

  it('keeps at least 80% of the normal runs every taper week', () => {
    for (const distance of ['5k', '10k', 'half', 'marathon'] as const) {
      for (const runDaysPerWeek of [3, 4, 5, 6]) {
        const block = trainingBlock({ weeks: 16, distance, vdot: 50, prefs: { runDaysPerWeek } });
        const r = applyTaper(block, { distance, blockWeeks: 16 });
        for (const w of r.summary.weeks) {
          expect(w.runs).toBeGreaterThanOrEqual(TAPER_MIN_RUN_FREQUENCY * r.summary.normalRuns);
        }
      }
    }
  });

  it('is deterministic and never mutates its input', () => {
    const block = trainingBlock({ weeks: 12, distance: 'half', vdot: 50, library: true });
    const copy = structuredClone(block);
    const a = applyTaper(block, { distance: 'half', blockWeeks: 12 });
    const b = applyTaper(block, { distance: 'half', blockWeeks: 12 });
    expect(a).toEqual(b);
    expect(block).toEqual(copy);
    for (const s of a.weeks.flatMap(sessionsOf)) {
      expect(WorkoutSuggestionSchema.parse(s)).toEqual(s);
    }
  });

  it('measures the plan back with taperSummaryOf', () => {
    const block = trainingBlock({ weeks: 16, distance: 'marathon', vdot: 50 });
    const r = applyTaper(block, { distance: 'marathon', blockWeeks: 16 });
    expect(taperSummaryOf(r.weeks, { distance: 'marathon', blockWeeks: 16 })).toEqual(r.summary);
  });

  it('throws on an empty block', () => {
    expect(() => applyTaper([], { distance: '5k', blockWeeks: 1 })).toThrow(RangeError);
  });
});

describe('applyTaper: intensity kept', () => {
  it('quality paces are unchanged and their work is cut 40–60% (library sessions)', () => {
    for (const distance of ['half', 'marathon'] as const) {
      const block = trainingBlock({ weeks: 16, distance, vdot: 55, library: true });
      const r = applyTaper(block, { distance, blockWeeks: 16 });
      const taper = r.summary.weeks.slice(0, -1); // race week is rebuilt from the Daniels table
      let checked = 0;
      for (const tw of taper) {
        const before = block[tw.weekNumber - 1] as PlanWeek;
        const after = r.weeks[tw.weekNumber - 1] as PlanWeek;
        for (const d of before.days) {
          const s0 = d.sessions[0] as WorkoutSuggestion;
          if (!QUALITY.has(s0.type)) continue;
          const s1 = dayOf(after, d.day) as WorkoutSuggestion;
          const cut = 1 - workSec(s1.steps ?? []) / workSec(s0.steps ?? []);
          expect(cut).toBeGreaterThanOrEqual(TAPER_QUALITY_CUT_MIN - 0.02);
          expect(cut).toBeLessThanOrEqual(TAPER_QUALITY_CUT_MAX + 0.02);
          expect(new Set(workPaces(s1).map((p) => JSON.stringify(p)))).toEqual(
            new Set(workPaces(s0).map((p) => JSON.stringify(p))),
          );
          expect(s1.targetPaceSecPerKm).toBe(s0.targetPaceSecPerKm);
          checked++;
        }
      }
      expect(checked).toBeGreaterThan(0);
    }
  });

  it('legacy quality sessions keep their pace and lose 40–60% of their minutes', () => {
    const block = trainingBlock({ weeks: 16, distance: 'marathon', vdot: 50 });
    const r = applyTaper(block, { distance: 'marathon', blockWeeks: 16 });
    for (const wn of [14, 15]) {
      for (const d of (block[wn - 1] as PlanWeek).days) {
        const s0 = d.sessions[0] as WorkoutSuggestion;
        if (!QUALITY.has(s0.type)) continue;
        const s1 = dayOf(r.weeks[wn - 1] as PlanWeek, d.day) as WorkoutSuggestion;
        expect(s1.type).toBe(s0.type);
        expect(s1.targetPaceSecPerKm).toBe(s0.targetPaceSecPerKm);
        const cut = 1 - (s1.targetDurationSec ?? 0) / (s0.targetDurationSec ?? 1);
        expect(cut).toBeGreaterThanOrEqual(TAPER_QUALITY_CUT_MIN - 0.01);
        expect(cut).toBeLessThanOrEqual(TAPER_QUALITY_CUT_MAX + 0.01);
      }
    }
  });

  it('cutQualitySession drops whole reps when that lands in 40–60%, else shortens reps too', () => {
    const fiveReps = danielsWorkout('T-B1', { vdot: 50, weeklyKm: 66 }); // 5 × 6 min T
    const cut = cutQualitySession(fiveReps, 0.4);
    const reps = (s: WorkoutSuggestion) =>
      (s.steps ?? []).filter((x) => 'repeat' in x).map((x) => ('repeat' in x ? x.repeat : 0));
    expect(reps(fiveReps)).toContain(5);
    expect(reps(cut)).toContain(3);
    expect(1 - workSec(cut.steps ?? []) / workSec(fiveReps.steps ?? [])).toBeCloseTo(0.4, 6);

    const threeReps = danielsWorkout('T-B3', { vdot: 50, weeklyKm: 90 }); // 3 × 12 min T
    const half = cutQualitySession(threeReps, 0.5);
    // round(1.5) = 2 reps is only a 33% cut: keep ceil(1.5) = 2 reps of 9 min.
    expect(reps(half)).toContain(2);
    expect(1 - workSec(half.steps ?? []) / workSec(threeReps.steps ?? [])).toBeCloseTo(0.5, 6);
    expect(half.title).toContain('taper: 50% less work');
    expect(new Set(workPaces(half).map((p) => JSON.stringify(p)))).toEqual(
      new Set(workPaces(threeReps).map((p) => JSON.stringify(p))),
    );

    const legacy = makeSession('threshold', 50, 3.6);
    const short = cutQualitySession(legacy, 0.5);
    expect(short.targetDurationSec).toBe(1500);
    expect(short.targetPaceSecPerKm).toBe(legacy.targetPaceSecPerKm);
  });

  it('5k/10k goal races cap the long run at 90 min in the last 4 weeks (DRF4 ch. 13)', () => {
    const block = trainingBlock({ weeks: 12, distance: '10k', vdot: 45, longMin: 120 });
    const longest = (ws: PlanWeek[]) =>
      Math.max(
        ...ws
          .flatMap(sessionsOf)
          .filter((s) => s.type === 'long')
          .map((s) => (s.targetDurationSec ?? 0) / 60),
      );
    expect(longest(block.slice(-4))).toBeGreaterThan(SHORT_RACE_LONG_RUN_CAP_MIN);
    const goal = applyTaper(block, { distance: '10k', blockWeeks: 12 });
    expect(longest(goal.weeks.slice(-4))).toBeLessThanOrEqual(SHORT_RACE_LONG_RUN_CAP_MIN + 1e-9);
    expect(goal.weeks.slice(0, -4)).toEqual(block.slice(0, -4));
    const ordinary = applyTaper(block, { distance: '10k', blockWeeks: 12, importance: 'ordinary' });
    expect(ordinary.weeks.slice(-4, -2)).toEqual(block.slice(-4, -2));
  });
});

describe('raceWeek: Daniels days-out tables', () => {
  it('marathon (DRF4 ch. 16)', () => {
    const rw = raceWeek('marathon');
    expect(rw.days.map((d) => [d.daysOut, d.kind, d.minutes])).toEqual([
      [7, 'E', 90],
      [6, 'E', 60],
      [5, 'Q', undefined],
      [4, 'E', 50],
      [3, 'E', 35],
      [2, 'rest', undefined],
      [1, 'E', 25],
      [0, 'race', undefined],
    ]);
    expect(rw.days[2]?.workout).toMatchObject({ reps: 5, repDistanceM: 800, recoverySec: 120 });
    expect(rw.eMinutesAreMaxima).toBe(true);
    expect(rw.lastQDaysOut).toBe(5);
  });

  it('half (DRF4 ch. 15): −6 two-thirds of L, −3 3 × 1 mile T w/2 min; a goal half moves Q to −4', () => {
    const ordinary = raceWeek('half', 'ordinary');
    expect(ordinary.days.find((d) => d.daysOut === 6)).toMatchObject({
      kind: 'L',
      longFraction: 2 / 3,
    });
    expect(ordinary.days.find((d) => d.daysOut === 3)).toMatchObject({
      kind: 'Q',
      workout: { reps: 3, repDistanceM: 1609.344, recoverySec: 120 },
    });
    expect(ordinary.lastQDaysOut).toBe(RACE_WEEK_LAST_Q_DAYS_OUT);
    const goal = raceWeek('half', 'goal');
    expect(goal.lastQDaysOut).toBe(4);
    expect(goal.days.find((d) => d.daysOut === 6)?.kind).toBe('L');
  });

  it('every distance: last Q 3–5 days out, >= 2 (goal >= 3) E days before the race, one rest day', () => {
    for (const d of ['5k', '10k', 'half', 'marathon'] as const) {
      for (const importance of ['goal', 'ordinary'] as RaceImportance[]) {
        const rw = raceWeek(d, importance);
        expect(rw.lastQDaysOut).toBeGreaterThanOrEqual(3);
        expect(rw.lastQDaysOut).toBeLessThanOrEqual(5);
        expect(rw.easyDaysBeforeRace).toBeGreaterThanOrEqual(
          easyDaysBeforeRace({ important: importance === 'goal' }),
        );
        const week = rw.days.filter((x) => x.daysOut <= 6);
        expect(week).toHaveLength(7);
        expect(week.filter((x) => x.kind === 'rest')).toHaveLength(1);
        expect(week.filter((x) => x.kind === 'Q')).toHaveLength(1);
        expect(rw.days.at(-1)).toMatchObject({ daysOut: 0, kind: 'race' });
      }
    }
  });
});

describe('raceWeekAround: days the athlete cannot run (#1163)', () => {
  const q = (days: number[]) =>
    raceWeekAround(raceWeek('half', 'goal'), days).days.find((d) => d.kind === 'Q')?.daysOut;

  it('a half never has its quality session the day after the race-week long run', () => {
    // Plan day d is 7 - d days out. The long run is 6 days out, the Q 4.
    expect(q([1])).toBe(4);
    expect(q([3])).toBe(3);
    expect(q([3, 4])).toBeUndefined();
    expect(q([3, 4, 5])).toBeUndefined();
    // Without the long run the day after it is free for the Q.
    expect(q([1, 3, 4])).toBe(5);
  });
});

describe('applyTaper: race week', () => {
  it('marathon race week follows the days-out table and the −7 day is easy (<= 90 min)', () => {
    const block = trainingBlock({ weeks: 16, distance: 'marathon', vdot: 50 });
    const r = applyTaper(block, { distance: 'marathon', blockWeeks: 16 });
    const rw = r.weeks[15] as PlanWeek;
    expect(rw.days.map((d) => d.sessions[0]?.type)).toEqual([
      'easy',
      'threshold',
      'easy',
      'easy',
      'rest',
      'easy',
      'race',
    ]);
    const q = dayOf(rw, 2) as WorkoutSuggestion;
    expect(q.source).toBe('DRF4 ch. 16');
    const rep = (q.steps ?? []).find((s) => 'repeat' in s);
    expect(rep).toMatchObject({ repeat: 5, steps: [{ intensity: 'T', distanceM: 800 }, {}] });
    const tPace = Math.round(danielsPaces(50).threshold.secPerKm);
    expect(workPaces(q).every((p) => p?.fastSecPerKm === tPace)).toBe(true);
    // E days never above Daniels' minutes.
    for (const [day, max] of [
      [1, 60],
      [3, 50],
      [4, 35],
      [6, 25],
    ] as const) {
      expect((dayOf(rw, day)?.targetDurationSec ?? 0) / 60).toBeLessThanOrEqual(max + 1e-9);
    }
    const minus7 = dayOf(r.weeks[14] as PlanWeek, 7) as WorkoutSuggestion;
    expect(minus7.type).toBe('easy');
    expect((minus7.targetDurationSec ?? 0) / 60).toBeLessThanOrEqual(90);
  });

  it('half race week: two-thirds L at −6, Q at −4 for the goal race, then only easy days', () => {
    const block = trainingBlock({ weeks: 12, distance: 'half', vdot: 50 });
    const r = applyTaper(block, { distance: 'half', blockWeeks: 12 });
    const rw = r.weeks[11] as PlanWeek;
    const types = rw.days.map((d) => d.sessions[0]?.type);
    expect(types[0]).toBe('long');
    expect(types[1]).toBe('rest');
    expect(types[2]).toBe('threshold');
    expect(types.slice(3, 6).every((t) => t === 'easy')).toBe(true);
    expect(types[6]).toBe('race');
    const normalLong = Math.max(
      ...block
        .slice(8, 10)
        .flatMap(sessionsOf)
        .filter((s) => s.type === 'long')
        .map((s) => s.targetDurationSec ?? 0),
    );
    expect(dayOf(rw, 1)?.targetDurationSec ?? 0).toBeLessThanOrEqual((normalLong * 2) / 3 + 1);
  });

  it('the race is at goal pace, or at the VDOT-predicted pace without a goal', () => {
    const block = trainingBlock({ weeks: 10, distance: '10k', vdot: 50 });
    const goal = applyTaper(block, { distance: '10k', blockWeeks: 10, goalTimeSec: 2400 });
    const race = dayOf(goal.weeks[9] as PlanWeek, 7) as WorkoutSuggestion;
    expect(race.type).toBe('race');
    expect(race.targetDurationSec).toBe(2400);
    expect(race.targetPaceSecPerKm).toBe(240);
    expect(race.targetDistanceM).toBe(10_000);
    expect(race.label).toBeUndefined();
    expect(race.date).toBe((goal.weeks[9] as PlanWeek).days[6]?.date);

    const predicted = applyTaper(block, { distance: '10k', blockWeeks: 10 });
    const p = dayOf(predicted.weeks[9] as PlanWeek, 7) as WorkoutSuggestion;
    expect(p.targetDurationSec).toBe(Math.round(predictRaceTimeSec(50, 10_000)));

    const m = goalRaceSession({ distanceM: 42_195, vdot: 45, marathon: true });
    expect(m.label).toBe('M');
    expect(m.vdot).toBe(45);
  });

  it('a custom distance uses its metres for the race and its class for the taper', () => {
    const block = trainingBlock({ weeks: 12, distance: 'custom', vdot: 50 });
    const r = applyTaper(block, { distance: 'custom', distanceM: 25_000, blockWeeks: 12 });
    expect(r.summary.distance).toBe('half');
    expect(dayOf(r.weeks[11] as PlanWeek, 7)?.targetDistanceM).toBe(25_000);
  });

  it('a 3-run-a-week runner gets no more race-week runs than normal (but at least 3)', () => {
    const block = trainingBlock({
      weeks: 8,
      distance: '5k',
      vdot: 40,
      prefs: { runDaysPerWeek: 3 },
    });
    const r = applyTaper(block, { distance: '5k', blockWeeks: 8 });
    const rw = r.weeks[7] as PlanWeek;
    expect(weekRuns(rw)).toBe(4); // 3 runs + the race
    expect(weekRuns(block[6] as PlanWeek)).toBe(3);
  });

  it('derives the VDOT from legacy session paces when none is given', () => {
    const block = trainingBlock({ weeks: 8, distance: '5k', vdot: 50 });
    const r = applyTaper(block, { distance: '5k', blockWeeks: 8 });
    const race = dayOf(r.weeks[7] as PlanWeek, 7) as WorkoutSuggestion;
    expect(race.vdot).toBe(50);
    expect(weekVolumeKm(r.weeks[7] as PlanWeek)).toBeGreaterThan(0);
  });
});
