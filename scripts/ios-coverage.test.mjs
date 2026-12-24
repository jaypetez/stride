import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import {
  APP_UNIT,
  appRelativePath,
  combineReports,
  evaluate,
  floorFor,
  main,
  RATCHETS,
  renderMarkdown,
  summarize,
  TIERS,
  unitFor,
} from './ios-coverage.mjs';

const ROOT = '/Users/runner/work/stride/stride/ios';
const file = (rel, covered, executable) => ({
  name: rel.split('/').at(-1),
  path: `${ROOT}/${rel}`,
  coveredLines: covered,
  executableLines: executable,
  lineCoverage: executable ? covered / executable : 0,
});

// The shape `xcrun xccov view --report --json` writes (trimmed).
const report = (files, extraTargets = []) => ({
  coveredLines: 0,
  executableLines: 0,
  lineCoverage: 0,
  targets: [
    { name: 'GRDB', files: [file('../SourcePackages/GRDB/Database.swift', 0, 500)] },
    { name: 'Stride.app', files },
    { name: 'StrideTests.xctest', files: [file('StrideTests/StoreTests.swift', 90, 100)] },
    ...extraTargets,
  ],
});

const healthy = [
  file('Stride/App/StrideApp.swift', 7, 10),
  file('Stride/Store/StrideStore.swift', 90, 100),
  file('Stride/Secrets/KeychainSecretStore.swift', 45, 50),
  file('Stride/Features/Plan/PlanScreen.swift', 30, 50),
  file('Stride/Features/Plan/Week/WeekRow.swift', 10, 10),
  file('Stride/DesignSystem/Tokens.generated.swift', 0, 400),
];

const quiet = () => {
  const logs = [];
  return { logs, out: { log: (m) => logs.push(m), error: (m) => logs.push(m) } };
};

test('app-relative paths keep app sources and drop tests, packages and SDK files', () => {
  assert.equal(
    appRelativePath(`${ROOT}/Stride/Store/StrideStore.swift`),
    'Store/StrideStore.swift',
  );
  assert.equal(appRelativePath('ios\\Stride\\Sync\\Sync.swift'), 'Sync/Sync.swift');
  assert.equal(appRelativePath(`${ROOT}/StrideTests/StoreTests.swift`), null);
  assert.equal(
    appRelativePath(`${ROOT}/Packages/StrideEngine/Sources/StrideEngine/Engine.swift`),
    null,
  );
  assert.equal(appRelativePath('/Applications/Xcode.app/SwiftUI.swift'), null);
});

test('units are the top-level folder, and Features/<Name> for features', () => {
  assert.equal(unitFor('Store/StrideStore.swift'), 'Store');
  assert.equal(unitFor('Garmin/Fit/FitDecoder.swift'), 'Garmin');
  assert.equal(unitFor('Features/Plan/Adapt/Adapt.swift'), 'Features/Plan');
  assert.equal(unitFor('Features/Shared.swift'), 'Features');
  assert.equal(unitFor('Top.swift'), '(root)');
});

test('floors follow the Kover tiers: core 80, feature 50, app 60, others none', () => {
  assert.deepEqual(TIERS, { core: 80, feature: 50, app: 60 });
  for (const core of ['Store', 'Sync', 'Garmin', 'Secrets']) assert.equal(floorFor(core, {}), 80);
  assert.equal(floorFor('Features/Today', {}), 50);
  assert.equal(floorFor(APP_UNIT, {}), 60);
  assert.equal(floorFor('App', {}), null);
  assert.equal(floorFor('DesignSystem', {}), null);
  assert.equal(floorFor('Features', {}), null);
});

test('a ratchet overrides the tier, and the committed ratchets sit at or below it', () => {
  assert.equal(floorFor('Sync', { Sync: 41 }), 41);
  for (const [unit, floor] of Object.entries(RATCHETS)) {
    const tier = floorFor(unit, {});
    assert.ok(Number.isInteger(floor) && floor >= 0, `${unit}: whole-percent floor`);
    assert.ok(
      tier !== null && floor < tier,
      `${unit}: a ratchet must be below its tier (${tier}%)`,
    );
  }
});

test('summarize sums the app target by unit and skips generated code and other targets', () => {
  const { total, units } = summarize(report(healthy));
  assert.deepEqual(total, { covered: 182, executable: 220 });
  assert.deepEqual(units.get('Features/Plan'), { covered: 40, executable: 60, files: 2 });
  assert.deepEqual(units.get('Store'), { covered: 90, executable: 100, files: 1 });
  assert.equal(units.has('DesignSystem'), false);
});

test('summarize fails loudly when the app target is missing', () => {
  assert.throws(
    () => summarize({ targets: [{ name: 'GRDB', files: [] }] }),
    /no "Stride\.app" target.*GRDB/,
  );
  assert.throws(() => summarize({}), /targets: none/);
});

test('combining reports counts each file at its best run and keeps files only one run has', () => {
  const iphone = report([
    file('Stride/Store/StrideStore.swift', 90, 100),
    file('Stride/Navigation/Shell.swift', 20, 100),
    file('Stride/Garmin/Client.swift', 9, 10),
  ]);
  const ipad = report([
    file('Stride/Store/StrideStore.swift', 85, 100),
    file('Stride/Navigation/Shell.swift', 60, 100),
    file('Stride/Sync/Sync.swift', 8, 10),
  ]);
  for (const reports of [
    [iphone, ipad],
    [ipad, iphone],
  ]) {
    const { total, units } = summarize(combineReports(reports));
    assert.deepEqual(units.get('Store'), { covered: 90, executable: 100, files: 1 });
    assert.deepEqual(units.get('Navigation'), { covered: 60, executable: 100, files: 1 });
    assert.deepEqual(units.get('Garmin'), { covered: 9, executable: 10, files: 1 });
    assert.deepEqual(units.get('Sync'), { covered: 8, executable: 10, files: 1 });
    assert.deepEqual(total, { covered: 167, executable: 220 });
  }
  assert.deepEqual(summarize(combineReports([iphone])), summarize(iphone));
  assert.throws(() => combineReports([iphone, { targets: [] }]), /no "Stride\.app" target/);
});

test('a healthy report passes every floor', () => {
  const result = evaluate(summarize(report(healthy)), {});
  assert.deepEqual(result.failed, []);
  const plan = result.rows.find((r) => r.unit === 'Features/Plan');
  assert.equal(plan.floor, 50);
  assert.ok(Math.abs(plan.pct - 66.67) < 0.01);
  assert.equal(result.rows[0].unit, APP_UNIT);
});

test('a core folder below 80% fails, and so does the app below 60%', () => {
  const files = [
    file('Stride/Store/StrideStore.swift', 79, 100),
    file('Stride/App/StrideApp.swift', 0, 100),
  ];
  const result = evaluate(summarize(report(files)), {});
  assert.deepEqual(
    result.failed.map((r) => r.unit),
    [APP_UNIT, 'Store'],
  );
});

test('exactly at the floor passes; a unit with no executable lines never fails', () => {
  const files = [
    file('Stride/Garmin/Client.swift', 80, 100),
    file('Stride/Sync/Empty.swift', 0, 0),
  ];
  const result = evaluate(summarize(report(files)), {});
  assert.deepEqual(result.failed, []);
  assert.equal(result.rows.find((r) => r.unit === 'Sync').pct, null);
});

test('ratchets hold a unit below its tier and say when they can go', () => {
  const files = [
    file('Stride/Store/StrideStore.swift', 45, 100),
    file('Stride/Sync/Sync.swift', 85, 100),
  ];
  const summary = summarize(report(files));
  assert.deepEqual(evaluate(summary, { Store: 40 }).failed, []);
  assert.deepEqual(
    evaluate(summary, { Store: 50 }).failed.map((r) => r.unit),
    ['Store'],
  );
  const stale = evaluate(summary, { Store: 40, Sync: 70, Garmin: 10 });
  assert.match(stale.rows.find((r) => r.unit === 'Sync').notes.join(), /delete the ratchet/);
  assert.deepEqual(stale.unknownRatchets, ['Garmin']);
});

test('the Markdown table marks failures and names them', () => {
  const files = [
    file('Stride/Store/StrideStore.swift', 10, 100),
    file('Stride/App/StrideApp.swift', 300, 300),
  ];
  const md = renderMarkdown(evaluate(summarize(report(files)), {}));
  assert.match(md, /\| Store \| 10\/100 \| 10\.0% \| 80% \| ❌ \|/);
  assert.match(md, /\| App \| 300\/300 \| 100\.0% \| – \| {2}\|/);
  assert.match(md, /1 below the floor:\*\* Store/);
  const ok = renderMarkdown(evaluate(summarize(report(healthy)), {}));
  assert.match(ok, /Every unit is at or above its floor/);
});

test('the CLI exits 0/1/2 and appends to the job summary', () => {
  const dir = mkdtempSync(join(tmpdir(), 'ios-coverage-'));
  const good = join(dir, 'good.json');
  const bad = join(dir, 'bad.json');
  const summary = join(dir, 'summary.md');
  writeFileSync(good, JSON.stringify(report(healthy)));
  writeFileSync(bad, JSON.stringify(report([file('Stride/Secrets/Keychain.swift', 1, 100)])));
  writeFileSync(summary, '');

  const env = { GITHUB_ACTIONS: 'true', GITHUB_STEP_SUMMARY: summary };
  const ok = quiet();
  assert.equal(main([good], env, ok.out), 0);
  assert.match(readFileSync(summary, 'utf8'), /iOS line coverage/);

  const failing = quiet();
  assert.equal(main([bad], env, failing.out), 1);
  assert.ok(failing.logs.some((l) => l.startsWith('::error::iOS coverage: Secrets is at 1.0%')));

  // Every report counts: a file only the second has can fail the run, and a missing report is an error.
  assert.equal(main([good, good], {}, quiet().out), 0);
  assert.equal(main([good, bad], {}, quiet().out), 1);
  assert.equal(main([good, join(dir, 'missing.json')], {}, quiet().out), 2);

  assert.equal(main([], {}, quiet().out), 2);
  assert.equal(main([join(dir, 'missing.json')], {}, quiet().out), 2);
  writeFileSync(bad, JSON.stringify({ targets: [] }));
  assert.equal(main([bad], {}, quiet().out), 2);
});
