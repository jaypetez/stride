import { demoPacesView, loadPacesView } from '@stride/core';
import type { PacesView } from '@stride/schemas';
import pc from 'picocolors';
import { loadApp, refNowIso } from '../app';
import { dim, heading, info, warn } from '../ui';

/**
 * `stride paces [--demo] [--json] [--miles]` (PLAN-044): the Daniels pace
 * ladder (E, M, T, I, R per km or mile and per 400 m) and where its VDOT came
 * from. Every number comes from core (`pacesView`: the VDOT resolver and
 * `paceLadder`); this only lays it out. Read-only.
 */
export async function pacesCommand(
  opts: { demo?: boolean; json?: boolean; miles?: boolean } = {},
): Promise<void> {
  const app = loadApp();
  const asOf = refNowIso(app.config, opts.demo);
  const units = opts.miles ? 'imperial' : undefined;
  const view = opts.demo ? demoPacesView(asOf, units) : await loadPacesView(app.store, asOf, units);
  if (opts.json) {
    console.log(JSON.stringify(view, null, 2));
    return;
  }
  printPaces(view);
}

export function printPaces(view: PacesView): void {
  heading('Training paces (Daniels)');
  const { ladder, provenance } = view;
  if (!ladder || !provenance) {
    info(`  ${view.reason ?? 'No current VDOT yet.'}`);
    dim(`  Log a time trial: ${view.timeTrialHint}`);
    return;
  }
  const paceHead = `pace ${ladder.unit}`;
  const per400Head = `per ${ladder.per400Unit.slice(1)}`;
  const paceW = Math.max(paceHead.length, ...ladder.lanes.map((l) => l.label.length));
  const per400W = Math.max(per400Head.length, ...ladder.lanes.map((l) => l.per400Label.length));
  const nameW = Math.max(...ladder.lanes.map((l) => l.name.length));
  dim(`     ${''.padEnd(nameW)}  ${paceHead.padStart(paceW)}  ${per400Head.padStart(per400W)}`);
  for (const l of ladder.lanes) {
    info(
      `  ${pc.bold(l.zone)}  ${l.name.padEnd(nameW)}  ${l.label.padStart(paceW)}  ${l.per400Label.padStart(per400W)}`,
    );
  }
  console.log('');
  const line = `  ${provenance.summary} (${provenance.freshness})`;
  if (provenance.freshness === 'fresh') info(line);
  else warn(line);
  for (const a of provenance.adjustments) dim(`  ${a.note}`);
  if (provenance.underestimate) {
    dim('  Training runs underestimate VDOT; a race or time trial gives a truer number.');
  }
  if (provenance.freshness !== 'fresh') dim(`  Log a time trial: ${view.timeTrialHint}`);
  if (provenance.stravaActivityId) {
    dim(`  View on Strava: https://www.strava.com/activities/${provenance.stravaActivityId}`);
    dim('  Powered by Strava');
  }
  dim(`  Why this pace? ${view.links.paces}`);
  dim(`  Where the VDOT comes from: ${view.links.vdot}`);
}
