import {
  buildTimeTrial,
  detectRedFlags,
  formatRaceTime,
  loadCurrentVdot,
  parseRaceTime,
  type VdotResolution,
} from '@stride/core';
import { loadApp, refNowIso, todayKey } from '../app';
import { dim, errorMsg, heading, info, printFlags, success } from '../ui';

/** Parse an optional numeric flag; `undefined` stays undefined, garbage is an error. */
function num(raw: string | undefined, flag: string): number | undefined | { error: string } {
  if (raw === undefined) return undefined;
  const n = /^-?\d+(?:\.\d+)?$/.test(raw.trim()) ? Number(raw.trim()) : Number.NaN;
  return Number.isFinite(n) ? n : { error: `${flag} must be a number (got "${raw}").` };
}

const isError = (v: unknown): v is { error: string } =>
  typeof v === 'object' && v !== null && 'error' in v;

/** One line describing the resolved current VDOT and where it came from. */
export function describeVdot(r: VdotResolution): string {
  if (r.vdot === null) return 'No current VDOT yet.';
  const age = r.ageDays === null ? '' : `, ${r.ageDays} days old`;
  return `Current VDOT ${r.vdot} from ${r.source} (${r.freshness}${age})`;
}

/**
 * `stride time-trial add --distance <m> --time <m:ss> [--date] [--altitude <m>]
 * [--temp <c> [--dewpoint <c>]] [--note <text>]` (PLAN-003): record a solo
 * time trial in the local store (`time-trials.json`; the same effort recorded
 * twice is stored once), then print the resolved current VDOT.
 */
export async function timeTrialAddCommand(opts: {
  distance: string;
  time: string;
  date?: string;
  altitude?: string;
  temp?: string;
  dewpoint?: string;
  note?: string;
  json?: boolean;
}): Promise<void> {
  const app = loadApp();
  const timeSec = parseRaceTime(opts.time);
  if (timeSec === null) {
    errorMsg(`--time must be m:ss or h:mm:ss (got "${opts.time}").`);
    return;
  }
  const distanceM = num(opts.distance, '--distance');
  const altitudeM = num(opts.altitude, '--altitude');
  const tempC = num(opts.temp, '--temp');
  const dewPointC = num(opts.dewpoint, '--dewpoint');
  for (const v of [distanceM, altitudeM, tempC, dewPointC]) {
    if (isError(v)) {
      errorMsg(v.error);
      return;
    }
  }
  const built = buildTimeTrial(
    {
      distanceM: distanceM as number,
      timeSec,
      ...(opts.date !== undefined ? { date: opts.date } : {}),
      ...(altitudeM !== undefined ? { altitudeM: altitudeM as number } : {}),
      ...(tempC !== undefined ? { tempC: tempC as number } : {}),
      ...(dewPointC !== undefined ? { dewPointC: dewPointC as number } : {}),
      ...(opts.note !== undefined ? { note: opts.note } : {}),
    },
    todayKey(app.config),
  );
  if ('error' in built) {
    errorMsg(built.error);
    return;
  }
  const timeTrials = await app.store.upsertTimeTrial(built.trial);
  // The result is recorded whatever the note says; its red flags are shown first.
  const flags = detectRedFlags({ text: built.trial.note }).map((f) => f.message);
  const vdot = await loadCurrentVdot(app.store, refNowIso(app.config, false));

  if (opts.json) {
    console.log(
      JSON.stringify({ timeTrial: built.trial, flags, saved: true, timeTrials, vdot }, null, 2),
    );
    return;
  }
  printFlags(flags);
  const t = built.trial;
  success(`Saved time trial: ${t.distanceM} m in ${formatRaceTime(t.timeSec)} on ${t.date}.`);
  heading('Current VDOT');
  info(describeVdot(vdot));
  for (const reason of vdot.reasons) dim(reason);
  const mine = vdot.candidates.find((c) => c.sourceRef === t.id);
  if (mine && !mine.used) dim(`This time trial was not used: ${mine.reason}`);
}
