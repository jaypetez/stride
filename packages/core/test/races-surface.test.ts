import os from 'node:os';
import path from 'node:path';
import { AthleteProfile } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  COACH_TOOLS,
  type CoachDataProvider,
  coachRaceFacts,
  DEMO_PROFILE,
  demoActivity,
  demoHistory,
  demoRaceResults,
  detectRaceResults,
  findRaceEntry,
  formatFinishTime,
  LocalStore,
  loadRaceList,
  runCoachTool,
  standardDistanceLabel,
  toRaceList,
} from '../src/index';

/** RACE-012: the shared race-surface projection behind CLI, API, MCP and web. */

const NOW = '2026-07-09T00:00:00Z';

describe('standardDistanceLabel', () => {
  it('labels distances within 2% of a standard race and nothing else', () => {
    expect(standardDistanceLabel(5000)).toBe('5k');
    expect(standardDistanceLabel(5090)).toBe('5k');
    expect(standardDistanceLabel(21097.5)).toBe('half marathon');
    expect(standardDistanceLabel(42500)).toBe('marathon');
    expect(standardDistanceLabel(1609)).toBe('1 mile');
    expect(standardDistanceLabel(7000)).toBeNull();
    expect(standardDistanceLabel(0)).toBeNull();
  });
});

describe('demoRaceResults / toRaceList', () => {
  it('finds the two planted demo races, newest first, deterministically', () => {
    const list = toRaceList(demoRaceResults(NOW));
    expect(list.races.map((r) => [r.activityId, r.distanceLabel])).toEqual([
      ['demo-race-half', 'half marathon'],
      ['demo-race-parkrun', '5k'],
    ]);
    expect(list.races.every((r) => r.detectedAt === NOW && r.decidedBy === 'scorer')).toBe(true);
    expect(list.candidates.length).toBeGreaterThan(0);
    expect(list.candidates.every((c) => !c.isRace)).toBe(true);
    // Candidates are newest first too.
    const dates = list.candidates.map((c) => c.startDate);
    expect([...dates].sort().reverse()).toEqual(dates);
    expect(JSON.stringify(toRaceList(demoRaceResults(NOW)))).toBe(JSON.stringify(list));
  });

  it('applies in-memory overrides (user always wins)', () => {
    const list = toRaceList(
      demoRaceResults(NOW, [
        { activityId: 'demo-race-parkrun', verdict: 'rejected' },
        { activityId: 'demo-hist-41', verdict: 'confirmed' },
      ]),
    );
    expect(list.races.map((r) => r.activityId)).toEqual(['demo-hist-41', 'demo-race-half']);
    expect(findRaceEntry(list, 'demo-race-parkrun')).toMatchObject({
      isRace: false,
      detectedIsRace: true,
      decidedBy: 'user',
      override: 'rejected',
    });
    expect(findRaceEntry(list, 'nope')).toBeUndefined();
  });
});

describe('loadRaceList', () => {
  it('reads the store (empty, then with overrides applied)', async () => {
    const store = new LocalStore(
      path.join(os.tmpdir(), `stride-races-surface-${process.pid}-${Date.now()}`),
    );
    expect(await loadRaceList({ demo: false, store })).toEqual({ races: [], candidates: [] });
    await store.saveRaceResults(
      detectRaceResults([...demoHistory(), demoActivity()], { profile: DEMO_PROFILE }, NOW),
    );
    await store.setRaceOverride('demo-race-half', 'rejected', NOW);
    const list = await loadRaceList({ demo: false, store });
    expect(list.races.map((r) => r.activityId)).toEqual(['demo-race-parkrun']);
    expect(await loadRaceList({ demo: true, nowIso: NOW })).toEqual(
      toRaceList(demoRaceResults(NOW)),
    );
  });
});

describe('coachRaceFacts and the get_races tool', () => {
  it('projects derived numbers only (no names, no free text)', () => {
    const facts = coachRaceFacts(toRaceList(demoRaceResults(NOW)));
    expect(facts.races[1]).toEqual({
      activityId: 'demo-race-parkrun',
      date: '2026-06-13',
      distanceLabel: '5k',
      distanceKm: 5,
      movingTimeSec: 1230,
      vdot: 48.4,
      score: 0.95,
      decidedBy: 'scorer',
    });
    expect(JSON.stringify(facts)).not.toContain('City Half');
    expect(JSON.stringify(facts)).not.toContain('Name suggests');
    expect(JSON.stringify(facts)).not.toContain('Saturday');
  });

  it('get_races is appended after the original five, so the earlier tool order is unchanged', () => {
    expect(COACH_TOOLS.map((t) => t.name).slice(0, 6)).toEqual([
      'get_training_load',
      'get_recent_activities',
      'get_pace_zones',
      'get_next_workout_inputs',
      'get_plan_context',
      'get_races',
    ]);
  });

  const base: CoachDataProvider = {
    getContext: () => ({
      generatedAt: NOW,
      profile: AthleteProfile.parse({}),
      recentActivities: [],
    }),
    getZones: () => ({ hr: [], pace: [] }),
  };

  it('reports an empty list for a provider without race data', async () => {
    const r = await runCoachTool(base, 'get_races');
    expect(r.data).toEqual({ races: [], candidateCount: 0 });
    expect(r.summary).toBe('No races detected (0 possible race(s) unconfirmed).');
  });

  it('summarizes the races a provider supplies', async () => {
    const list = toRaceList(demoRaceResults(NOW));
    const r = await runCoachTool({ ...base, getRaces: () => list }, 'get_races');
    expect(r.summary).toBe(
      `2 race(s); best race VDOT 48.4. ${list.candidates.length} possible race(s) unconfirmed.`,
    );
  });
});

describe('formatFinishTime', () => {
  it('renders a race clock', () => {
    expect(formatFinishTime(1230)).toBe('20:30');
    expect(formatFinishTime(5760)).toBe('1:36:00');
    expect(formatFinishTime(3599.6)).toBe('1:00:00');
    expect(formatFinishTime(65)).toBe('1:05');
    expect(formatFinishTime(0)).toBe('—');
    expect(formatFinishTime(undefined)).toBe('—');
  });
});
