import type { AthleteProfile, PacesView, Units } from '@stride/schemas';
import { pacesView } from './coach/paces';
import { DEMO_PROFILE } from './fixtures';
import type { LocalStore } from './store/index';
import { demoVdotInputs, loadVdotInputs } from './time-trials';

/**
 * PLAN-044: gathers the pace ladder view's inputs (the bundled demo data or the
 * store) for `GET /paces`, `stride paces` and the web "Paces" card. The view
 * itself is `coach/paces.ts`. Read-only.
 */

const profileUnits = (p: AthleteProfile | null): Units => p?.units ?? 'metric';

/** Demo: the bundled history's races, profile and loads; units default to the demo profile's. */
export function demoPacesView(nowIso: string, units?: Units): PacesView {
  return pacesView(demoVdotInputs(nowIso), units ?? profileUnits(DEMO_PROFILE));
}

/** Live: the store's races, time trials, profile and loads; units default to the profile's. Read-only. */
export async function loadPacesView(
  store: LocalStore,
  nowIso: string,
  units?: Units,
): Promise<PacesView> {
  const [inputs, profile] = await Promise.all([
    loadVdotInputs(store, nowIso),
    units ? Promise.resolve(null) : store.loadProfile(),
  ]);
  return pacesView(inputs, units ?? profileUnits(profile));
}
