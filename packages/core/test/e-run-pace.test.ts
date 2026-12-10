/**
 * PLAN-028: a Daniels plan's easy, recovery and long runs are paced at
 * `E_RUN_PACE_POINT` of `danielsPaces(vdot).easy`; sessions without a VDOT
 * (the legacy planner) keep the legacy intensity ratios.
 */
import { describe, expect, it } from 'vitest';
import {
  E_RUN_PACE_POINT,
  eRangeSecPerKm,
  makeSession,
  rescaleSession,
  thresholdSpeedFromVdot,
} from '../src/index';
import { danielsPaces } from '../src/science/index';

describe('E run pace (PLAN-028)', () => {
  const vdot = 48.4;
  const threshold = thresholdSpeedFromVdot(vdot);
  const e = danielsPaces(vdot).easy;

  it('is the slow end of E', () => {
    expect(E_RUN_PACE_POINT).toBe(1);
    expect(eRangeSecPerKm(vdot, 1)).toBeCloseTo(e.slow.secPerKm, 9);
    expect(eRangeSecPerKm(vdot, 0)).toBeCloseTo(e.fast.secPerKm, 9);
    expect(eRangeSecPerKm(vdot, 0.5)).toBeCloseTo((e.fast.secPerKm + e.slow.secPerKm) / 2, 9);
  });

  it.each(['easy', 'long', 'recovery'] as const)('paces a %s run with a VDOT inside E', (type) => {
    const s = makeSession(type, 60, threshold, { vdot });
    expect(s.targetPaceSecPerKm).toBe(Math.round(e.slow.secPerKm));
    expect(s.targetPaceSecPerKm).toBeGreaterThanOrEqual(Math.round(e.fast.secPerKm));
    // Distance follows the E pace; load depends on the minutes only.
    expect(s.targetDistanceM).toBe(Math.round((3600 * 1000) / e.slow.secPerKm));
    expect(s.targetTss).toBe(makeSession(type, 60, threshold).targetTss);
  });

  it('leaves quality sessions and sessions without a VDOT on the legacy ratios', () => {
    expect(makeSession('threshold', 40, threshold, { vdot })).toEqual(
      makeSession('threshold', 40, threshold),
    );
    // Legacy easy 0.75 and long 0.72 of threshold speed: slower than E at this VDOT.
    expect(makeSession('easy', 60, threshold).targetPaceSecPerKm).toBeGreaterThan(
      Math.round(e.slow.secPerKm),
    );
    expect(makeSession('long', 60, threshold).targetPaceSecPerKm).toBeGreaterThan(
      Math.round(e.slow.secPerKm),
    );
  });

  it('keeps the E pace when a Daniels session is rescaled, and the legacy pace otherwise', () => {
    const daniels = { ...makeSession('long', 90, threshold, { vdot }), vdot };
    const shorter = rescaleSession(daniels, 60);
    expect(shorter.targetPaceSecPerKm).toBe(daniels.targetPaceSecPerKm);
    expect(shorter.vdot).toBe(vdot);
    const legacy = makeSession('long', 90, threshold);
    expect(rescaleSession(legacy, 60).targetPaceSecPerKm).toBe(legacy.targetPaceSecPerKm);
  });
});
