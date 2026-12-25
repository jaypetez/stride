/**
 * Guardrail test for execution scoring (AGENTS.md rule 2): it describes a run and changes nothing. For good, fast,
 * slow and broken runs alike, the plan matching, the training load and the VDOT an activity gives are the same before
 * and after a report, the inputs are untouched, and the report carries no load or VDOT that another part could read.
 */
import { AthleteProfile, type TrainingPlan } from '@stride/schemas';
import { describe, expect, it } from 'vitest';
import { executionReport } from '../src/coach/execution';
import { matchPlan } from '../src/coach/matching';
import { computeActivityLoad, runDurability } from '../src/science/index';
import { detectRace } from '../src/science/race';
import { frozenGps, INTERVALS, lostSamples, reps, runOf, type Stretch } from './run-fixtures';

const WARM = { sec: 900, pace: 340 };
const COOL = { sec: 600, pace: 345 };
const PROFILE = AthleteProfile.parse({ vdot: 48, maxHr: 190, restingHr: 50 });
const PLAN = {
  id: 'p',
  createdAt: '2026-06-01T00:00:00Z',
  goal: { distance: '10k' },
  startDate: '2026-06-29',
  weeks: [
    {
      weekNumber: 1,
      phase: 'build',
      focus: '',
      days: [
        {
          day: 3,
          date: '2026-07-01',
          sessions: [{ ...INTERVALS, targetDistanceM: 9500, targetDurationSec: 3000 }],
        },
      ],
    },
  ],
} as TrainingPlan;

const RUNS: Array<[string, Stretch[]]> = [
  ['as planned', [WARM, ...reps([240, 240, 240, 240, 240]), COOL]],
  ['far too fast', [WARM, ...reps([200, 200, 200, 200, 200]), COOL]],
  ['too slow', [WARM, ...reps([270, 270, 270, 270, 270]), COOL]],
  ['an easy run instead', [{ sec: 3000, pace: 340 }]],
  ['stopped early', [WARM, ...reps([240])]],
];

describe('execution scoring guardrail', () => {
  for (const [name, stretches] of RUNS) {
    it(`never changes matching, load or VDOT: ${name}`, () => {
      const run = runOf(stretches);
      const facts = () =>
        JSON.stringify([
          matchPlan(PLAN, [run], [], '2026-07-02T00:00:00Z', { profile: PROFILE }),
          computeActivityLoad(run, PROFILE),
          detectRace(run, { profile: PROFILE }),
        ]);
      const inputs = JSON.stringify([run, INTERVALS]);
      const before = facts();
      const report = executionReport(INTERVALS, run);
      const durability = runDurability(run);
      expect(facts()).toBe(before);
      expect(JSON.stringify([run, INTERVALS])).toBe(inputs);
      const text = JSON.stringify([report, durability]).toLowerCase();
      for (const word of ['vdot', 'tss', '"load', 'ctl']) expect(text).not.toContain(word);
    });
  }

  it('never uses words that blame', () => {
    const runs = RUNS.map(([, stretches]) => runOf(stretches));
    const good = runOf(RUNS[0][1]);
    const broken = [
      lostSamples(good, 900, 2000),
      frozenGps(good, 1200, 1380),
      { ...good, streams: undefined },
    ];
    for (const run of [...runs, ...broken]) {
      const r = executionReport(INTERVALS, run);
      const text = [r?.summary, ...(r?.notes ?? []).map((n) => n.text)].join(' ');
      expect(r?.summary).not.toMatch(/fail|bad|poor|missed|should|must/i);
      expect(text).not.toMatch(/fail|bad|poor/i);
    }
    for (const run of broken) {
      expect(executionReport(INTERVALS, run)?.status).not.toBe('not_found');
    }
  });
});
