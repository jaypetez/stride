import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { guard, isChartGeometry, scanSwift, splitSwift } from './ios-engine-guard.mjs';

const APP = 'ios/Stride/Features/Today/TodayView.swift';
const rules = (source, rel = APP) => scanSwift(rel, source).map((f) => f.rule);

// One fixture per rule, each shaped like code a screen might really grow.
const FIXTURES = {
  'raw-kotlin-import': 'import SwiftUI\nimport StrideEngineKt\n',
  'engine-constant': 'let miles = meters / 1609.344\n',
  'engine-context-constant': 'let ctlDays = 42.0\n',
  'engine-formula': 'let pct = 0.8 + 0.2 * exp(-0.0127 * minutes)\n',
  'engine-format': 'Text(String(format: "%d:%02d /km", m, s))\n',
  'bare-allow': 'let x = 1 // engine-guard: allow\n',
};

// Ordinary SwiftUI: layout numbers, opacity, animation durations, dates, a
// 7-day grid, string literals that mention science, and facade calls.
const CLEAN = `import SwiftUI
import StrideEngine

struct TodayView: View {
  @State private var engine: StrideEngine
  let days = 7
  var body: some View {
    VStack(spacing: 12) {
      Text("Marathon: 42.195 km at 1609.344 m per mile") // prose, not maths
      Text(engine.formatPace(secPerKm: plan.today.paceSecPerKm))
      Text(engine.formatDistance(meters: run.distanceM))
      LazyVGrid(columns: Array(repeating: GridItem(), count: 7)) { EmptyView() }
      RoundedRectangle(cornerRadius: 42).frame(width: 320 * 0.5, height: 44)
    }
    .padding(.horizontal, 16)
    .opacity(0.95)
    .animation(.easeInOut(duration: 0.35).speed(0.85), value: days)
    .frame(maxWidth: geometry.size.width - 32)
    Text(date.formatted(date: .abbreviated, time: .omitted))
    ForEach(paces.indices, id: \\.self) { i in Text("\\(i + 1)") }
    TimeZone(secondsFromGMT: 7 * 3600)
  }
}
/* A block comment that mentions exp( and 0.182258 is ignored. */
`;

for (const [rule, source] of Object.entries(FIXTURES)) {
  test(`a ${rule} fixture fails`, () => {
    assert.ok(rules(source).includes(rule), `expected ${rule} in ${JSON.stringify(rules(source))}`);
  });
}

test('the clean fixture passes', () => {
  assert.deepEqual(scanSwift(APP, CLEAN), []);
});

test('each finding names the file, line, column and rule', () => {
  const [f] = scanSwift(APP, 'import SwiftUI\n\nlet a = 0.000104 * v * v\n');
  assert.equal(f.file, APP);
  assert.equal(f.line, 3);
  assert.equal(f.col, 9);
  assert.equal(f.rule, 'engine-constant');
  assert.match(f.message, /Daniels-Gilbert/);
});

test('an allow comment with a reason exempts its line, or the line below', () => {
  assert.deepEqual(rules('let m = 42_195.0 // engine-guard: allow race picker preset\n'), []);
  assert.deepEqual(
    rules('// engine-guard: allow HealthKit unit bridge\nlet mi = m / 1609.344\n'),
    [],
  );
  // ...but only that one line.
  assert.deepEqual(rules('// engine-guard: allow one line\nlet a = 1\nlet mi = m / 1609.344\n'), [
    'engine-constant',
  ]);
});

test('a bare allow exempts nothing and fails itself', () => {
  assert.deepEqual(rules('let mi = m / 1609.344 // engine-guard: allow\n').sort(), [
    'bare-allow',
    'engine-constant',
  ]);
});

test('raw Kotlin imports are caught in their attribute and kind forms; the facade is fine', () => {
  assert.deepEqual(rules('@testable import StrideEngineKt\n'), ['raw-kotlin-import']);
  assert.deepEqual(rules('import struct Shared.Plan\n'), ['raw-kotlin-import']);
  assert.deepEqual(rules('@preconcurrency import StrideScienceKit\n'), ['raw-kotlin-import']);
  assert.deepEqual(rules('import StrideEngine\nimport SwiftData\n'), []);
});

test('engine constants match however the literal is spelled', () => {
  for (const lit of ['42195', '42_195', '42195.0', '1_609.344', '0.1824', '0.182258']) {
    const got = rules(`let k = ${lit}\n`);
    assert.deepEqual(got, lit === '0.1824' ? [] : ['engine-constant'], lit);
  }
});

test('zone fractions and load time constants only count next to a science quantity', () => {
  assert.deepEqual(
    rules('let tZone = thresholdPace * 0.94\n').includes('engine-context-constant'),
    true,
  );
  assert.deepEqual(rules('let atl = ewma(loads, days: 7)\n'), ['engine-context-constant']);
  assert.deepEqual(rules('.opacity(0.94).scaleEffect(1.06)\n'), []);
});

test('arithmetic on a science quantity is a formula; layout arithmetic is not', () => {
  assert.deepEqual(rules('let target = vdot - 1\n'), ['engine-formula']);
  assert.deepEqual(rules('let tsb = 2 * ctlYesterday\n'), ['engine-formula']);
  assert.deepEqual(rules('let m = run.km * 1000\n'), ['engine-formula']);
  assert.deepEqual(rules('let w = proxy.size.width * 0.5 - 8\n'), []);
  // Positions in a list of paces are not paces.
  assert.deepEqual(
    rules('let n = Double(selectedPaceIndex + 1)\nlet last = paces.count - 1\n'),
    [],
  );
});

test('chart geometry may use maths and scale science values, but not engine constants', () => {
  const chart = 'ios/Stride/Charts/PmcChart.swift';
  assert.equal(isChartGeometry(chart), true);
  assert.equal(isChartGeometry('ios/Stride/Features/Load/LoadChartView.swift'), true);
  assert.equal(isChartGeometry(APP), false);
  assert.deepEqual(rules('let y = log(ctl + 1) * scale\nlet r = sqrt(dx * dx)\n', chart), []);
  assert.deepEqual(rules('let y = 1609.344 * scale\n', chart), ['engine-constant']);
});

test('every engine-bypassing formatter is caught', () => {
  for (const src of [
    'let f = NumberFormatter()',
    'let f = MeasurementFormatter()',
    'let f = DateComponentsFormatter()',
    'Text(km.formatted(.number.precision(.fractionLength(1))))',
    'Text(share.formatted(.percent))',
    'Text(d.formatted(.measurement(width: .abbreviated)))',
  ]) {
    assert.deepEqual(rules(`${src}\n`), ['engine-format'], src);
  }
});

test('comments and string contents are not code', () => {
  const [a, b, c] = splitSwift(
    'let s = "exp(1609.344)" // 0.182258\n/* exp(\n 42195 */ let x = 1\n',
  );
  assert.equal(a.code, 'let s = "" ');
  assert.equal(a.comment, ' 0.182258');
  assert.equal(b.code, '');
  assert.equal(c.code, ' let x = 1');
  assert.deepEqual(rules('let t = """\nexp(1609.344)\n"""\n'), []);
});

function tree(files) {
  const root = mkdtempSync(join(tmpdir(), 'ios-engine-guard-'));
  for (const [rel, body] of Object.entries(files)) {
    const full = join(root, rel);
    mkdirSync(dirname(full), { recursive: true });
    writeFileSync(full, body);
  }
  return root;
}

test('a missing ios/ passes with a notice; the facade package and build output are skipped', () => {
  assert.deepEqual(guard(tree({ 'README.md': '' })), {
    ok: true,
    skipped: true,
    files: 0,
    findings: [],
  });
  const root = tree({
    'ios/Packages/StrideEngine/Sources/StrideEngine/Facade.swift':
      'import StrideEngineKt\nlet m = 1609.344\n',
    'ios/.build/checkouts/x.swift': 'let m = 1609.344\n',
    'ios/Stride/App.swift': 'import StrideEngine\n',
  });
  const result = guard(root);
  assert.equal(result.ok, true);
  assert.equal(result.files, 1);
});

test('the CLI exits non-zero with file:line and rule, zero when clean or absent', () => {
  const script = fileURLToPath(new URL('./ios-engine-guard.mjs', import.meta.url));
  const run = (root) =>
    spawnSync(process.execPath, [script, root], {
      encoding: 'utf8',
      env: { ...process.env, GITHUB_ACTIONS: '' },
    });

  const bad = run(tree({ 'ios/Stride/Pace.swift': 'import SwiftUI\nlet mi = m / 1609.344\n' }));
  assert.equal(bad.status, 1);
  assert.match(bad.stdout, /ios\/Stride\/Pace\.swift:2:14 \[engine-constant\]/);

  const clean = run(tree({ 'ios/Stride/App.swift': CLEAN }));
  assert.equal(clean.status, 0, clean.stdout);
  assert.match(clean.stdout, /1 Swift file\(s\) clean/);

  const absent = run(tree({}));
  assert.equal(absent.status, 0);
  assert.match(absent.stdout, /no ios\/ directory yet/);
});
