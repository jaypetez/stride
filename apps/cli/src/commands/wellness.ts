import { buildCoachContext, checkInDateError, restingHrTrend } from '@stride/core';
import { WellnessDay } from '@stride/schemas';
import { getProfile, loadApp, todayKey } from '../app';
import { errorMsg, heading, printReadiness, success } from '../ui';

/**
 * Parse a CLI resting-HR value (`--rhr 52`). Returns the bpm, or an error
 * message when it is not a whole number in WellnessDay's 25-150 range.
 */
export function parseRhr(raw: string): { bpm: number } | { error: string } {
  const bpm = /^\d+$/.test(raw.trim()) ? Number(raw.trim()) : Number.NaN;
  return WellnessDay.shape.restingHr.safeParse(bpm).success
    ? { bpm }
    : { error: `--rhr must be a whole number of bpm between 25 and 150 (got "${raw}").` };
}

/**
 * `stride wellness add --rhr <bpm> [--hrv <ms>] [--sleep <h>] [--date <d>]`:
 * record a morning check-in (RACE-023) in the local store (one per day; a
 * second entry for the same day replaces the first), then print the resting-HR
 * trend and today's readiness.
 */
export async function wellnessAddCommand(opts: {
  rhr: string;
  hrv?: string;
  sleep?: string;
  date?: string;
  json?: boolean;
}): Promise<void> {
  const app = loadApp();
  const rhr = parseRhr(opts.rhr);
  if ('error' in rhr) {
    errorMsg(rhr.error);
    return;
  }
  const parsed = WellnessDay.safeParse({
    date: opts.date ?? todayKey(app.config),
    restingHr: rhr.bpm,
    ...(opts.hrv !== undefined ? { hrv: Number(opts.hrv) } : {}),
    ...(opts.sleep !== undefined ? { sleepHours: Number(opts.sleep) } : {}),
  });
  if (!parsed.success) {
    const detail = parsed.error.issues.map((i) => `${i.path.join('.')}: ${i.message}`).join('; ');
    errorMsg(`Invalid check-in — ${detail}`);
    return;
  }
  const dateError = checkInDateError(parsed.data.date, todayKey(app.config));
  if (dateError) {
    errorMsg(dateError);
    return;
  }
  await app.store.upsertWellness(parsed.data);

  // Report what was actually persisted: re-read the store and pick the saved
  // day back out of it (this also proves the write landed).
  const wellness = await app.store.loadWellness();
  const day = wellness.find((d) => d.date === parsed.data.date);
  if (!day) {
    errorMsg('The check-in was not found in the store after saving.');
    return;
  }

  // Trend and readiness as of the check-in's day, from the stored series.
  const profile = await getProfile(app.store);
  const context = buildCoachContext({
    activities: await app.store.loadActivities(),
    profile,
    asOfDate: day.date,
    dailyLoads: await app.store.loadDailyLoads(),
    wellness,
  });
  const trend = restingHrTrend(wellness, day.date);

  if (opts.json) {
    console.log(
      JSON.stringify({ day, saved: true, trend, readiness: context.readiness ?? null }, null, 2),
    );
    return;
  }
  success(`Saved resting HR ${day.restingHr} bpm for ${day.date}.`);
  heading('Readiness');
  if (context.readiness) printReadiness(context.readiness, trend);
}
