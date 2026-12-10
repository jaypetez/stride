import { PacesView } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  ageWords,
  PACES_DOCS_URL,
  pacesProvenance,
  pacesView,
  VDOT_DOCS_URL,
} from '../src/coach/paces';
import { paceLadder } from '../src/coach/plan-visuals';
import { demoPacesView } from '../src/paces-view';
import { resolveCurrentVdot } from '../src/science/vdot-resolver';

/** PLAN-044: the pace ladder view gathers the resolver and `paceLadder`; it computes nothing new. */

const NOW = '2026-07-09T00:00:00Z';

describe('demoPacesView', () => {
  it('is the resolver VDOT with its provenance and the PLAN-040 ladder, schema-valid', () => {
    const view = demoPacesView(NOW);
    expect(PacesView.parse(view)).toEqual(view);
    expect(view.vdot).toBe(48.4);
    expect(view.units).toBe('metric');
    const ladder = paceLadder(48.4, 'metric');
    expect(view.ladder?.lanes.map(({ name: _n, ...l }) => l)).toEqual(ladder.lanes);
    expect(view.ladder?.axis).toEqual(ladder.axis);
    expect(view.ladder?.lanes.map((l) => l.name)).toEqual([
      'Easy',
      'Marathon',
      'Threshold',
      'Interval',
      'Repetition',
    ]);
    expect(view.provenance).toMatchObject({
      source: 'race',
      sourceRef: 'demo-race-parkrun',
      date: '2026-06-13',
      ageDays: 26,
      freshness: 'fresh',
      distanceLabel: '5k',
      timeSec: 1230,
      stravaActivityId: null,
      summary: 'VDOT 48.4 from a 5k race, 20:30, 26 days ago',
      plate: ['VDOT 48.4', 'from 5k race', '26 days ago'],
    });
    expect(view.links).toEqual({ paces: PACES_DOCS_URL, vdot: VDOT_DOCS_URL });
    expect(view.links.paces).toMatch(/daniels\.md#paces$/);
  });

  it('E is a range; the other lanes are one pace', () => {
    const lanes = demoPacesView(NOW).ladder?.lanes ?? [];
    expect(lanes[0]?.label).toContain('–');
    expect(lanes[0]?.slowSec).toBeGreaterThan(lanes[0]?.fastSec ?? 0);
    for (const l of lanes.slice(1)) expect(l.slowSec).toBe(l.fastSec);
  });

  it('miles: per-mile paces and the /mi unit; per 400 m unchanged', () => {
    const km = demoPacesView(NOW);
    const mi = demoPacesView(NOW, 'imperial');
    expect(mi.ladder?.unit).toBe('/mi');
    expect(mi.ladder?.lanes[2]?.slowSec).toBeGreaterThan(km.ladder?.lanes[2]?.slowSec ?? 0);
    expect(mi.ladder?.lanes.map((l) => l.per400Label)).toEqual(
      km.ladder?.lanes.map((l) => l.per400Label),
    );
  });

  it('is deterministic for a pinned clock', () => {
    expect(JSON.stringify(demoPacesView(NOW))).toBe(JSON.stringify(demoPacesView(NOW)));
  });
});

describe('pacesView without evidence', () => {
  it('no VDOT: no ladder and a reason, still schema-valid', () => {
    const view = pacesView({ asOf: NOW }, 'metric');
    expect(view.ladder).toBeNull();
    expect(view.provenance).toBeNull();
    expect(view.reason).toMatch(/time trial/);
    expect(() => PacesView.parse(view)).not.toThrow();
  });
});

describe('pacesProvenance', () => {
  it('a Strava race carries its activity id for "View on Strava"', () => {
    const races = [
      {
        activityId: '987654',
        date: '2026-07-01',
        distance: 10_000,
        movingTime: 2700,
        vdot: 45,
        isRace: true,
        source: 'strava',
      },
    ];
    const r = resolveCurrentVdot({ asOf: NOW, races });
    const p = pacesProvenance(r, races);
    expect(p?.stravaActivityId).toBe('987654');
    expect(p?.summary).toMatch(/^VDOT [\d.]+ from a 10k race, 45:00, 8 days ago$/);
  });

  it('a time trial and a profile VDOT are worded by source; stale is kept', () => {
    const tt = pacesProvenance(
      resolveCurrentVdot({
        asOf: NOW,
        timeTrials: [{ id: 'tt', date: '2026-04-01', distanceM: 3000, timeSec: 690 }],
      }),
    );
    expect(tt?.plate[1]).toBe('from 3.0 km time trial');
    expect(tt?.freshness).toBe('stale');
    const prof = pacesProvenance(
      resolveCurrentVdot({ asOf: NOW, profile: { vdot: 50, updatedAt: '2026-07-08' } }),
    );
    expect(prof?.summary).toBe('VDOT 50.0 from your profile, 1 day ago');
  });

  it('ageWords', () => {
    expect([ageWords(0), ageWords(1), ageWords(12)]).toEqual(['today', '1 day ago', '12 days ago']);
  });
});
