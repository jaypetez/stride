import {
  demoRaceResults,
  findRaceEntry,
  formatFinishTime,
  loadRaceList,
  type RaceEntry,
  type RaceList,
  toRaceList,
} from '@stride/core';
import type { RaceVerdict } from '@stride/schemas';
import pc from 'picocolors';
import { loadApp, refNowIso, todayIso } from '../app';
import { dim, errorMsg, heading, info, success } from '../ui';

/** Print one race line plus its "why we think this was a race" reasons. */
function printRace(r: RaceEntry): void {
  const dist = r.distanceLabel ?? `${(r.distance / 1000).toFixed(2)} km`;
  const vdot = r.vdot > 0 ? `VDOT ${r.vdot.toFixed(1)}` : 'VDOT —';
  const who =
    r.decidedBy === 'user'
      ? pc.magenta(`you ${r.override}`)
      : pc.dim(`score ${r.score.toFixed(2)}`);
  console.log(
    `  ${pc.bold(r.date)}  ${r.name}  ${pc.cyan(dist)}  ${formatFinishTime(r.movingTime)}  ${vdot}  ${who}  ${pc.dim(`[${r.activityId}]`)}`,
  );
  for (const reason of r.reasons) console.log(pc.dim(`      · ${reason}`));
  if (r.source === 'strava') {
    console.log(pc.dim(`      View on Strava: https://www.strava.com/activities/${r.activityId}`));
  }
}

function printList(list: RaceList, all: boolean): void {
  heading(`Races (${list.races.length})`);
  if (list.races.length === 0) dim('  No races detected yet.');
  for (const r of list.races) printRace(r);
  if (all) {
    heading(`Possible races (${list.candidates.length})`);
    if (list.candidates.length === 0) dim('  None.');
    for (const r of list.candidates) printRace(r);
  } else if (list.candidates.length > 0) {
    dim(
      `\n  ${list.candidates.length} possible race(s) not shown: \`stride races --all\` lists them; \`stride races confirm <id>\` marks one as a race.`,
    );
  }
}

/**
 * `stride races [--demo] [--all] [--json]`: list detected races (RACE-011
 * scorer, user overrides applied), newest first, with score and reasons.
 * Demo mode scores the bundled history and is read-only.
 */
export async function racesListCommand(opts: {
  demo?: boolean;
  all?: boolean;
  json?: boolean;
}): Promise<void> {
  const app = loadApp();
  const list = await loadRaceList(
    opts.demo
      ? { demo: true, nowIso: refNowIso(app.config, true) }
      : { demo: false, store: app.store },
  );
  if (opts.json) {
    console.log(JSON.stringify({ ...list, demo: Boolean(opts.demo) }, null, 2));
    return;
  }
  printList(list, Boolean(opts.all));
}

/**
 * `stride races confirm|reject <id> [--demo] [--json]`: record the user's
 * verdict on an activity's race status. The override is stored and always wins
 * over the scorer. With `--demo` it is applied in memory only (never saved).
 */
export async function racesOverrideCommand(
  verdict: RaceVerdict,
  id: string | undefined,
  opts: { demo?: boolean; json?: boolean },
): Promise<void> {
  if (!id) {
    errorMsg(`Usage: stride races ${verdict === 'confirmed' ? 'confirm' : 'reject'} <id>`);
    return;
  }
  const app = loadApp();
  let race: RaceEntry | undefined;
  if (opts.demo) {
    const nowIso = refNowIso(app.config, true);
    race = findRaceEntry(toRaceList(demoRaceResults(nowIso, [{ activityId: id, verdict }])), id);
  } else {
    const stored = await app.store.loadRaceResults();
    if (stored.some((r) => r.activityId === id)) {
      await app.store.setRaceOverride(id, verdict, todayIso(app.config));
      race = findRaceEntry(await loadRaceList({ demo: false, store: app.store }), id);
    }
  }
  if (!race) {
    errorMsg(`Race "${id}" not found. Run \`stride races --all\` to see race ids.`);
    return;
  }
  const saved = !opts.demo;
  if (opts.json) {
    console.log(JSON.stringify({ race, saved }, null, 2));
    return;
  }
  success(
    `${race.name} (${race.date}) marked as ${verdict === 'confirmed' ? 'a race' : 'not a race'}${saved ? '' : ' (demo: not saved)'}.`,
  );
  printRace(race);
  if (!saved) info(pc.dim('  Demo mode is read-only; nothing was written.'));
}
