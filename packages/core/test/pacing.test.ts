import { mkdtemp, rm } from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { RaceGoal, type TrainingPlan } from '@stride/schemas';
import { afterEach, describe, expect, it } from 'vitest';
import {
  addDays,
  buildPlanSkeleton,
  DEMO_COURSE_PROFILE,
  DEMO_GOAL_TIME_SEC,
  DEMO_PROFILE,
  demoPacePlanView,
  demoRacePredictionsView,
  type ElevationPoint,
  gradeAdjustFactor,
  haversineM,
  LocalStore,
  loadPacePlanView,
  METERS_PER_MILE,
  NEGATIVE_SPLIT_SPREAD,
  PACING_MAX_GRADE,
  type PacingPlan,
  type PacingSplit,
  pacePlanView,
  pacingInputError,
  pacingPlan,
  parseGpxProfile,
  parseRaceTime,
  predictRaces,
  profileError,
  raceDayReadiness,
  resampleProfile,
  TAPER_TSB_MAX,
  TAPER_TSB_MIN,
} from '../src/index';

/** RACE-015: race-day pacing plan, hill adjustment and the taper check. */

const NOW = '2026-07-09T00:00:00Z';
const sum = (splits: PacingSplit[]) => splits.reduce((s, x) => s + x.timeSec, 0);

/** Flat, a climb through km 3 (+30 m), flat, the descent through km 6, flat. */
const HILLY: ElevationPoint[] = [
  { distanceM: 0, elevationM: 10 },
  { distanceM: 2000, elevationM: 10 },
  { distanceM: 3000, elevationM: 40 },
  { distanceM: 5000, elevationM: 40 },
  { distanceM: 6000, elevationM: 10 },
  { distanceM: 10_000, elevationM: 10 },
];

function expectConsistent(plan: PacingPlan) {
  for (const table of [plan.km, plan.mile]) {
    expect(sum(table)).toBe(plan.targetSec);
    expect(table.at(-1)?.cumulativeSec).toBe(plan.targetSec);
    expect(table.at(-1)?.endM).toBeCloseTo(plan.distanceM, 3);
    let cum = 0;
    for (const s of table) {
      cum += s.timeSec;
      expect(s.cumulativeSec).toBe(cum);
      expect(s.timeSec).toBeGreaterThan(0);
    }
  }
  expect(plan.firstHalfSec + plan.secondHalfSec).toBe(plan.targetSec);
}

describe('pacingPlan: sum invariant', () => {
  const distances = [800, 1609.344, 5000, 10_000, 15_000, 21_097.5, 42_195, 100_000];
  for (const distanceM of distances) {
    for (const strategy of ['even', 'negative'] as const) {
      it(`${distanceM} m ${strategy}: km and mile splits sum to the target`, () => {
        const targetSec = Math.round((distanceM / 1000) * 297.3);
        const plan = pacingPlan({ distanceM, targetSec, strategy });
        expectConsistent(plan);
        expect(plan.km).toHaveLength(Math.ceil(distanceM / 1000 - 1e-9));
        expect(plan.mile).toHaveLength(Math.ceil(distanceM / METERS_PER_MILE - 1e-9));
      });
    }
  }

  it('holds with a course profile and with heat', () => {
    expectConsistent(pacingPlan({ distanceM: 10_000, targetSec: 2520, profile: HILLY }));
    expectConsistent(
      pacingPlan({
        distanceM: 21_097.5,
        targetSec: 5400,
        strategy: 'negative',
        profile: HILLY,
        tempC: 24,
        dewPointC: 16,
      }),
    );
  });

  it('a non-integer target rounds once and still sums exactly', () => {
    const plan = pacingPlan({ distanceM: 5000, targetSec: 1234.6 });
    expect(plan.targetSec).toBe(1235);
    expectConsistent(plan);
  });

  it('defaults to even, and an even flat race is the same pace every km (within 1 s)', () => {
    const plan = pacingPlan({ distanceM: 10_000, targetSec: 2520 });
    expect(plan.strategy).toBe('even');
    expect(plan.hasProfile).toBe(false);
    for (const s of plan.km) {
      expect(Math.abs(s.timeSec - 252)).toBeLessThanOrEqual(1);
      expect(s.paceSecPerKm).toBe(252);
      expect(s.gradePct).toBe(0);
    }
    expect(plan.avgPaceSecPerKm).toBe(252);
    expect(plan.avgPaceSecPerMile).toBe(Math.round(0.252 * METERS_PER_MILE));
    expect(plan.firstHalfSec).toBe(1260);
  });

  it('paces a partial last split by its length', () => {
    const plan = pacingPlan({ distanceM: 21_097.5, targetSec: 6000 });
    const last = plan.km.at(-1) as PacingSplit;
    expect(last.distanceM).toBeCloseTo(97.5, 6);
    expect(last.paceSecPerKm).toBe(plan.avgPaceSecPerKm);
    expect(last.timeSec).toBeLessThan(30);
  });
});

describe('pacingPlan: hill adjustment', () => {
  const flat = pacingPlan({ distanceM: 10_000, targetSec: 2520 });
  const hilly = pacingPlan({ distanceM: 10_000, targetSec: 2520, profile: HILLY });

  it('uphill kms are slower, downhill faster, with the same total', () => {
    const up = hilly.km[2];
    const down = hilly.km[5];
    const flatKm = hilly.km[0];
    expect(up.gradePct).toBe(3);
    expect(down.gradePct).toBe(-3);
    expect(up.timeSec).toBeGreaterThan(flatKm.timeSec);
    expect(down.timeSec).toBeLessThan(flatKm.timeSec);
    expect(up.timeSec).toBeGreaterThan(flat.km[2].timeSec);
    expect(down.timeSec).toBeLessThan(flat.km[5].timeSec);
    expect(sum(hilly.km)).toBe(sum(flat.km));
    expect(hilly.hasProfile).toBe(true);
    expect(hilly.totalGainM).toBe(30);
    expect(hilly.totalLossM).toBe(30);
    expect(up.gainM).toBe(30);
    expect(down.lossM).toBe(30);
  });

  it('time ratio uphill:flat follows gradeAdjustFactor', () => {
    const ratio = hilly.km[2].paceSecPerKm / hilly.km[0].paceSecPerKm;
    expect(ratio).toBeCloseTo(gradeAdjustFactor(0.03), 2);
  });

  it('is monotonic in grade: steeper climbs are slower, steeper descents faster', () => {
    const kmTime = (grade: number) => {
      const rise = grade * 1000;
      const plan = pacingPlan({
        distanceM: 3000,
        targetSec: 900,
        profile: [
          { distanceM: 0, elevationM: 100 },
          { distanceM: 1000, elevationM: 100 },
          { distanceM: 2000, elevationM: 100 + rise },
          { distanceM: 3000, elevationM: 100 + rise },
        ],
      });
      return plan.km[1].paceSecPerKm / plan.km[0].paceSecPerKm;
    };
    const grades = [-0.3, -0.15, -0.1, -0.06, -0.03, 0, 0.03, 0.06, 0.1, 0.15, 0.3];
    const ratios = grades.map(kmTime);
    for (let i = 1; i < ratios.length; i++) {
      if (Math.abs(grades[i]) > PACING_MAX_GRADE || Math.abs(grades[i - 1]) >= PACING_MAX_GRADE) {
        // Beyond the clamp the grade cost is flat.
        expect(ratios[i]).toBeGreaterThanOrEqual(ratios[i - 1] - 1e-9);
      } else {
        expect(ratios[i]).toBeGreaterThan(ratios[i - 1]);
      }
    }
    expect(ratios[0]).toBeCloseTo(ratios[1], 6);
    expect(ratios[5]).toBeCloseTo(1, 6);
  });

  it('stretches a profile to the race distance (a GPX that measures 10.1 km)', () => {
    const scaled = HILLY.map((p) => ({ ...p, distanceM: p.distanceM * 1.01 + 50 }));
    const plan = pacingPlan({ distanceM: 10_000, targetSec: 2520, profile: scaled });
    expect(plan.km.map((s) => s.timeSec)).toEqual(hilly.km.map((s) => s.timeSec));
  });

  it('a flat profile changes nothing', () => {
    const plan = pacingPlan({
      distanceM: 10_000,
      targetSec: 2520,
      profile: [
        { distanceM: 0, elevationM: 5 },
        { distanceM: 10_000, elevationM: 5 },
      ],
    });
    expect(plan.km.map((s) => s.timeSec)).toEqual(flat.km.map((s) => s.timeSec));
  });

  it('a duplicated profile point (zero-length segment) is harmless', () => {
    const plan = pacingPlan({
      distanceM: 5000,
      targetSec: 1500,
      profile: [
        { distanceM: 0, elevationM: 0 },
        { distanceM: 2500, elevationM: 10 },
        { distanceM: 2500, elevationM: 10 },
        { distanceM: 5000, elevationM: 0 },
      ],
    });
    expectConsistent(plan);
  });
});

describe('pacingPlan: negative split', () => {
  const plan = pacingPlan({ distanceM: 10_000, targetSec: 2520, strategy: 'negative' });

  it('every flat km is no slower than the one before, and the second half is faster', () => {
    for (let i = 1; i < plan.km.length; i++) {
      expect(plan.km[i].paceSecPerKm).toBeLessThanOrEqual(plan.km[i - 1].paceSecPerKm);
    }
    expect(plan.km[0].timeSec).toBeGreaterThan(plan.km.at(-1)?.timeSec ?? 0);
    expect(plan.secondHalfSec).toBeLessThan(plan.firstHalfSec);
    // Half-to-half difference is about spread/2 of the half time.
    const diff = (plan.firstHalfSec - plan.secondHalfSec) / 1260;
    expect(diff).toBeCloseTo(NEGATIVE_SPLIT_SPREAD / 2, 2);
  });

  it('first and last km sit at +/- spread/2 around the average', () => {
    expect(plan.km[0].paceSecPerKm / 252).toBeCloseTo(1 + 0.95 * (NEGATIVE_SPLIT_SPREAD / 2), 2);
    expect(plan.km[9].paceSecPerKm / 252).toBeCloseTo(1 - 0.95 * (NEGATIVE_SPLIT_SPREAD / 2), 2);
  });

  it('miles get faster too', () => {
    const full = plan.mile.slice(0, -1);
    for (let i = 1; i < full.length; i++) {
      expect(full[i].paceSecPerMile).toBeLessThanOrEqual(full[i - 1].paceSecPerMile);
    }
  });
});

describe('pacingPlan: heat', () => {
  it('slows the whole target by the heat percent', () => {
    const plan = pacingPlan({ distanceM: 10_000, targetSec: 2520, tempC: 30, dewPointC: 20 });
    expect(plan.heat?.pct).toBe(5.1);
    expect(plan.baseTargetSec).toBe(2520);
    expect(plan.targetSec).toBe(Math.round(2520 * 1.051));
    expectConsistent(plan);
  });

  it('a cool day changes nothing', () => {
    const plan = pacingPlan({ distanceM: 10_000, targetSec: 2520, tempC: 10, dewPointC: 5 });
    expect(plan.heat?.pct).toBe(0);
    expect(plan.targetSec).toBe(2520);
  });

  it('too hot: no splits, notRecommended', () => {
    const plan = pacingPlan({ distanceM: 10_000, targetSec: 2520, tempC: 40, dewPointC: 30 });
    expect(plan.notRecommended).toBe(true);
    expect(plan.km).toEqual([]);
    expect(plan.mile).toEqual([]);
    expect(plan.targetSec).toBe(2520);
  });
});

describe('pacingInputError', () => {
  const ok = { distanceM: 10_000, targetSec: 2520 };
  it.each([
    [{ ...ok, distanceM: 500 }, /distance/],
    [{ ...ok, distanceM: Number.NaN }, /distance/],
    [{ ...ok, distanceM: 200_000 }, /distance/],
    [{ ...ok, targetSec: 0 }, /positive/],
    [{ ...ok, targetSec: 600 }, /pace outside/],
    [{ ...ok, targetSec: 20_000 }, /pace outside/],
    [{ ...ok, strategy: 'positive' as never }, /Strategy/],
    [{ ...ok, tempC: 20 }, /together/],
    [{ ...ok, tempC: 20, dewPointC: 25 }, /Dew point/],
    [{ ...ok, profile: [{ distanceM: 0, elevationM: 0 }] }, /at least 2/],
  ])('rejects %j', (input, message) => {
    expect(pacingInputError(input)).toMatch(message);
    expect(() => pacingPlan(input)).toThrow(RangeError);
  });

  it('accepts a valid input', () => {
    expect(pacingInputError({ ...ok, strategy: 'negative', profile: HILLY })).toBeNull();
  });
});

describe('parseRaceTime', () => {
  it.each([
    ['42:00', 2520],
    [' 9:05 ', 545],
    ['1:45:30', 6330],
    ['0:59', 59],
    ['125:00', 7500],
  ])('%s -> %i s', (text, sec) => {
    expect(parseRaceTime(text)).toBe(sec);
  });
  it.each(['', '42', '42:60', '1:60:00', '1:5', 'abc', '-1:00', '1:00:00:00'])(
    'rejects %j',
    (text) => {
      expect(parseRaceTime(text)).toBeNull();
    },
  );
});

describe('profileError', () => {
  it.each([
    [
      [
        { distanceM: -1, elevationM: 0 },
        { distanceM: 10, elevationM: 0 },
      ],
      /non-negative/,
    ],
    [
      [
        { distanceM: 0, elevationM: 0 },
        { distanceM: 10, elevationM: 99_999 },
      ],
      /elevations/,
    ],
    [
      [
        { distanceM: 0, elevationM: Number.NaN },
        { distanceM: 10, elevationM: 0 },
      ],
      /elevations/,
    ],
    [
      [
        { distanceM: 10, elevationM: 0 },
        { distanceM: 5, elevationM: 0 },
      ],
      /decrease/,
    ],
    [
      [
        { distanceM: 5, elevationM: 0 },
        { distanceM: 5, elevationM: 1 },
      ],
      /cover some/,
    ],
    [Array.from({ length: 50_001 }, (_, i) => ({ distanceM: i, elevationM: 0 })), /at most/],
  ])('rejects bad profile %#', (profile, message) => {
    expect(profileError(profile)).toMatch(message);
  });
});

// ---------------------------------------------------------------------------
// GPX
// ---------------------------------------------------------------------------

/** A straight track north along a meridian: 0.009° latitude ~ 1 km. */
function gpx(points: Array<[number, number | null]>, tag = 'trkpt', ns = ''): string {
  const pts = points
    .map(
      ([lat, ele]) =>
        `<${ns}${tag} lon="-122.0" lat="${lat}">${ele === null ? '' : `<${ns}ele> ${ele} </${ns}ele>`}<${ns}time>x</${ns}time></${ns}${tag}>`,
    )
    .join('\n');
  return `<?xml version="1.0"?><gpx version="1.1"><trk><trkseg>${pts}</trkseg></trk></gpx>`;
}

describe('parseGpxProfile', () => {
  it('reads cumulative great-circle distance and elevation', () => {
    const profile = parseGpxProfile(
      gpx([
        [37, 10],
        [37.009, 20],
        [37.018, 15],
      ]),
    );
    expect(profile).toHaveLength(3);
    expect(profile[0]).toEqual({ distanceM: 0, elevationM: 10 });
    expect(profile[1].distanceM).toBeCloseTo(haversineM(37, -122, 37.009, -122), 6);
    expect(profile[1].distanceM).toBeGreaterThan(995);
    expect(profile[1].distanceM).toBeLessThan(1005);
    expect(profile[2].elevationM).toBe(15);
  });

  it('points without elevation still add distance; namespaces are fine', () => {
    const profile = parseGpxProfile(
      gpx(
        [
          [37, 10],
          [37.009, null],
          [37.018, 30],
        ],
        'trkpt',
        'gpx:',
      ),
    );
    expect(profile).toHaveLength(2);
    expect(profile[1].distanceM).toBeGreaterThan(1990);
  });

  it('falls back to route points, prefers track points when both exist', () => {
    const route = gpx(
      [
        [37, 1],
        [37.009, 2],
      ],
      'rtept',
    );
    expect(parseGpxProfile(route)).toHaveLength(2);
    const both = route.replace(
      '</gpx>',
      `<trk><trkseg><trkpt lat="0" lon="0"><ele>5</ele></trkpt><trkpt lat="0.009" lon="0"><ele>6</ele></trkpt><trkpt lat="0.018" lon="0"><ele>7</ele></trkpt></trkseg></trk></gpx>`,
    );
    expect(parseGpxProfile(both).map((p) => p.elevationM)).toEqual([5, 6, 7]);
  });

  it('skips points with bad coordinates and rejects files without enough elevation', () => {
    expect(() => parseGpxProfile('<gpx></gpx>')).toThrow(/at least 2 points/);
    expect(() =>
      parseGpxProfile(
        gpx([
          [37, 1],
          [37, 2],
        ]),
      ),
    ).toThrow(/no distance/);
    const bad = gpx([
      [37, 1],
      [37.009, 2],
    ]).replace('lat="37"', 'lat="north"');
    expect(() => parseGpxProfile(bad)).toThrow(/at least 2 points/);
  });
});

describe('resampleProfile', () => {
  it('resamples every 100 m of the profile and keeps the end', () => {
    const out = resampleProfile(HILLY);
    expect(out).toHaveLength(101);
    expect(out[0]).toEqual({ distanceM: 0, elevationM: 10 });
    expect(out[25]).toEqual({ distanceM: 2500, elevationM: 25 });
    expect(out.at(-1)).toEqual({ distanceM: 10_000, elevationM: 10 });
  });

  it('measures from the first point and pacing is unchanged by resampling', () => {
    const shifted = HILLY.map((p) => ({ ...p, distanceM: p.distanceM + 300 }));
    const out = resampleProfile(shifted, 250);
    expect(out[0].distanceM).toBe(0);
    expect(out.at(-1)?.distanceM).toBe(10_000);
    const a = pacingPlan({ distanceM: 10_000, targetSec: 2520, profile: HILLY });
    const b = pacingPlan({ distanceM: 10_000, targetSec: 2520, profile: resampleProfile(HILLY) });
    expect(b.km).toEqual(a.km);
  });

  it('rejects a bad profile', () => {
    expect(() => resampleProfile([])).toThrow(RangeError);
  });
});

// ---------------------------------------------------------------------------
// Race-day readiness
// ---------------------------------------------------------------------------

/** A one-week race plan ending on `race`, `tss` per day before race day. */
function plan(race: string, tss: number[], over: Partial<TrainingPlan> = {}): TrainingPlan {
  const start = addDays(race, -6);
  return {
    id: 'p',
    createdAt: NOW,
    goal: RaceGoal.parse({ distance: '10k', date: race }),
    startDate: start,
    weeks: [
      {
        weekNumber: 1,
        phase: 'taper',
        focus: 'taper',
        days: tss.map((t, i) => ({
          day: i + 1,
          sessions: [
            { type: 'easy', title: 'e', description: '', rationale: '', targetTss: t },
            ...(i === 0
              ? [{ type: 'rest' as const, title: 'r', description: '', rationale: '' }]
              : []),
          ],
        })),
      },
    ],
    ...over,
  };
}

const pmcAt = (date: string, ctl: number, atl: number) => [
  { date: addDays(date, -1), ctl, atl, tsb: 0 },
  { date, ctl, atl, tsb: 0 },
];

describe('raceDayReadiness', () => {
  const race = '2026-07-20';
  const today = addDays(race, -7);

  it('a light final week from a balanced load lands in the +5..+25 window', () => {
    const r = raceDayReadiness(plan(race, [30, 30, 30, 20, 20, 10, 0]), pmcAt(today, 60, 60));
    expect(r.verdict).toBe('in-window');
    expect(r.inWindow).toBe(true);
    expect(r.projectedTsb).toBeGreaterThanOrEqual(TAPER_TSB_MIN);
    expect(r.projectedTsb).toBeLessThanOrEqual(TAPER_TSB_MAX);
    expect(r.daysToRace).toBe(7);
    expect(r.raceDate).toBe(race);
    expect(r.asOfDate).toBe(today);
    expect(r.window).toEqual({ min: 5, max: 25 });
    expect(r.message).toMatch(/inside/);
    expect((r.projectedCtl ?? 0) - (r.projectedAtl ?? 0)).toBeCloseTo(r.projectedTsb ?? 0, 0);
  });

  it('a heavy final week flags too-fatigued', () => {
    const r = raceDayReadiness(plan(race, [120, 120, 120, 120, 120, 120, 0]), pmcAt(today, 50, 80));
    expect(r.verdict).toBe('too-fatigued');
    expect(r.inWindow).toBe(false);
    expect(r.projectedTsb).toBeLessThan(TAPER_TSB_MIN);
    expect(r.message).toMatch(/below \+5/);
  });

  it('a long full rest from high fitness flags too-fresh', () => {
    const r = raceDayReadiness(
      plan(race, [0, 0, 0, 0, 0, 0, 0]),
      pmcAt(addDays(race, -21), 90, 70),
    );
    expect(r.verdict).toBe('too-fresh');
    expect(r.projectedTsb).toBeGreaterThan(TAPER_TSB_MAX);
    expect(r.message).toMatch(/above \+25/);
  });

  it('race tomorrow: form is today’s CTL - ATL', () => {
    const r = raceDayReadiness(plan(race, [0, 0, 0, 0, 0, 0, 0]), pmcAt(addDays(race, -1), 60, 50));
    expect(r.daysToRace).toBe(1);
    expect(r.projectedTsb).toBe(10);
    expect(r.projectedCtl).toBe(60);
  });

  it('uses day offsets when plan days have no date, and race-day TSS never counts', () => {
    const p = plan(race, [40, 40, 40, 40, 40, 40, 500]);
    const withDates = raceDayReadiness(p, pmcAt(today, 50, 50));
    const bump = plan(race, [40, 40, 40, 40, 40, 40, 0]);
    expect(raceDayReadiness(bump, pmcAt(today, 50, 50)).projectedTsb).toBe(withDates.projectedTsb);
    const dated = {
      ...p,
      weeks: p.weeks.map((w) => ({
        ...w,
        days: w.days.map((d) => ({ ...d, date: addDays(p.startDate, d.day - 1) })),
      })),
    };
    expect(raceDayReadiness(dated, pmcAt(today, 50, 50)).projectedTsb).toBe(withDates.projectedTsb);
  });

  it('falls back to the plan end date when the goal has no date', () => {
    const p = plan(race, [0, 0, 0, 0, 0, 0, 0]);
    const r = raceDayReadiness(
      { ...p, goal: RaceGoal.parse({ distance: '10k' }), endDate: race },
      pmcAt(today, 40, 40),
    );
    expect(r.raceDate).toBe(race);
    expect(r.verdict).not.toBe('unknown');
  });

  it('unknown: build plan, no history, race passed, no race day', () => {
    const p = plan(race, [0, 0, 0, 0, 0, 0, 0]);
    expect(raceDayReadiness({ ...p, kind: 'build' }, pmcAt(today, 40, 40)).verdict).toBe('unknown');
    const noHistory = raceDayReadiness(p, []);
    expect(noHistory.verdict).toBe('unknown');
    expect(noHistory.raceDate).toBe(race);
    expect(noHistory.asOfDate).toBeNull();
    const passed = raceDayReadiness(p, pmcAt(addDays(race, 1), 40, 40));
    expect(passed.message).toMatch(/passed/);
    expect(passed.projectedTsb).toBeNull();
    const noDate = raceDayReadiness(
      { ...p, goal: RaceGoal.parse({ distance: '10k' }), endDate: undefined },
      pmcAt(today, 40, 40),
    );
    expect(noDate.message).toMatch(/no race day/);
  });

  it('on race day: the form the race is started with, not "passed" (#1155)', () => {
    const p = plan(race, [0, 0, 0, 0, 0, 0, 0]);
    const eve = { date: addDays(race, -1), tss: 0, ctl: 50, atl: 42, tsb: 5 };
    // Today's own load is already in CTL and ATL, never in TSB.
    const today = { date: race, tss: 90, ctl: 51, atl: 49, tsb: 8 };
    expect(raceDayReadiness(p, [eve, today] as never)).toMatchObject({
      daysToRace: 0,
      projectedTsb: 8,
      projectedCtl: 50,
      projectedAtl: 42,
      verdict: 'in-window',
      message: 'Your form today, 8, is inside the +5 to +25 taper window.',
    });
    // Too late to change the taper: no advice about it.
    for (const tsb of [-4, 40]) {
      const { message } = raceDayReadiness(p, [eve, { ...today, tsb }] as never);
      expect(message).toMatch(/^Your form today/);
      expect(message).not.toMatch(/Consider/);
    }
  });

  it('a real skeleton plan from a steady base tapers into the window', () => {
    const goal = RaceGoal.parse({ distance: '10k', date: '2026-09-06' });
    const skeleton = buildPlanSkeleton({
      profile: DEMO_PROFILE,
      goal,
      weeks: 8,
      startDate: '2026-07-13',
      planId: 'p',
      createdAt: NOW,
    });
    const r = raceDayReadiness(skeleton, pmcAt('2026-07-12', 30, 30));
    expect(r.raceDate).toBe('2026-09-06');
    expect(r.verdict).toBe('in-window');
  });
});

// ---------------------------------------------------------------------------
// The view
// ---------------------------------------------------------------------------

describe('pacePlanView', () => {
  const predictions = demoRacePredictionsView(NOW);
  const goal = RaceGoal.parse({ distance: '10k', date: '2026-09-06' });

  it('target precedence: input, then goal time, then the VDOT estimate', () => {
    const fromPrediction = pacePlanView({ goal, predictions, plan: null, pmc: [] });
    expect(fromPrediction.target?.source).toBe('prediction');
    expect(fromPrediction.target?.sec).toBe(
      predictions.predictions.find((p) => p.distance === '10k')?.vdotTimeSec,
    );
    const fromGoal = pacePlanView({
      goal: { ...goal, goalTimeSec: 2700 },
      predictions,
      plan: null,
      pmc: [],
    });
    expect(fromGoal.target).toEqual({ sec: 2700, source: 'goal' });
    const fromInput = pacePlanView({
      goal: { ...goal, goalTimeSec: 2700 },
      predictions,
      plan: null,
      pmc: [],
      request: { targetSec: 2400, strategy: 'negative' },
    });
    expect(fromInput.target).toEqual({ sec: 2400, source: 'input' });
    expect(fromInput.pacing?.strategy).toBe('negative');
    expect(fromInput.course).toEqual({ source: 'flat', points: 0 });
    expect(fromInput.readiness.verdict).toBe('unknown');
    expect(fromInput.readiness.message).toMatch(/No saved training plan/);
  });

  it('explains when there is no goal, no target or a bad input', () => {
    const noGoal = pacePlanView({ goal: null, predictions, plan: null, pmc: [] });
    expect(noGoal.pacing).toBeNull();
    expect(noGoal.reason).toMatch(/No goal race/);
    const empty = predictRaces({
      profile: { ...DEMO_PROFILE, vdot: undefined, anchors: undefined } as never,
      asOfDate: NOW,
    });
    const noTarget = pacePlanView({
      goal,
      predictions: { ...empty, source: null },
      plan: null,
      pmc: [],
    });
    expect(noTarget.pacing).toBeNull();
    expect(noTarget.reason).toMatch(/give a target time/);
    const bad = pacePlanView({
      goal,
      predictions,
      plan: null,
      pmc: [],
      request: { targetSec: 60 },
    });
    expect(bad.pacing).toBeNull();
    expect(bad.reason).toMatch(/pace outside/);
  });

  it('reports a supplied course profile', () => {
    const v = pacePlanView({ goal, predictions, plan: null, pmc: [], request: { profile: HILLY } });
    expect(v.course).toEqual({ source: 'profile', points: HILLY.length });
    expect(v.pacing?.hasProfile).toBe(true);
  });
});

describe('demoPacePlanView', () => {
  it('paces the demo goal on the demo course and the demo plan tapers into the window', async () => {
    const v = await demoPacePlanView(NOW);
    expect(v.goal?.goalTimeSec).toBe(DEMO_GOAL_TIME_SEC);
    expect(v.target).toEqual({ sec: DEMO_GOAL_TIME_SEC, source: 'goal' });
    expect(v.course).toEqual({ source: 'demo', points: DEMO_COURSE_PROFILE.length });
    expect(v.pacing?.km).toHaveLength(10);
    expect(sum(v.pacing?.km ?? [])).toBe(DEMO_GOAL_TIME_SEC);
    expect(v.readiness.raceDate).toBe('2026-09-06');
    expect(v.readiness.verdict).toBe('in-window');
    // Deterministic.
    expect(JSON.stringify(await demoPacePlanView(NOW))).toBe(JSON.stringify(v));
  });

  it('a request profile replaces the demo course', async () => {
    const v = await demoPacePlanView(NOW, { profile: HILLY, strategy: 'negative' });
    expect(v.course).toEqual({ source: 'profile', points: HILLY.length });
    expect(v.pacing?.strategy).toBe('negative');
  });
});

describe('loadPacePlanView', () => {
  let dir: string | undefined;
  afterEach(async () => {
    if (dir) await rm(dir, { recursive: true, force: true });
    dir = undefined;
  });

  it('an empty store: no goal, no plan', async () => {
    dir = await mkdtemp(path.join(os.tmpdir(), 'stride-pace-'));
    const v = await loadPacePlanView(new LocalStore(dir), NOW);
    expect(v.goal).toBeNull();
    expect(v.pacing).toBeNull();
    expect(v.readiness.verdict).toBe('unknown');
  });

  it('reads the goal, plan and daily loads from the store', async () => {
    dir = await mkdtemp(path.join(os.tmpdir(), 'stride-pace-'));
    const store = new LocalStore(dir);
    const goal = RaceGoal.parse({ distance: '5k', date: '2026-07-20', goalTimeSec: 1320 });
    await store.saveGoal(goal);
    await store.savePlan(plan('2026-07-20', [30, 30, 30, 20, 20, 10, 0]));
    await store.saveDailyLoads(
      Array.from({ length: 60 }, (_, i) => ({
        date: addDays('2026-05-10', i),
        tss: 60,
        durationSec: 3600,
        distanceM: 10_000,
        method: 'duration' as const,
        activityIds: [`a${i}`],
      })),
    );
    const v = await loadPacePlanView(store, NOW, { strategy: 'negative' });
    expect(v.target).toEqual({ sec: 1320, source: 'goal' });
    expect(v.pacing?.km).toHaveLength(5);
    expect(v.readiness.asOfDate).toBe('2026-07-09');
    expect(v.readiness.daysToRace).toBe(11);
    expect(v.readiness.verdict).not.toBe('unknown');
  });
});
