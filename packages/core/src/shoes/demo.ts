import { Shoe } from '@stride/schemas';
import { DEMO_NOW_ISO } from '../fixtures';

/**
 * Demo shoe ledger (RACE-021): two shoes, one near retirement. Kept apart from
 * the demo activity history (`fixtures.ts`) so the demo training load, and the
 * science goldens built from it, do not move.
 *
 * - "Daily trainer" (primary): 652.4 km of 700 → 93% → `warn` (retire soon).
 *   Strava's total wins over its small ledger.
 * - "Race flats": no Strava total, so the ledger (3 runs) is the distance;
 *   `ok` against a 400 km limit.
 */
export function demoShoes(nowIso: string = DEMO_NOW_ISO): Shoe[] {
  return [
    Shoe.parse({
      id: 'g10001',
      name: 'Daily trainer',
      primary: true,
      retired: false,
      retireLimitKm: 700,
      stravaDistanceKm: 652.4,
      stravaSyncedAt: nowIso,
      ledger: { 'demo-d1': 10.2, 'demo-d2': 8.1, 'demo-d3': 12.4 },
    }),
    Shoe.parse({
      id: 'g10002',
      name: 'Race flats',
      primary: false,
      retired: false,
      retireLimitKm: 400,
      ledger: { 'demo-r1': 10.0, 'demo-r2': 5.0, 'demo-r3': 21.1 },
    }),
  ];
}
