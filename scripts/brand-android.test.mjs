// The Android design-system generator (RVP-010): the committed Kotlin tokens, icons and fonts match assets/brand/, a
// changed token makes them stale, and the colour-blindness report is current.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { stale } from './brand-android.mjs';
import { COLOR_FILE, TOKENS_FILE, tokenFiles } from './brand-android-tokens.mjs';
import {
  DOC,
  distance,
  pairs,
  readTokens,
  report,
  simulate,
  VISION,
} from './brand-colour-blind.mjs';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const tokens = readTokens(ROOT);
const read = (rel) => readFileSync(join(ROOT, rel), 'utf8').replace(/\r\n/g, '\n');

test('the committed Android design system is up to date (node scripts/brand-android.mjs --check)', () => {
  assert.deepEqual(stale(), []);
});

test('a changed colour, spacing, radius or motion token makes its Kotlin file stale', () => {
  const edits = [
    [COLOR_FILE, (t) => (t.floodlit.color.dark.bg = '#000000')],
    [COLOR_FILE, (t) => (t.floodlit.gradient.heroGo[0] = '#000000')],
    [TOKENS_FILE, (t) => (t.color.light.warnText = '#000000')],
    [TOKENS_FILE, (t) => (t.floodlit.spacing.lg = 17)],
    [TOKENS_FILE, (t) => (t.floodlit.radius.xl = 25)],
    [TOKENS_FILE, (t) => (t.floodlit.motion.spatial.damping = 0.9)],
    [TOKENS_FILE, (t) => (t.floodlit.motion.millis.standard = 301)],
  ];
  for (const [file, edit] of edits) {
    const changed = structuredClone(tokens);
    edit(changed);
    assert.deepEqual(stale(ROOT, tokenFiles(changed)), [file], edit.toString());
  }
});

test('a broken token is refused, not generated', () => {
  const lower = structuredClone(tokens);
  lower.color.ramp.cyan['400'] = '#22d3ee';
  assert.throws(() => tokenFiles(lower), /#22d3ee/);
  const bands = structuredClone(tokens);
  bands.chart.dark.routeBands.T = '#000000';
  assert.throws(() => tokenFiles(bands), /routeBands/);
});

test('the design system takes its values from the generated files', () => {
  const theme = dirname(COLOR_FILE);
  assert.doesNotMatch(read(`${theme}/Spacing.kt`), /\d\.dp/);
  assert.doesNotMatch(read(`${theme}/Theme.kt`), /\d\.dp|0x[0-9A-F]{8}/);
  assert.doesNotMatch(read(`${theme}/StrideColors.kt`), /0x[0-9A-F]{8}/);
  assert.doesNotMatch(read(`${theme}/Motion.kt`), /MILLIS = \d|spring\([^M]/);
});

test('the colour-blindness report is up to date (node scripts/brand-colour-blind.mjs --check)', () => {
  assert.equal(read(DOC), report(tokens));
});

test('the simulation keeps greys, and confuses the colours each kind of vision confuses', () => {
  for (const [name, m] of Object.entries(VISION)) {
    for (const row of [0, 3, 6]) {
      assert.ok(Math.abs(m[row] + m[row + 1] + m[row + 2] - 1) < 1e-5, `${name} row ${row}`);
    }
    const [r, g, b] = simulate('#808080', name);
    assert.ok(Math.max(r, g, b) - Math.min(r, g, b) < 1e-5, name);
  }
  // Red against green shrinks for protans and deutans, blue against green for tritans.
  assert.ok(
    distance('#FF0000', '#00A000', 'deuteranopia') < distance('#FF0000', '#00A000', 'normal') / 2,
  );
  assert.ok(
    distance('#0080FF', '#00A080', 'tritanopia') < distance('#0080FF', '#00A080', 'normal') / 2,
  );
  assert.equal(pairs({ a: '#000000', b: '#FFFFFF', c: '#808080' }).length, 3);
});
