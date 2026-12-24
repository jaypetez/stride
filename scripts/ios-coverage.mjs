#!/usr/bin/env node
// iOS line-coverage floors (IOS-071), the Swift twin of Android's Kover floors
// (android/build-logic/.../CoverageFloors.kt, AUD-038).
//
//   xcrun xccov view --report --json Test.xcresult > coverage.json   # macOS, CI
//   node scripts/ios-coverage.mjs coverage.json [more.json ...]      # any OS
//
// The iOS workflow runs the app's tests with coverage on (the Stride scheme sets
// `gatherCoverageData`), has `xccov` write one JSON report per device (each runs
// on its own Mac, IOS-106), and feeds those files here. Several reports are
// combined by `combineReports`, which can only understate the joint coverage. This script only reads JSON, so its rules are unit-tested in
// `pnpm test:scripts` on Windows and Ubuntu.
//
// The app is one Xcode target (Stride.app), so the floors apply to the folders
// under ios/Stride/ the way Kover applies them to Gradle modules:
//   - core folders (Store, Sync, Garmin, Secrets):   80% of lines
//   - each feature (Features/<Name>):                 50%
//   - the whole app target:                           60%
// Other folders (App, Navigation, DesignSystem, ...) count towards the app
// total only. RATCHETS hold units still below their tier at a floor just under
// today's coverage: raise them as tests land, delete them at the tier, and never
// lower one silently (docs/testing/coverage.md).
//
// It prints a Markdown table (and appends it to $GITHUB_STEP_SUMMARY in
// Actions) and exits 1 when any unit is below its floor, 2 on unusable input.
import { appendFileSync, readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

/** The xccov target the floors apply to. */
export const APP_TARGET = 'Stride.app';

/** Tier floors, in percent of executable lines. */
export const TIERS = { core: 80, feature: 50, app: 60 };

/** Folders under ios/Stride/ held to the core tier. */
export const CORE_AREAS = ['Store', 'Sync', 'Garmin', 'Secrets'];

/** The unit name for the whole app target. */
export const APP_UNIT = 'Stride.app';

/**
 * Units still below their tier: floor = today's coverage, floored to a whole
 * percent (measured on the iOS workflow). Raise as tests land; delete at the tier.
 */
export const RATCHETS = {};

/** Source files that never count: generated code (scripts/brand-ios.mjs). */
export const EXCLUDED = [/\.generated\.swift$/];

/**
 * The path of a source file relative to ios/Stride/, or null when it is not an
 * app source (tests, packages, SDK files). xccov reports absolute paths.
 */
export function appRelativePath(path) {
  const match = /(?:^|\/)ios\/Stride\/(.+)$/.exec(String(path).replaceAll('\\', '/'));
  return match ? match[1] : null;
}

/** The unit a source file belongs to: `Store`, `Features/Plan`, `App`, ... */
export function unitFor(relPath) {
  const parts = relPath.split('/');
  if (parts.length < 2) return '(root)';
  if (parts[0] === 'Features') return parts.length > 2 ? `Features/${parts[1]}` : 'Features';
  return parts[0];
}

/** The floor for a unit, or null when it only counts towards the app total. */
export function floorFor(unit, ratchets = RATCHETS) {
  if (Object.hasOwn(ratchets, unit)) return ratchets[unit];
  if (unit === APP_UNIT) return TIERS.app;
  if (CORE_AREAS.includes(unit)) return TIERS.core;
  if (unit.startsWith('Features/')) return TIERS.feature;
  return null;
}

/** The tier a unit belongs to once its ratchet is gone (for stale-ratchet notes). */
export function tierFor(unit) {
  return floorFor(unit, {});
}

/**
 * Combines the reports of several test runs of the same app (iPhone and iPad).
 * The JSON has line counts, not which lines ran, so per file the best single run
 * counts: the lines both runs cover together are at least that many. The result
 * can be lower than the true joint coverage, never higher, so a floor that
 * passes here holds. Files only one report has are kept.
 */
export function combineReports(reports, target = APP_TARGET) {
  const files = new Map();
  for (const report of reports) {
    const app = appTarget(report, target);
    for (const file of app.files ?? []) {
      const key = file.path ?? file.name ?? '';
      const seen = files.get(key);
      const better = !seen || (Number(file.coveredLines) || 0) > (Number(seen.coveredLines) || 0);
      if (better) files.set(key, file);
    }
  }
  return { targets: [{ name: target, files: [...files.values()] }] };
}

function appTarget(report, target) {
  const app = report?.targets?.find((t) => t.name === target);
  if (!app) {
    const names = (report?.targets ?? []).map((t) => t.name).join(', ') || 'none';
    throw new Error(`no "${target}" target in the coverage report (targets: ${names})`);
  }
  return app;
}

/**
 * Sums an `xccov view --report --json` report into per-unit line counts for
 * the app target. Throws when the target is missing (coverage was not gathered).
 */
export function summarize(report, target = APP_TARGET) {
  const app = appTarget(report, target);
  const units = new Map();
  const total = { covered: 0, executable: 0 };
  for (const file of app.files ?? []) {
    const rel = appRelativePath(file.path ?? file.name ?? '');
    if (rel === null || EXCLUDED.some((re) => re.test(rel))) continue;
    const covered = Number(file.coveredLines) || 0;
    const executable = Number(file.executableLines) || 0;
    const unit = unitFor(rel);
    const sum = units.get(unit) ?? { covered: 0, executable: 0, files: 0 };
    sum.covered += covered;
    sum.executable += executable;
    sum.files += 1;
    units.set(unit, sum);
    total.covered += covered;
    total.executable += executable;
  }
  return { total, units };
}

/** Coverage in percent, or null when there is nothing to cover. */
export function percent({ covered, executable }) {
  return executable > 0 ? (covered / executable) * 100 : null;
}

/**
 * Checks every unit against its floor. A unit with a floor and no executable
 * lines is reported but never fails (an empty folder is not a regression).
 */
export function evaluate(summary, ratchets = RATCHETS) {
  const rows = [];
  const add = (unit, counts) => {
    const pct = percent(counts);
    const floor = floorFor(unit, ratchets);
    const tier = tierFor(unit);
    const failed = floor !== null && pct !== null && pct < floor;
    const notes = [];
    if (Object.hasOwn(ratchets, unit)) {
      notes.push(`ratchet (tier ${tier ?? 'none'}%)`);
      if (tier !== null && pct !== null && pct >= tier)
        notes.push('at its tier: delete the ratchet');
    }
    rows.push({ unit, ...counts, pct, floor, failed, notes });
  };
  add(APP_UNIT, summary.total);
  const sorted = [...summary.units.entries()].sort(([a], [b]) => a.localeCompare(b));
  for (const [unit, counts] of sorted) add(unit, counts);
  const unknown = Object.keys(ratchets).filter((u) => u !== APP_UNIT && !summary.units.has(u));
  return { rows, failed: rows.filter((r) => r.failed), unknownRatchets: unknown };
}

const fmt = (pct) => (pct === null ? 'n/a' : `${pct.toFixed(1)}%`);

/** The Markdown report for the job summary. */
export function renderMarkdown({ rows, failed, unknownRatchets }) {
  const lines = [
    '### iOS line coverage (IOS-071)',
    '',
    '| Unit | Lines | Coverage | Floor | |',
    '|---|---:|---:|---:|---|',
  ];
  for (const r of rows) {
    const status = r.floor === null ? '' : r.failed ? '❌' : r.pct === null ? '–' : '✅';
    const note = r.notes.length ? ` ${r.notes.join('; ')}` : '';
    const floor = r.floor === null ? '–' : `${r.floor}%`;
    lines.push(
      `| ${r.unit} | ${r.covered}/${r.executable} | ${fmt(r.pct)} | ${floor} | ${status}${note} |`,
    );
  }
  lines.push('');
  if (unknownRatchets.length) {
    lines.push(
      `Ratchets for units with no sources: ${unknownRatchets.join(', ')}. Delete them.`,
      '',
    );
  }
  lines.push(
    failed.length
      ? `**${failed.length} below the floor:** ${failed.map((r) => r.unit).join(', ')}. Add tests; never lower a floor to get green.`
      : 'Every unit is at or above its floor.',
    '',
  );
  return lines.join('\n');
}

const readReport = (file) => JSON.parse(readFileSync(file, 'utf8'));

/** CLI entry: returns the exit code. */
export function main(argv, env = process.env, out = console) {
  if (argv.length === 0 || argv.includes('--help')) {
    out.error('usage: node scripts/ios-coverage.mjs <xccov-report.json> [more reports...]');
    return 2;
  }
  let result;
  try {
    result = evaluate(summarize(combineReports(argv.map(readReport))));
  } catch (error) {
    out.error(`ios-coverage: ${error.message}`);
    if (env.GITHUB_ACTIONS) out.log(`::error::ios-coverage: ${error.message}`);
    return 2;
  }
  const markdown = renderMarkdown(result);
  out.log(markdown);
  if (env.GITHUB_STEP_SUMMARY) appendFileSync(env.GITHUB_STEP_SUMMARY, `${markdown}\n`);
  if (env.GITHUB_ACTIONS) {
    for (const r of result.failed) {
      out.log(`::error::iOS coverage: ${r.unit} is at ${fmt(r.pct)}, below its ${r.floor}% floor`);
    }
  }
  return result.failed.length ? 1 : 0;
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? '').href) {
  process.exitCode = main(process.argv.slice(2));
}
