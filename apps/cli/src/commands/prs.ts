import { demoPersonalRecords, formatEffortTime } from '@stride/core';
import type { PersonalRecords } from '@stride/schemas';
import { loadApp, refNowIso } from '../app';
import { dim, heading, info, success } from '../ui';

/**
 * `stride prs` (RACE-013): personal records per standard distance with the PR
 * history. Live reads the durable ledger (segment efforts kept past the 7-day
 * raw cache plus whole-race times, overrides applied); `--demo` uses the
 * bundled fixtures. `--json` prints the table as JSON.
 */
export async function prsCommand(opts: { demo?: boolean; json?: boolean } = {}): Promise<void> {
  const app = loadApp();
  const asOf = refNowIso(app.config, opts.demo);
  const table = opts.demo ? demoPersonalRecords(asOf) : await app.store.loadPersonalRecords(asOf);
  if (opts.json) {
    console.log(JSON.stringify(table, null, 2));
    return;
  }
  printPersonalRecords(table);
}

export function printPersonalRecords(table: PersonalRecords): void {
  heading('Personal records');
  if (table.records.length === 0) {
    info('  No personal records yet. Sync runs with GPS streams, or race a standard distance.');
    return;
  }
  for (const r of table.records) {
    const time = formatEffortTime(r.best.timeSec);
    const how = r.best.method === 'race' ? 'race' : 'best segment';
    const gain = r.improvementSec ? ` (-${formatEffortTime(r.improvementSec)})` : '';
    const line = `  ${r.label.padEnd(14)} ${time.padStart(8)}  ${r.best.date}  ${r.best.activityName} · ${how}${gain}`;
    if (r.isNew) success(`${line}  NEW PR`);
    else info(line);
    if (r.history.length > 1) {
      const prior = r.history
        .slice(0, -1)
        .map((e) => `${formatEffortTime(e.timeSec)} (${e.date})`)
        .join(' → ');
      dim(`    history: ${prior}`);
    }
  }
  if (table.missing.length > 0) dim(`\n  No effort yet: ${table.missing.join(', ')}`);
  dim(`  "NEW PR" = set in the last ${table.newWindowDays} days (as of ${table.asOf}).`);
}
