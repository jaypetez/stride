import { readFile } from 'node:fs/promises';
import {
  demoPacePlanView,
  formatRaceTime,
  loadPacePlanView,
  PACING_STRATEGIES,
  type PacePlanRequest,
  type PacePlanView,
  type PacingSplit,
  type PacingStrategy,
  parseGpxProfile,
  parseRaceTime,
} from '@stride/core';
import pc from 'picocolors';
import { loadApp, refNowIso } from '../app';
import { dim, errorMsg, heading, info, warn } from '../ui';
import { parseConditions } from './next';

/** `stride pace-plan` (RACE-015): target splits for the goal race and the taper check. */
export async function pacePlanCommand(opts: {
  demo?: boolean;
  json?: boolean;
  strategy?: string;
  gpx?: string;
  target?: string;
  temp?: string;
  dewpoint?: string;
  miles?: boolean;
}): Promise<void> {
  const request: PacePlanRequest = {};
  if (opts.strategy !== undefined) {
    if (!PACING_STRATEGIES.includes(opts.strategy as PacingStrategy)) {
      errorMsg(
        `Unknown strategy "${opts.strategy}". Choose one of: ${PACING_STRATEGIES.join(', ')}.`,
      );
      return;
    }
    request.strategy = opts.strategy as PacingStrategy;
  }
  if (opts.target !== undefined) {
    const sec = parseRaceTime(opts.target);
    if (sec === null || sec <= 0) {
      errorMsg(`Invalid --target "${opts.target}"; expected M:SS or H:MM:SS (e.g. 42:00).`);
      return;
    }
    request.targetSec = sec;
  }
  const conditions = parseConditions(opts.temp, opts.dewpoint);
  if ('error' in conditions) {
    errorMsg(conditions.error);
    return;
  }
  if (conditions.conditions) {
    request.tempC = conditions.conditions.tempC;
    request.dewPointC = conditions.conditions.dewPointC;
  }
  if (opts.gpx !== undefined) {
    let xml: string;
    try {
      xml = await readFile(opts.gpx, 'utf8');
    } catch {
      errorMsg(`Cannot read GPX file "${opts.gpx}".`);
      return;
    }
    try {
      request.profile = parseGpxProfile(xml);
    } catch (err) {
      errorMsg(err instanceof Error ? err.message : String(err));
      return;
    }
  }

  const app = loadApp();
  const asOfDate = refNowIso(app.config, opts.demo);
  const view = opts.demo
    ? await demoPacePlanView(asOfDate, request)
    : await loadPacePlanView(app.store, asOfDate, request);
  if (opts.json) {
    console.log(JSON.stringify(view, null, 2));
    return;
  }
  printPacePlan(view, opts.miles === true);
}

const TARGET_SOURCE = {
  input: 'your target',
  goal: 'goal time',
  prediction: 'predicted (estimate)',
} as const;

const COURSE = {
  flat: 'flat course',
  profile: 'course profile',
  demo: 'demo course (rolling)',
} as const;

function grade(pct: number): string {
  if (pct === 0) return '';
  return pct > 0 ? pc.yellow(`+${pct}%`) : pc.cyan(`${pct}%`);
}

function printSplits(splits: PacingSplit[], miles: boolean): void {
  const unit = miles ? 'mi' : 'km';
  info(
    pc.dim(
      `  ${unit.padEnd(5)} ${'split'.padStart(7)} ${'pace'.padStart(9)} ${'total'.padStart(9)}  grade`,
    ),
  );
  for (const s of splits) {
    const pace = miles ? s.paceSecPerMile : s.paceSecPerKm;
    const label = s.distanceM < (miles ? 1609 : 1000) ? `${s.index}*` : String(s.index);
    info(
      `  ${label.padEnd(5)} ${formatRaceTime(s.timeSec).padStart(7)} ${`${formatRaceTime(pace)}/${unit}`.padStart(9)} ${formatRaceTime(s.cumulativeSec).padStart(9)}  ${grade(s.gradePct)}`,
    );
  }
  if (splits.at(-1) && (splits.at(-1) as PacingSplit).distanceM < (miles ? 1609 : 1000)) {
    dim(`  * partial: last ${Math.round((splits.at(-1) as PacingSplit).distanceM)} m`);
  }
}

export function printPacePlan(view: PacePlanView, miles = false): void {
  const goal = view.goal;
  heading(
    `Race-day pacing${goal ? `: ${goal.name ?? goal.distance}${goal.date ? ` on ${goal.date}` : ''}` : ''}`,
  );
  const p = view.pacing;
  if (!p) {
    info(`  ${view.reason ?? 'Cannot build a pacing plan.'}`);
  } else {
    const t = view.target;
    dim(
      `  Target ${formatRaceTime(p.baseTargetSec)} (${t ? TARGET_SOURCE[t.source] : ''}) · ${p.strategy} split · ${COURSE[view.course.source]}`,
    );
    if (p.hasProfile) dim(`  Climb ${p.totalGainM} m, descent ${p.totalLossM} m`);
    if (p.heat) {
      if (p.notRecommended) {
        warn(
          `  ${p.heat.tempC} °C / dew point ${p.heat.dewPointC} °C: too hot to race hard. No target splits; run by effort.`,
        );
      } else {
        dim(
          `  Heat ${p.heat.tempC} °C / dew point ${p.heat.dewPointC} °C: +${p.heat.pct}% -> ${formatRaceTime(p.targetSec)}`,
        );
      }
    }
    if (!p.notRecommended) {
      info(
        `  Average ${formatRaceTime(p.avgPaceSecPerKm)}/km (${formatRaceTime(p.avgPaceSecPerMile)}/mi) · halves ${formatRaceTime(p.firstHalfSec)} + ${formatRaceTime(p.secondHalfSec)}`,
      );
      printSplits(miles ? p.mile : p.km, miles);
    }
  }
  const r = view.readiness;
  heading('Race-day form (taper check)');
  if (r.verdict === 'unknown') {
    dim(`  ${r.message}`);
    return;
  }
  const color = r.inWindow ? pc.green : pc.yellow;
  info(
    `  Projected TSB ${color(String(r.projectedTsb))} on ${r.raceDate} (window +${r.window.min} to +${r.window.max}; ${r.daysToRace} days away)`,
  );
  (r.inWindow ? dim : warn)(`  ${r.message}`);
}
