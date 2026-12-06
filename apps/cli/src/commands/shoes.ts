import { demoShoes, ShoeError, setShoeRetireLimit, shoesReport, stravaShoeUrl } from '@stride/core';
import type { Shoe, ShoeMileage } from '@stride/schemas';
import pc from 'picocolors';
import { loadApp } from '../app';
import { dim, errorMsg, heading, info, success } from '../ui';

/**
 * Parse `--set-limit <id> <km>`. Returns the id and km, or an error message.
 * The km must be a plain number above 0 and at most 5000.
 */
export function parseSetLimit(values: string[]): { id: string; km: number } | { error: string } {
  if (values.length !== 2) {
    return {
      error: '--set-limit takes a shoe id and a distance in km, e.g. --set-limit g123 800.',
    };
  }
  const [id, rawKm] = values;
  const km = /^\d+(\.\d+)?$/.test(rawKm.trim()) ? Number(rawKm.trim()) : Number.NaN;
  if (!(km > 0 && km <= 5000)) {
    return {
      error: `The retire limit must be a number of km above 0 and at most 5000 (got "${rawKm}").`,
    };
  }
  return { id, km };
}

function bar(fraction: number, width = 20): string {
  const filled = Math.max(0, Math.min(width, Math.round(fraction * width)));
  return `${'█'.repeat(filled)}${'░'.repeat(width - filled)}`;
}

function printShoe(s: ShoeMileage): void {
  const color = s.status === 'retire' ? pc.red : s.status === 'warn' ? pc.yellow : pc.green;
  const label = s.status === 'retire' ? 'retire' : s.status === 'warn' ? 'retire soon' : 'ok';
  const tags = [s.primary ? 'primary' : '', s.retired ? 'retired on Strava' : '']
    .filter(Boolean)
    .join(', ');
  info(`  ${pc.bold(s.name)} ${pc.dim(`(${s.id})`)}${tags ? pc.dim(` · ${tags}`) : ''}`);
  info(
    `    ${color(bar(s.fraction))} ${s.distanceKm} / ${s.retireLimitKm} km (${s.percent}%) ${color(label)}`,
  );
  dim(
    `    ${s.remainingKm} km left · ${s.distanceSource === 'strava' ? "Strava's total" : `${s.activityCount} runs counted by Stride`}`,
  );
  const url = stravaShoeUrl(s.id);
  if (url) dim(`    View on Strava: ${url}`);
}

/**
 * `stride shoes [--demo] [--set-limit <id> <km>] [--json]` (RACE-021): list
 * every shoe's mileage against its retirement distance, warning at >= 90% and
 * flagging "retire" at >= 100%. `--set-limit` writes a shoe's limit to the
 * local store (demo: applied in memory only, nothing saved).
 */
export async function shoesCommand(opts: {
  demo?: boolean;
  setLimit?: string[];
  json?: boolean;
}): Promise<void> {
  const app = loadApp();
  let shoes: Shoe[] = opts.demo ? demoShoes() : await app.store.loadShoes();
  let updated: string | undefined;

  if (opts.setLimit) {
    const parsed = parseSetLimit(opts.setLimit);
    if ('error' in parsed) {
      errorMsg(parsed.error);
      return;
    }
    try {
      shoes = opts.demo
        ? setShoeRetireLimit(shoes, parsed.id, parsed.km)
        : await app.store.updateShoes((current) =>
            setShoeRetireLimit(current, parsed.id, parsed.km),
          );
    } catch (err) {
      if (err instanceof ShoeError) {
        errorMsg(err.message);
        return;
      }
      throw err;
    }
    updated = parsed.id;
  }

  const report = shoesReport(shoes);
  if (opts.json) {
    console.log(
      JSON.stringify({ ...report, ...(updated ? { updated, saved: !opts.demo } : {}) }, null, 2),
    );
    return;
  }

  if (updated) {
    const shoe = report.shoes.find((s) => s.id === updated);
    if (shoe) {
      success(
        `${opts.demo ? 'Demo (not saved): ' : ''}${shoe.name} now retires at ${shoe.retireLimitKm} km.`,
      );
    }
  }
  heading('Shoes');
  if (report.shoes.length === 0) {
    info('  No shoes yet. Add shoes on Strava, then run `stride sync`.');
    return;
  }
  for (const s of report.shoes) printShoe(s);
  dim('\n  Powered by Strava');
}
