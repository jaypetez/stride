import {
  demoRacePredictionsView,
  formatRaceTime,
  type GoalAssessment,
  loadRacePredictionsView,
  type RacePredictionsView,
} from '@stride/core';
import pc from 'picocolors';
import { loadApp, refNowIso } from '../app';
import { dim, heading, info } from '../ui';

/** `stride predict` (RACE-014): race-time estimates and the goal-time rating. */
export async function predictCommand(opts: { demo?: boolean; json?: boolean }): Promise<void> {
  const app = loadApp();
  const asOfDate = refNowIso(app.config, opts.demo);
  const view = opts.demo
    ? demoRacePredictionsView(asOfDate)
    : await loadRacePredictionsView(app.store, asOfDate);
  if (opts.json) {
    console.log(JSON.stringify(view, null, 2));
    return;
  }
  printPredictions(view);
}

const RATING_COLOR = {
  realistic: pc.green,
  stretch: pc.yellow,
  unrealistic: pc.red,
} as const;

/** Like formatRaceTime, but 0 reads `0:00` (a difference, not a missing time). */
function clock(sec: number): string {
  return sec === 0 ? '0:00' : formatRaceTime(Math.abs(sec));
}

function signed(sec: number): string {
  return `${sec >= 0 ? '+' : '−'}${clock(sec)}`;
}

function printAssessment(a: GoalAssessment, view: RacePredictionsView): void {
  const goal = view.goal;
  const label = goal?.name ?? goal?.distance ?? 'goal';
  if (a.rating === null) {
    dim(`  Goal: ${a.reason ?? 'not rated'}`);
    return;
  }
  const color = RATING_COLOR[a.rating];
  info(
    `  Goal ${label} in ${formatRaceTime(a.goalTimeSec ?? 0)}: ${color(a.rating)} (estimate ${formatRaceTime(a.predictedTimeSec ?? 0)}${a.range ? `, 80% ${formatRaceTime(a.range.lowSec)}-${formatRaceTime(a.range.highSec)}` : ''})`,
  );
  const gap = a.gapSec ?? 0;
  dim(
    gap > 0
      ? `  ${clock(gap)} to find · needs VDOT ${a.requiredVdot} (now ${a.currentVdot})`
      : `  Already predicted ${clock(gap)} faster · needs VDOT ${a.requiredVdot} (now ${a.currentVdot})`,
  );
  if (a.daysToRace !== undefined) dim(`  ${a.daysToRace} days to race`);
}

export function printPredictions(view: RacePredictionsView): void {
  heading('Race predictions (estimates)');
  if (!view.source) {
    info(`  ${view.reason ?? 'Not enough data to predict race times.'}`);
    return;
  }
  dim(`  Based on: ${view.source.description} (VDOT ${view.source.vdot})`);
  for (const p of view.predictions) {
    // PLAN-005: the fused median and its 80% band lead; VDOT and Riegel follow.
    const median = p.range?.medianSec ?? p.vdotTimeSec;
    const band = p.range
      ? `80% ${formatRaceTime(p.range.lowSec)}-${formatRaceTime(p.range.highSec)}  `
      : '';
    info(
      `  ${p.label.padEnd(14)} ${formatRaceTime(median).padStart(8)}  ${pc.dim(`${band}VDOT ${formatRaceTime(p.vdotTimeSec)} · Riegel ${formatRaceTime(p.riegelTimeSec)} (${signed(p.spreadSec)})`)}  ${pc.dim(`${p.confidenceLevel} confidence`)}`,
    );
  }
  if (view.volume) {
    dim(`  Training volume: ${view.volume.weeklyKm} km/week over the last 8 weeks`);
  }
  printAssessment(view.assessment, view);
  for (const note of view.notes) dim(`  * ${note}`);
}
