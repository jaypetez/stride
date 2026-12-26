import type { CoachContext, HeatAdjustment, WorkoutSuggestion } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import {
  buildCoachContext,
  type CoachLLM,
  suggestionWhenIll,
  suggestNextWorkout,
  validateNextWorkout,
  validateNextWorkoutHeat,
} from '../src/coach/index';
import { DEMO_PROFILE, demoActivity, demoHistory } from '../src/fixtures';
import { demoPlanToday } from '../src/plan-disruption-view';
import { RULED_OUT_NOTES, STILL_ILL_NOTES } from './illness-notes.fixtures';

/** An illness in the note limits the suggested run as it limits the plan's day (#1194, PLAN-033). */
const NOW = '2026-07-09T00:00:00Z';
const context = buildCoachContext({
  activities: [...demoHistory(), demoActivity()],
  profile: DEMO_PROFILE,
  asOfDate: NOW,
});
const next = (note?: string, ctx: CoachContext = context, llm?: CoachLLM) =>
  suggestNextWorkout({ context: ctx, profile: DEMO_PROFILE, note, deps: { llm } });

const SYSTEMIC = ['feeling feverish since last night', 'I have the flu', 'stomach bug'];
const HEAD_COLD = ['I have a cold', 'runny nose and a sore throat'];
const EFFORT = ['rest', 'recovery', 'easy'];

const hot = (tempC: number, pct: number | null): HeatAdjustment => ({
  tempC,
  dewPointC: 20,
  sumF: pct === null ? 185 : 150,
  pct,
  notRecommended: pct === null,
});
const low = (score: number): CoachContext['readiness'] => ({
  score,
  level: 'low',
  reasons: ['Your resting heart rate is raised.'],
  insufficientData: false,
});

describe('an illness note and the suggested run', () => {
  it('starts from a hard session, so the note has something to ease', async () => {
    expect((await next()).type).toBe('threshold');
  });

  it.each(SYSTEMIC)('rests on "%s", as the plan does, without asking the model', async (note) => {
    let calls = 0;
    const count = async () => {
      calls++;
      return { text: 'Go and run.', refused: false, labels: [] };
    };
    const r = await next(note, context, { complete: count, parse: count, classify: count });
    expect(r.type).toBe('rest');
    expect(r.rationale).toMatch(/^Rest while ill/);
    expect(calls).toBe(0);
    const plan = demoPlanToday(NOW, { note });
    expect(plan.illness).toBe('systemic');
    expect(plan.today?.every((s) => s.type === 'rest')).toBe(true);
  });

  it.each(HEAD_COLD)('runs easy and short on "%s", as the plan does', async (note) => {
    const r = await next(note);
    const plan = demoPlanToday(NOW, { note });
    expect(plan.illness).toBe('above_neck');
    for (const s of [r, ...(plan.today ?? [])]) {
      expect(EFFORT).toContain(s.type);
      expect(s.targetDurationSec ?? 0).toBeLessThanOrEqual(45 * 60);
    }
    expect(r.type).toBe('easy');
    expect(r.rationale).toMatch(/^Head cold: easy only, at most 45 min\./);
  });

  it.each(STILL_ILL_NOTES)('never leaves the hard run on %j', async (note) => {
    expect(['rest', 'easy']).toContain((await next(note)).type);
  });

  it('leaves the session alone when the note rules an illness out (#1198)', async () => {
    for (const note of RULED_OUT_NOTES) {
      const { type, targetDurationSec } = await next(note);
      const same = await next();
      expect([type, targetDurationSec], note).toEqual([same.type, same.targetDurationSec]);
      expect(demoPlanToday(NOW, { note }).illness, note).toBe('none');
    }
  });

  it.each([undefined, 'legs feel great', 'cold and windy out'])('leaves %s alone', async (note) => {
    expect(await next(note)).toEqual(await next());
  });

  it('is never harder or longer than without the note, whatever readiness and heat did', async () => {
    const [hardRun] = context.recentActivities;
    const contexts: CoachContext[] = [];
    for (const readiness of [undefined, low(45), low(20)]) {
      for (const heat of [undefined, hot(22, 0), hot(30, 6), hot(38, null)]) {
        for (const ctl of [-40, -5, 5]) {
          for (const recentActivities of [
            [],
            context.recentActivities,
            [{ ...hardRun, date: '2026-07-08', hardSec: 1200 }],
          ]) {
            contexts.push({
              ...context,
              readiness,
              heat,
              recentActivities,
              fitness: { date: '2026-07-09', ctl: 50, atl: 50 - ctl, tsb: ctl },
            });
          }
        }
      }
    }
    for (const ctx of contexts) {
      const usual = await next(undefined, ctx);
      for (const note of [...SYSTEMIC, ...HEAD_COLD]) {
        const ill = await next(note, ctx);
        expect(EFFORT).toContain(ill.type);
        expect(ill.targetDurationSec ?? 0).toBeLessThanOrEqual(usual.targetDurationSec ?? 0);
        expect(ill.targetTss ?? 0).toBeLessThanOrEqual(usual.targetTss ?? 0);
        // An easy run is never told to go faster than the same day without the note.
        if (EFFORT.includes(usual.type) && ill.targetPaceSecPerKm !== undefined) {
          expect(ill.targetPaceSecPerKm).toBeGreaterThanOrEqual(usual.targetPaceSecPerKm ?? 0);
        }
        expect(validateNextWorkout(ill, ctx.readiness)).toEqual([]);
        expect(validateNextWorkoutHeat(ill, ctx.heat)).toEqual([]);
      }
    }
  });

  it('slows the eased run for the heat, and keeps the shorter run extreme heat gives', async () => {
    const cool = await next('I have a cold');
    const warm = await next('I have a cold', { ...context, heat: hot(30, 6) });
    expect(warm.heat).toMatchObject({ pct: 6, basePaceSecPerKm: cool.targetPaceSecPerKm });
    expect(warm.targetPaceSecPerKm).toBeGreaterThan(cool.targetPaceSecPerKm as number);
    const extreme = await next('I have a cold', { ...context, heat: hot(38, null) });
    expect(extreme.targetDurationSec).toBe(30 * 60);
    expect(extreme.targetPaceSecPerKm).toBeUndefined();
    expect(extreme.rationale).toMatch(/Head cold.*hard running is not recommended/);
  });

  it('keeps a planned rest day as rest', () => {
    const rest = { type: 'rest', title: 'Rest day', description: '', rationale: 'Rest.' } as const;
    for (const kind of ['systemic', 'above_neck'] as const) {
      expect(suggestionWhenIll(rest as WorkoutSuggestion, kind, NOW).type).toBe('rest');
    }
  });

  it('tells the prompt what was done and why, only when it was', async () => {
    const prompts: string[] = [];
    const llm: CoachLLM = {
      complete: async (o) => {
        prompts.push(o.prompt);
        return { text: 'A short easy run is enough today.', refused: false };
      },
      parse: async () => ({ refused: true }),
    };
    const r = await next('I have a cold', context, llm);
    expect(r.type).toBe('easy');
    await next('legs feel great', context, llm);
    expect(prompts[0]).toContain('code has limited today: Head cold: easy only, at most 45 min.');
    expect(prompts[1]).not.toContain('limited today');
  });
});
