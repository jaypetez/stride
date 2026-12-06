import {
  demoNowIso,
  demoRacePredictionsView,
  formatRaceTime,
  loadRacePredictionsView,
  resolveNowIso,
} from '@stride/core';
import type { McpState } from './state';
import type { ToolResult } from './tools';

/**
 * `get_race_predictions` (RACE-014): read-only race-time ESTIMATES (Daniels
 * VDOT + Riegel cross-check) and the stored goal time's feasibility. Every
 * number is computed by `@stride/core`; the summary line only formats them.
 */
export async function toolRacePredictions(state: McpState, demo: boolean): Promise<ToolResult> {
  const view = demo
    ? demoRacePredictionsView(demoNowIso(state.config.now))
    : await loadRacePredictionsView(state.store, resolveNowIso(state.config));
  if (!view.source) {
    return { text: view.reason ?? 'Not enough data to predict race times.', data: view };
  }
  const times = view.predictions.map((p) => `${p.label} ${formatRaceTime(p.vdotTimeSec)}`);
  const a = view.assessment;
  const goal =
    a.rating === null
      ? ` Goal: ${a.reason ?? 'not rated'}`
      : ` Goal ${formatRaceTime(a.goalTimeSec ?? 0)}: ${a.rating} (needs VDOT ${a.requiredVdot}, now ${a.currentVdot}).`;
  return {
    text: `Estimates from ${view.source.description} (VDOT ${view.source.vdot}): ${times.join(', ')}.${goal}`,
    data: view,
  };
}
