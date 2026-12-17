import {
  demoNowIso,
  demoRacePredictionsView,
  formatRaceTime,
  loadRacePredictionsView,
  resolveLocalNowIso,
} from '@stride/core';
import type { McpState } from './state';
import type { ToolResult } from './tools';

/**
 * `get_race_predictions` (RACE-014): read-only race-time ESTIMATES (fused
 * median + 80% range over VDOT, Riegel, Vickers and Tanda, PLAN-005) and the stored goal time's feasibility. Every
 * number is computed by `@stride/core`; the summary line only formats them.
 */
export async function toolRacePredictions(state: McpState, demo: boolean): Promise<ToolResult> {
  const view = demo
    ? demoRacePredictionsView(demoNowIso(state.config.now))
    : await loadRacePredictionsView(state.store, resolveLocalNowIso(state.config));
  if (!view.source) {
    // predictRaces always sets `reason` when there is no source.
    return { text: `${view.reason}`, data: view };
  }
  // PLAN-005: the fused median with its 80% interval, not the raw VDOT time.
  const times = view.predictions.map((p) =>
    p.range
      ? `${p.label} ${formatRaceTime(p.range.medianSec)} (80% ${formatRaceTime(p.range.lowSec)}-${formatRaceTime(p.range.highSec)})`
      : `${p.label} ${formatRaceTime(p.vdotTimeSec)}`,
  );
  const a = view.assessment;
  const goal =
    a.rating === null
      ? ` Goal: ${a.reason}`
      : ` Goal ${formatRaceTime(Number(a.goalTimeSec))}: ${a.rating} (needs VDOT ${a.requiredVdot}, now ${a.currentVdot}).`;
  return {
    text: `Estimates from ${view.source.description} (VDOT ${view.source.vdot}): ${times.join(', ')}.${goal}`,
    data: view,
  };
}
