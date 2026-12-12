import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import {
  checkQuarantine,
  hasIssueUrl,
  isTestFile,
  scanSource,
  today,
} from './check-quarantine.mjs';

// This file is itself a scanned test file, so the skip calls in the fixtures
// are assembled at runtime and never appear literally in the source.
const SKIP = ['it', 'skip'].join('.');
const TEST_SKIP = ['test', 'skip'].join('.');
const FIXME = ['test', 'fixme'].join('.');
const DESCRIBE_SKIP = ['describe', 'concurrent', 'skip'].join('.');
const IGNORE = `@${'Ignore'}`;
const DISABLED = `@${'org.junit.jupiter.api.Disabled'}`;

const NOW = '2026-12-11';
const ISSUE = 'https://github.com/jaypetez/stride/issues/999';
const marker = (until = '2026-12-20', url = ISSUE) => `// quarantine: ${url} until ${until}`;
const rules = (rel, src, now = NOW) => scanSource(rel, src, now).map((f) => f.rule);

test('a quarantined test with an issue and an expiry passes', () => {
  const src = `${marker()}\n${SKIP}('drops a frame', () => {});\n`;
  assert.deepEqual(rules('a.test.ts', src), []);
});

test('the marker may sit on the same line', () => {
  assert.deepEqual(rules('a.test.ts', `${SKIP}('x', () => {}); ${marker()}\n`), []);
});

test('the marker may sit above other comment lines', () => {
  const src = `${marker()}\n// Times out on a loaded Windows runner.\n${SKIP}('x', () => {});\n`;
  assert.deepEqual(rules('a.test.ts', src), []);
});

test('a skip with no marker fails', () => {
  const f = scanSource('a.test.ts', `\n  ${SKIP}('x', () => {});\n`, NOW);
  assert.equal(f.length, 1);
  assert.deepEqual([f[0].rule, f[0].line, f[0].col], ['missing-marker', 2, 3]);
});

test('a marker separated by code does not count', () => {
  const src = `${marker()}\nconst a = 1;\n${SKIP}('x', () => {});\n`;
  assert.deepEqual(rules('a.test.ts', src), ['missing-marker']);
});

test('a marker without an issue URL fails', () => {
  const src = `// quarantine: see #999 until 2026-12-20\n${SKIP}('x', () => {});\n`;
  assert.deepEqual(rules('a.test.ts', src), ['missing-issue']);
});

test('a non-GitHub-issue URL does not count as the linked issue', () => {
  const src = `${marker('2026-12-20', 'https://github.com/jaypetez/stride/pull/12')}\n${SKIP}('x', () => {});\n`;
  assert.deepEqual(rules('a.test.ts', src), ['missing-issue']);
});

test('only an https github.com issue URL counts', () => {
  for (const url of [
    'https://github.com.evil.example/jaypetez/stride/issues/1',
    'https://evil.example/github.com/jaypetez/stride/issues/1',
    'http://github.com/jaypetez/stride/issues/1',
    'https://github.com/jaypetez/stride/issues/abc',
  ]) {
    assert.equal(hasIssueUrl(`quarantine: ${url} until 2026-12-20`), false, url);
  }
  assert.equal(hasIssueUrl(`quarantine: (${ISSUE}) until 2026-12-20`), true);
});

test('a marker without an expiry fails', () => {
  const src = `// quarantine: ${ISSUE}\n${SKIP}('x', () => {});\n`;
  assert.deepEqual(rules('a.test.ts', src), ['missing-expiry']);
});

test('an impossible expiry date fails', () => {
  assert.deepEqual(rules('a.test.ts', `${marker('2026-02-30')}\n${SKIP}('x', () => {});\n`), [
    'bad-expiry',
  ]);
});

test('an expired quarantine fails; the last day still passes', () => {
  const src = (until) => `${marker(until)}\n${SKIP}('x', () => {});\n`;
  assert.deepEqual(rules('a.test.ts', src('2026-12-10')), ['expired']);
  assert.deepEqual(rules('a.test.ts', src(NOW)), []);
});

test('a quarantine longer than two weeks fails', () => {
  const src = (until) => `${marker(until)}\n${SKIP}('x', () => {});\n`;
  assert.deepEqual(rules('a.test.ts', src('2026-12-25')), []); // 14 days
  assert.deepEqual(rules('a.test.ts', src('2026-12-26')), ['too-long']);
});

test('chained, describe, Playwright and no-arg skips are all caught', () => {
  for (const line of [
    `${DESCRIBE_SKIP}('suite', () => {});`,
    `${SKIP}.each([1, 2])('case %d', () => {});`,
    `${FIXME}('renders the map', async () => {});`,
    `  ${TEST_SKIP}();`,
  ]) {
    assert.deepEqual(rules('apps/web/e2e/map.spec.ts', `${line}\n`), ['missing-marker'], line);
  }
});

test('environment skips are not quarantines', () => {
  for (const line of [
    `it.skipIf(process.platform === 'win32')('mode 0600', () => {});`,
    `it.runIf(hasAndroid)('bundles the page', () => {});`,
    `${TEST_SKIP}(browserName === 'webkit', 'no WebGL on webkit');`,
    `// ${SKIP}('commented out', () => {});`,
    `const skipped = results.skip;`,
  ]) {
    assert.deepEqual(rules('a.test.ts', `${line}\n`), [], line);
  }
});

test('JUnit and kotlin.test ignores need a marker; stacked annotations are walked', () => {
  const bare = `class T {\n  ${IGNORE}\n  @Test fun x() {}\n}\n`;
  assert.deepEqual(rules('android/core/science/src/commonTest/kotlin/T.kt', bare), [
    'missing-marker',
  ]);
  const ok = `class T {\n  ${marker()}\n  @Test\n  ${DISABLED}("flaky: #999")\n  fun x() {}\n}\n`;
  assert.deepEqual(rules('android/app/src/test/kotlin/T.kt', ok), []);
});

test('Swift Testing .disabled and unconditional XCTSkip need a marker', () => {
  const disabled = `@Test(${'.disabled'}("flaky")) func x() {}\n`;
  assert.deepEqual(rules('ios/StrideTests/TodayTests.swift', disabled), ['missing-marker']);
  const xct = `func testX() throws {\n  throw ${'XCTSkip'}("flaky")\n}\n`;
  assert.deepEqual(rules('ios/StrideTests/TodayTests.swift', xct), ['missing-marker']);
  const cond = `func testX() throws {\n  try XCTSkipIf(isCI, "needs a device")\n}\n`;
  assert.deepEqual(rules('ios/StrideTests/TodayTests.swift', cond), []);
});

test('isTestFile picks test sources only', () => {
  for (const rel of [
    'packages/core/test/planner.test.ts',
    'apps/web/src/App.test.tsx',
    'scripts/osv-gate.test.mjs',
    'apps/web/e2e/fixtures.ts',
    'android/app/src/test/kotlin/a/B.kt',
    'android/core/science/src/commonTest/kotlin/a/B.kt',
    'android/app/src/androidTest/kotlin/a/B.kt',
    'ios/StrideTests/TodayTests.swift',
    'ios/Packages/StrideEngine/Tests/StrideEngineTests/Golden.swift',
  ]) {
    assert.equal(isTestFile(rel), true, rel);
  }
  for (const rel of [
    'packages/core/src/coach/guardrail.ts',
    'android/app/src/main/kotlin/a/B.kt',
    'ios/Stride/Features/Today/TodayView.swift',
    'docs/testing/flaky-tests.md',
  ]) {
    assert.equal(isTestFile(rel), false, rel);
  }
});

test('today() honours STRIDE_NOW and rejects garbage', () => {
  assert.equal(today({ STRIDE_NOW: '2026-12-11T23:00:00Z' }), '2026-12-11');
  assert.throws(() => today({ STRIDE_NOW: 'soon' }), /not a date/);
});

function fixtureRepo(files) {
  const root = mkdtempSync(join(tmpdir(), 'quarantine-'));
  for (const [rel, body] of Object.entries(files)) {
    mkdirSync(dirname(join(root, rel)), { recursive: true });
    writeFileSync(join(root, rel), body);
  }
  return root;
}

test('checkQuarantine walks the tree and skips build output and node_modules', () => {
  const root = fixtureRepo({
    'packages/a/test/ok.test.ts': `${marker()}\n${SKIP}('x', () => {});\n`,
    'packages/a/node_modules/dep/x.test.js': `${SKIP}('x', () => {});\n`,
    'android/app/build/tmp/T.kt': `${IGNORE}\n`,
    'packages/a/src/notatest.ts': `${SKIP}('x', () => {});\n`,
  });
  const r = checkQuarantine(root, NOW);
  assert.deepEqual([r.ok, r.files, r.findings], [true, 1, []]);
});

const SCRIPT = join(dirname(fileURLToPath(import.meta.url)), 'check-quarantine.mjs');
const run = (root, now = NOW) =>
  spawnSync(process.execPath, [SCRIPT, root], {
    encoding: 'utf8',
    env: { ...process.env, STRIDE_NOW: now, GITHUB_ACTIONS: '' },
  });

test('the CLI exits 1 with file:line:col [rule] on an untracked skip', () => {
  const root = fixtureRepo({ 'a/b.test.ts': `\n${SKIP}('x', () => {});\n` });
  const r = run(root);
  assert.equal(r.status, 1);
  assert.match(r.stdout, /a\/b\.test\.ts:2:1 \[missing-marker\]/);
  assert.match(r.stdout, /docs\/testing\/flaky-tests\.md/);
});

test('the CLI exits 0 on a clean tree, and fails once STRIDE_NOW passes the expiry', () => {
  const root = fixtureRepo({ 'a/b.test.ts': `${marker('2026-12-20')}\n${SKIP}('x', () => {});\n` });
  assert.equal(run(root).status, 0);
  const late = run(root, '2026-12-21T00:00:00Z');
  assert.equal(late.status, 1);
  assert.match(late.stdout, /\[expired\]/);
});
