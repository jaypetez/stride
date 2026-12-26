#!/usr/bin/env node
// Warns when the committed Baseline Profile is not a generated one (RVP-072, ANDF-011).
//
// android-nightly.yml generates the profile on an emulator and a person commits it, so nothing else notices when the
// hand-written seed is back, or when a main screen was rebuilt in a package the profile has never seen.
//
//   node scripts/baseline-profile.mjs [profile]
//
// Always exits 0: a stale profile makes the app slower to start, not wrong. In GitHub Actions it is an annotation.
import { existsSync, readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

export const PROFILE = 'android/app/src/main/generated/baselineProfiles/baseline-prof.txt';

/** The packages of the screens BaselineProfileGenerator opens: start-up and Today, a run, plan week, session, race. */
export const SCREENS = ['app', 'activities', 'plan', 'race', 'session', 'today'].map((name) =>
  name === 'app' ? 'Lorg/stride/app/' : `Lorg/stride/feature/${name}/`,
);

/** What is wrong with a profile's `text`, in plain words; empty for a generated profile of all SCREENS. */
export function problems(text) {
  const rules = text.split('\n').filter((line) => line.trim() !== '' && !line.startsWith('#'));
  if (rules.length === 0) return ['it has no rules'];
  // A generated profile names every class and method; only a person writes wildcards.
  const wildcards = rules.filter((rule) => rule.includes('*')).length;
  if (wildcards > 0) return [`it is the hand-written seed (${wildcards} wildcard rules)`];
  const methods = rules.filter((rule) => /^[HSP]+L/.test(rule));
  const missing = SCREENS.filter((screen) => !methods.some((rule) => rule.includes(screen)));
  return missing.length > 0 ? [`it has no methods of ${missing.join(', ')}`] : [];
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const path = process.argv[2] ?? PROFILE;
  const found = existsSync(path) ? problems(readFileSync(path, 'utf8')) : ['it is not there'];
  const prefix = process.env.GITHUB_ACTIONS ? `::warning file=${path}::` : 'warning: ';
  for (const problem of found) {
    console.log(
      `${prefix}Baseline Profile: ${problem}. Commit the baseline-profile artifact of the Android Nightly run.`,
    );
  }
  if (found.length === 0) console.log('Baseline Profile: generated, with every main screen');
}
